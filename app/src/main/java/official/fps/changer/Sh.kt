package official.fps.changer

import com.topjohnwu.superuser.Shell
import rikka.shizuku.Shizuku
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

enum class Mode { ROOT, SHIZUKU }

data class ShResult(val ok: Boolean, val out: String)

/**
 * Runs a shell command as root (libsu) or as the adb shell user (Shizuku).
 * Call off the main thread.
 *
 * ShizukuRemoteProcess does not implement java.lang.Process' timed wait API
 * consistently. In particular, Process.waitFor(timeout, unit) can call
 * exitValue() while the remote process is still running, which Shizuku reports
 * as "process hasn't exited". The Shizuku path drains both streams in parallel
 * and waits on the supported blocking waitFor() from a helper thread instead.
 */
object Sh {

    fun run(mode: Mode, cmd: String, timeoutSec: Long = 20): ShResult = try {
        when (mode) {
            Mode.ROOT -> runRoot(cmd)
            Mode.SHIZUKU -> runShizuku(cmd, timeoutSec)
        }
    } catch (t: Throwable) {
        ShResult(false, "Error: ${t.javaClass.simpleName}: ${t.message}")
    }

    private fun runRoot(cmd: String): ShResult {
        if (Shell.getShell().isRoot.not()) {
            return ShResult(
                false,
                "Root access not granted. Grant root in Magisk/KernelSU " +
                    "for FPS Changer, then try again."
            )
        }
        val r = Shell.cmd(cmd).exec()
        val text = (r.out + r.err).joinToString("\n")
        return ShResult(
            r.isSuccess,
            text.ifBlank { "(no output, exit ${r.code})" }
        )
    }

    private fun runShizuku(cmd: String, timeoutSec: Long): ShResult {
        // Shizuku.newProcess is private in API 13; reflection is the usual workaround.
        val m = Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java
        )
        m.isAccessible = true
        val p = m.invoke(null, arrayOf("sh", "-c", cmd), null, null) as Process

        val outBuf = StringBuilder()
        val errBuf = StringBuilder()
        val tOut = Thread({
            try {
                p.inputStream.bufferedReader().use { outBuf.append(it.readText()) }
            } catch (_: Exception) {
            }
        }, "fpschanger-shizuku-stdout").apply {
            isDaemon = true
        }
        val tErr = Thread({
            try {
                p.errorStream.bufferedReader().use { errBuf.append(it.readText()) }
            } catch (_: Exception) {
            }
        }, "fpschanger-shizuku-stderr").apply {
            isDaemon = true
        }
        tOut.start()
        tErr.start()

        val exitCode = AtomicInteger(0)
        val waitError = AtomicReference<Throwable?>(null)
        val waiter = Thread({
            try {
                exitCode.set(p.waitFor())
            } catch (t: Throwable) {
                waitError.set(t)
            }
        }, "fpschanger-shizuku-wait").apply {
            isDaemon = true
            start()
        }

        val timeoutMs = TimeUnit.SECONDS.toMillis(timeoutSec.coerceAtLeast(1))
        waiter.join(timeoutMs)
        if (waiter.isAlive) {
            val destroyError = try {
                p.destroy()
                null
            } catch (t: Throwable) {
                t
            }
            waiter.join(1000)
            tOut.join(1000)
            tErr.join(1000)
            val detail = buildString {
                append("Timed out after ${timeoutSec.coerceAtLeast(1)}s")
                if (destroyError != null) append("; could not stop remote process: ${destroyError.message}")
                if (outBuf.isNotEmpty()) append("\nOUT:\n$outBuf")
                if (errBuf.isNotEmpty()) append("\nERR:\n$errBuf")
            }
            return ShResult(false, detail)
        }

        waitError.get()?.let { throw it }
        tOut.join(2000)
        tErr.join(2000)
        val code = exitCode.get()
        val combined = buildString {
            if (outBuf.isNotEmpty()) append(outBuf)
            if (errBuf.isNotEmpty()) {
                if (isNotEmpty()) append("\n")
                append(errBuf)
            }
        }.trim()
        return ShResult(
            code == 0,
            combined.ifBlank { "(no output, exit $code)" }
        )
    }
}
