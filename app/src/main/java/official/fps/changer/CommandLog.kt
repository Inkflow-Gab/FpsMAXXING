package official.fps.changer

import android.content.Context
import android.content.SharedPreferences
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * On-device audit trail of every ADB-shell step this app ran, newest first.
 *
 * The Booster screen shows it so a user can verify that a command was addressed to their
 * game and nothing else. It is capped at [MAX_LINES] entries and never leaves the device.
 */
object CommandLog {
    private const val MAX_LINES = 200
    private const val KEY_LINES = "lines"
    private const val PREFS = "booster_command_log"
    private val format = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Volatile
    private var prefs: SharedPreferences? = null

    fun install(context: Context) {
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    /** Appends one entry. [context] may be null once [install] has run. */
    fun append(context: Context?, kind: String, packageName: String?, message: String) {
        if (context != null && prefs == null) install(context)
        val store = prefs ?: return
        val text = message.trim()
        if (text.isEmpty()) return
        val stamp = synchronized(format) { format.format(Date()) }
        val scope = packageName?.takeIf { it.isNotBlank() } ?: "system"
        val head = "$stamp  ${kind.padEnd(7)}  $scope"
        val body = text.lineSequence().take(4).joinToString(" ↵ ") { it.trim() }
        val existing = store.getString(KEY_LINES, "").orEmpty()
        val updated = (head + "\n" + body + "\n" + existing)
            .lines()
            .take(MAX_LINES)
            .joinToString("\n")
        store.edit().putString(KEY_LINES, updated).apply()
    }

    fun read(): String = prefs?.getString(KEY_LINES, "").orEmpty()

    fun latest(limit: Int = 6): List<String> {
        val lines = read().lines()
        val out = mutableListOf<String>()
        var i = 0
        while (i < lines.size && out.size < limit) {
            if (lines[i].isNotBlank()) {
                val next = lines.getOrNull(i + 1)?.takeIf { it.isNotBlank() && !it.contains("  ") }
                out += if (next != null) "${lines[i]}\n$next" else lines[i]
            }
            i += if (lines.getOrNull(i + 1)?.isNotBlank() == true && !lines[i + 1].contains("  ")) 2 else 1
        }
        return out
    }

    fun clear() {
        prefs?.edit()?.remove(KEY_LINES)?.apply()
    }
}
