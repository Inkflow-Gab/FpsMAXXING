package official.fps.changer

import com.topjohnwu.superuser.Shell
import rikka.shizuku.Shizuku
import java.util.concurrent.TimeUnit

enum class Mode { ROOT, SHIZUKU }

data class ShResult(val ok: Boolean, val out: String)

/**
 * Runs a shell command as root (libsu) or as the adb shell user (Shizuku).
 * Call off the main thread.
 *
 * The Shizuku path reads stdout/stderr on separate threads and enforces a
 * timeout. The previous version read stdout to EOF, then stderr, then
 * waitFor() on the same thread, which deadlocks when the child fills a
 * pipe buffer before exiting.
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
        val tOut = Thread {
            try {
                p.inputStream.bufferedReader().use { outBuf.append(it.readText()) }
            } catch (_: Exception) {
            }
        }
        val tErr = Thread {
            try {
                p.errorStream.bufferedReader().use { errBuf.append(it.readText()) }
            } catch (_: Exception) {
            }
        }
        tOut.start()
        tErr.start()

        val finished = p.waitFor(timeoutSec, TimeUnit.SECONDS)
        if (!finished) {
            p.destroyForcibly()
            tOut.join(1000)
            tErr.join(1000)
            return ShResult(
                false,
                "Timed out after ${timeoutSec}s\nOUT:\n$outBuf\nERR:\n$errBuf"
            )
        }
        tOut.join(2000)
        tErr.join(2000)
        val code = p.exitValue()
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
