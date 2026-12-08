package com.glass.keyboard

import android.content.Context
import java.io.File

/**
 * Every request the keyboard makes to the internet, kept on the phone so you can see them (settings → privacy → network
 * activity). Only the address, what it was for, when, whether it worked and how many characters of your text went with
 * it are kept: never the text itself, never a search word, never a link with a key in it.
 *
 * Requests of the same kind to the same address within a minute merge into one line with a count (a GIF search loads
 * 30 small previews; that is one line "×30", not thirty).
 */
object NetLog {
    /** What a request was for: the name shown on the log screen comes from [label]. */
    enum class Kind { TRANSLATE, TRANSLATE_MODEL, GIF_SEARCH, GIF_PREVIEW, GIF_SEND, EMOJI_FONT, UPDATE_CHECK, UPDATE_DOWNLOAD }

    class Entry(val time: Long, val host: String, val kind: Kind, val ok: Boolean, val sentChars: Int, val count: Int = 1) {
        fun line() = "$time\t$host\t${kind.name}\t${if (ok) 1 else 0}\t$sentChars\t$count"

        companion object {
            fun parse(l: String): Entry? {
                val p = l.split('\t')
                if (p.size < 6) return null
                val kind = runCatching { Kind.valueOf(p[2]) }.getOrNull() ?: return null
                return Entry(p[0].toLongOrNull() ?: return null, p[1], kind, p[3] == "1", p[4].toIntOrNull() ?: 0, p[5].toIntOrNull() ?: 1)
            }
        }
    }

    /** The newest lines kept; older ones drop off. */
    const val MAX = 300
    private const val MERGE_MS = 60_000L

    private val entries = ArrayList<Entry>()
    @Volatile private var dir: File? = null
    private val io = Background.serial()
    private var loaded = false

    /** Where the log is saved; called once by the keyboard and the settings. Without it the log stays in memory. */
    fun init(ctx: Context) {
        if (dir != null) return
        dir = ctx.applicationContext.filesDir
        synchronized(entries) { if (!loaded) { loaded = true; entries.addAll(0, readFile()) } }
    }

    private fun file() = dir?.let { File(it, "netlog.tsv") }

    private fun readFile(): List<Entry> = runCatching { file()?.takeIf { it.exists() }?.readLines()?.mapNotNull { Entry.parse(it) } }.getOrNull() ?: emptyList()

    /** The host of [url] ("translate.googleapis.com"); the path and query, where keys and words are, are dropped. */
    fun host(url: String): String = runCatching { java.net.URI(url).host }.getOrNull() ?: url.substringAfter("://").substringBefore('/').substringBefore('?')

    /** Notes one request. [sentChars]: how many characters of what you typed went with it (0 for none). */
    fun log(url: String, kind: Kind, ok: Boolean, sentChars: Int = 0, now: Long = System.currentTimeMillis()) {
        val host = host(url)
        val snapshot: List<Entry>
        synchronized(entries) {
            val last = entries.lastOrNull()
            if (last != null && last.host == host && last.kind == kind && last.ok == ok && now - last.time < MERGE_MS)
                entries[entries.size - 1] = Entry(now, host, kind, ok, last.sentChars + sentChars, last.count + 1)
            else entries += Entry(now, host, kind, ok, sentChars)
            while (entries.size > MAX) entries.removeAt(0)
            snapshot = ArrayList(entries)
        }
        save(snapshot)
    }

    /** Newest first. */
    fun all(): List<Entry> = synchronized(entries) { entries.reversed() }

    fun clear() {
        synchronized(entries) { entries.clear() }
        save(emptyList())
    }

    private fun save(list: List<Entry>) {
        val f = file() ?: return
        Background.run(io) { runCatching { if (list.isEmpty()) f.delete() else f.writeText(list.joinToString("\n") { it.line() }) } }
    }

    /** The name of a kind of request, in the screen's language. */
    fun label(k: Kind): Int = when (k) {
        Kind.TRANSLATE -> R.string.netlog_translate
        Kind.TRANSLATE_MODEL -> R.string.netlog_translate_model
        Kind.GIF_SEARCH -> R.string.netlog_gif_search
        Kind.GIF_PREVIEW -> R.string.netlog_gif_preview
        Kind.GIF_SEND -> R.string.netlog_gif_send
        Kind.EMOJI_FONT -> R.string.netlog_emoji_font
        Kind.UPDATE_CHECK -> R.string.netlog_update_check
        Kind.UPDATE_DOWNLOAD -> R.string.netlog_update_download
    }

    /** For tests: forget everything without touching a file. */
    internal fun resetForTest() { synchronized(entries) { entries.clear() }; dir = null; loaded = false }
}
