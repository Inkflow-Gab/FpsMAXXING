package official.fps.changer

import android.content.Context
import android.content.SharedPreferences
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Structured, timestamped console of every privileged step this app runs.
 *
 * Entries are kept newest-first in a ring of [MAX_ENTRIES]. Each one knows its level, the
 * package it was scoped to, the shell command (when there was one), the shell's own output and
 * the exit status — so the Booster screen can render a real console instead of a wall of text,
 * and the user can verify that a command was addressed to their game.
 *
 * Two plain-text renderings exist: compact (monospace lines for a TextView) and copyable
 * (for `ACTION_SEND`, so a bug report can include exactly what ran).
 */
object CommandLog {
    private const val PREFS = "booster_command_log_v2"
    private const val KEY_ENTRIES = "entries"
    private const val MAX_ENTRIES = 250

    enum class Level { OK, INFO, WARN, ERROR }

    data class Entry(
        val at: Long,
        val level: Level,
        /** Short verb: GAME, APPS, DNS, DND, SHELL, HUD, PLAN… */
        val tag: String,
        val message: String,
        val packageName: String? = null,
        val command: String? = null,
        val output: String? = null,
    ) {
        val time: String
            get() = synchronized(TIME) { TIME.format(Date(at)) }
    }

    private val TIME = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val FIELD = '\u001F'
    private val ROW = '\u001E'

    @Volatile
    private var prefs: SharedPreferences? = null

    @Volatile
    private var cache: List<Entry> = emptyList()

    fun install(context: Context) {
        if (prefs != null) return
        synchronized(this) {
            if (prefs != null) return
            val store = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            prefs = store
            cache = decode(store.getString(KEY_ENTRIES, "").orEmpty())
        }
    }

    fun add(
        level: Level,
        tag: String,
        message: String,
        packageName: String? = null,
        command: String? = null,
        output: String? = null,
        context: Context? = null,
    ) {
        if (context != null) install(context)
        val store = prefs ?: return
        val entry = Entry(
            at = System.currentTimeMillis(),
            level = level,
            tag = tag,
            message = message.trim(),
            packageName = packageName?.takeIf { it.isNotBlank() },
            command = command?.trim()?.takeIf { it.isNotBlank() },
            output = output?.trim()?.takeIf { it.isNotBlank() }?.lines()?.take(6)?.joinToString("\n"),
        )
        synchronized(this) {
            val next = (listOf(entry) + cache).take(MAX_ENTRIES)
            cache = next
            store.edit().putString(KEY_ENTRIES, encode(next)).apply()
        }
    }

    /** Logs one finished shell step, level derived from the result. */
    fun shell(
        tag: String,
        message: String,
        command: String,
        result: PrivilegedShell.Result,
        packageName: String? = null,
        context: Context? = null,
    ) {
        val level = when {
            result.ok -> Level.OK
            result.kind == PrivilegedShell.Kind.TIMEOUT -> Level.WARN
            result.kind == PrivilegedShell.Kind.NOT_AVAILABLE ||
                result.kind == PrivilegedShell.Kind.DENIED -> Level.WARN
            else -> Level.ERROR
        }
        val detail = result.text.ifBlank {
            when (result.kind) {
                PrivilegedShell.Kind.OK -> "(no output)"
                else -> result.kind.name.lowercase().replace('_', ' ')
            }
        }
        add(level, tag, message, packageName, command, detail, context)
    }

    fun read(): List<Entry> = cache

    fun clear() {
        synchronized(this) {
            cache = emptyList()
            prefs?.edit()?.remove(KEY_ENTRIES)?.apply()
        }
    }

    /** Monospace console text for a TextView. */
    fun render(limit: Int = 60): String {
        val entries = cache.take(limit)
        if (entries.isEmpty()) return "Console is empty. Apply a boost or tap a command."
        return entries.joinToString("\n") { it.toLine() }
    }

    /** Full export for sharing, with the scope made explicit on every line. */
    fun exportText(): String {
        val header = buildString {
            appendLine("FPSMAXXING command console")
            appendLine("Exported ${synchronized(TIME) { TIME.format(Date()) }}")
            appendLine("Entries: ${cache.size}")
            appendLine("Every command below was addressed to the package shown on its line.")
            appendLine()
        }
        return header + cache.reversed().joinToString("\n") { it.toLine() }
    }

    private fun Entry.toLine(): String = buildString {
        append(time)
        append("  ")
        append(
            when (level) {
                Level.OK -> "OK   "
                Level.INFO -> "INFO "
                Level.WARN -> "WARN "
                Level.ERROR -> "FAIL "
            }
        )
        append("  ")
        append(tag.padEnd(6))
        append("  ")
        append(packageName ?: "system")
        append("  ")
        append(message)
        command?.let { append("\n    $ ").append(it) }
        output?.let { text ->
            text.lineSequence().take(4).forEach { line -> append("\n      ").append(line) }
        }
    }

    private fun encode(entries: List<Entry>): String = entries.joinToString(ROW.toString()) { e ->
        listOf(
            e.at.toString(),
            e.level.name,
            e.tag,
            e.packageName.orEmpty(),
            e.command.orEmpty(),
            e.output.orEmpty().replace('\n', '\u0001'),
            e.message.replace('\n', '\u0001'),
        ).joinToString(FIELD.toString())
    }

    private fun decode(raw: String): List<Entry> {
        if (raw.isBlank()) return emptyList()
        return raw.split(ROW).mapNotNull { row ->
            val parts = row.split(FIELD)
            if (parts.size < 7) return@mapNotNull null
            val level = runCatching { Level.valueOf(parts[1]) }.getOrNull() ?: Level.INFO
            Entry(
                at = parts[0].toLongOrNull() ?: return@mapNotNull null,
                level = level,
                tag = parts[2],
                packageName = parts[3].takeIf { it.isNotBlank() },
                command = parts[4].takeIf { it.isNotBlank() },
                output = parts[5].replace('\u0001', '\n').takeIf { it.isNotBlank() },
                message = parts[6].replace('\u0001', '\n'),
            )
        }
    }
}
