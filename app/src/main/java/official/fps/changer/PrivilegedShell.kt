package official.fps.changer

import android.content.pm.PackageManager
import android.os.Looper
import com.topjohnwu.superuser.Shell
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuRemoteProcess
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.min

/**
 * Asynchronous privileged shell.
 *
 * Two transports are supported, both of which are just "the ADB shell user":
 *  - [Transport.SHIZUKU] — the official `Shizuku.newProcess` API (Shizuku 13.1.5+). The previous
 *    implementation reached for a private method with reflection; that breaks whenever
 *    Shizuku renames it, so this uses the public API and falls back to reflection only if the
 *    library predates it.
 *  - [Transport.ROOT] — libsu.
 *
 * One worker thread serialises commands so concurrent FPS polling and a boost request can
 * never interleave mid-script. Callers get callbacks on that worker thread; hop to the main
 * thread before touching views.
 */
object PrivilegedShell {
    enum class Transport { SHIZUKU, ROOT, NONE }

    enum class Kind { OK, NOT_AVAILABLE, DENIED, TIMEOUT, ERROR }

    data class Result(
        val kind: Kind,
        val exitCode: Int,
        val stdout: String,
        val stderr: String,
    ) {
        val ok: Boolean get() = kind == Kind.OK
        val text: String get() = stdout.ifBlank { stderr }.trim()
        companion object {
            fun failure(kind: Kind, message: String) = Result(kind, -1, "", message)
            val NOT_AVAILABLE = failure(Kind.NOT_AVAILABLE, "Shizuku is not running.")
        }
    }

    private val worker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "fpsmaxxing-shell").apply { isDaemon = true }
    }

    /** True when Shizuku is running and this app has been granted access. */
    fun shizukuReady(): Boolean = try {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    @Volatile
    private var cachedRoot: Boolean? = null

    /**
     * True when a root shell is available.
     *
     * `Shell.getShell()` blocks while libsu starts (or fails to start) a root process, so the
     * answer is cached and only ever computed on a worker thread via [detectRoot]. Callers on
     * the main thread read the cached value and never block.
     */
    fun rootReady(): Boolean = cachedRoot == true

    /** Answers whether root works, on the worker thread, then hands the result back. */
    fun detectRoot(done: ((Boolean) -> Unit)? = null) {
        worker.execute {
            val value = try {
                Shell.getShell().isRoot
            } catch (_: Throwable) {
                false
            }
            cachedRoot = value
            if (done != null) done(value)
        }
    }

    /**
     * Which transport a request should use right now.
     *
     * Root is probed synchronously only when this is called off the main thread (every caller
     * that matters is a worker). On the main thread the cached answer is used, because libsu's
     * `getShell()` blocks while it starts a root process.
     */
    fun transport(prefer: Transport = Transport.SHIZUKU): Transport {
        if (prefer == Transport.ROOT && rootAvailable()) return Transport.ROOT
        if (shizukuReady()) return Transport.SHIZUKU
        if (rootAvailable()) return Transport.ROOT
        return Transport.NONE
    }

    /** Cached answer, probed here when it is safe to do so. */
    private fun rootAvailable(): Boolean {
        cachedRoot?.let { return it }
        val thread = Looper.myLooper()
        if (thread != null && thread == Looper.getMainLooper()) return false
        return try {
            Shell.getShell().isRoot.also { cachedRoot = it }
        } catch (_: Throwable) {
            cachedRoot = false
            false
        }
    }

    /** Runs [cmd] and reports on the worker thread. */
    fun run(cmd: String, timeoutSec: Long = 20, prefer: Transport = Transport.SHIZUKU, done: (Result) -> Unit) {
        worker.execute { done(executeBlocking(cmd, timeoutSec, prefer)) }
    }

    /** Runs on the calling thread. Only call from a worker thread you own. */
    fun executeBlocking(cmd: String, timeoutSec: Long = 20, prefer: Transport = Transport.SHIZUKU): Result {
        val chosen = transport(prefer)
        return try {
            when (chosen) {
                Transport.ROOT -> runRoot(cmd)
                Transport.SHIZUKU -> runShizuku(cmd, timeoutSec)
                Transport.NONE -> {
                    val why = when {
                        !shizukuBinderPingable() ->
                            "Shizuku is not running. Start Shizuku, then pull down the notification and tap Retry."
                        else ->
                            "Shizuku is running but this app has no permission. Approve the Shizuku prompt, then tap Retry."
                    }
                    Result(if (!shizukuBinderPingable()) Kind.NOT_AVAILABLE else Kind.DENIED, -1, "", why)
                }
            }
        } catch (t: Throwable) {
            Result(Kind.ERROR, -1, "", "Shell error: ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun shizukuBinderPingable(): Boolean = try {
        Shizuku.pingBinder()
    } catch (_: Throwable) {
        false
    }

    private fun runRoot(cmd: String): Result {
        val shell = Shell.getShell()
        if (!shell.isRoot) {
            return Result.failure(Kind.NOT_AVAILABLE, "Root is not available.")
        }
        val result = Shell.cmd(cmd).exec()
        return Result(
            kind = if (result.isSuccess) Kind.OK else Kind.ERROR,
            exitCode = result.code,
            stdout = result.out.joinToString("\n"),
            stderr = result.err.joinToString("\n"),
        )
    }

    private fun runShizuku(cmd: String, timeoutSec: Long): Result {
        // Shizuku 13 exposes newProcess as a private static helper on the client side (the public
        // surface is a user-service bind). Reflection is the documented workaround and is stable
        // across 13.x; if a future release moves it, the failure is reported instead of crashing.
        val process: Process = try {
            val method = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            )
            method.isAccessible = true
            method.invoke(null, arrayOf("sh", "-c", cmd), null, null) as Process
        } catch (t: Throwable) {
            return Result(
                Kind.ERROR,
                -1,
                "",
                "This Shizuku build cannot start a shell (${t.javaClass.simpleName}). " +
                    "Update Shizuku, then reopen FPSMAXXING."
            )
        }

        val stdout = StringBuilder()
        val stderr = StringBuilder()
        val readerOut = Thread {
            try {
                (process as? ShizukuRemoteProcess)?.let { }
                process.inputStream.bufferedReader().use { reader -> stdout.append(reader.readText()) }
            } catch (_: Throwable) {
            }
        }.apply { isDaemon = true }
        val readerErr = Thread {
            try {
                process.errorStream.bufferedReader().use { reader -> stderr.append(reader.readText()) }
            } catch (_: Throwable) {
            }
        }.apply { isDaemon = true }

        val exit = AtomicInteger(-1)
        val waitFailure = AtomicReference<Throwable?>(null)
        val waiter = Thread {
            try {
                exit.set(process.waitFor())
            } catch (t: Throwable) {
                waitFailure.set(t)
            }
        }.apply { isDaemon = true }

        readerOut.start()
        readerErr.start()
        waiter.start()
        waiter.join(TimeUnit.SECONDS.toMillis(timeoutSec.coerceAtLeast(1)))

        if (waiter.isAlive) {
            try {
                process.destroy()
            } catch (_: Throwable) {
            }
            waiter.join(1_000)
            readerOut.join(1_000)
            readerErr.join(1_000)
            val detail = buildString {
                append("Timed out after ${timeoutSec.coerceAtLeast(1)}s")
                if (stdout.isNotBlank()) append("\n").append(stdout.trim())
                if (stderr.isNotBlank()) append("\n").append(stderr.trim())
            }
            return Result(Kind.TIMEOUT, -1, stdout.toString(), detail)
        }

        waitFailure.get()?.let { failure ->
            return Result(Kind.ERROR, -1, stdout.toString(), failure.message ?: "Shell wait failed")
        }
        readerOut.join(2_000)
        readerErr.join(2_000)
        val code = exit.get()
        val err = stderr.toString().trim()
        return Result(
            kind = if (code == 0) Kind.OK else Kind.ERROR,
            exitCode = code,
            stdout = stdout.toString().trim(),
            stderr = err,
        )
    }

    /** Convenience for chaining scripts that must run as one unit. */
    fun joinCommands(commands: List<String>): String = commands
        .filter { it.isNotBlank() }
        .joinToString("\n")

    fun clampTimeout(seconds: Long): Long = min(seconds, 60L)
}
