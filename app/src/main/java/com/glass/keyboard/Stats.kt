package com.glass.keyboard

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.Calendar

/**
 * Typing statistics: numbers only, never what was typed. Words, letters, corrections (and how many you undid),
 * suggestions you picked and the letters they saved you, emoji, translations, and your typing speed. Nothing is counted
 * in incognito or private fields, or when it is switched off in the settings.
 *
 * Counted in memory and written to stats.json now and then (every 40 changes, and when the keyboard closes), not on
 * every key press.
 */
object Stats {
    class Snapshot(
        val words: Long, val letters: Long, val corrections: Long, val undone: Long, val picked: Long, val saved: Long,
        val emoji: Long, val translations: Long, val activeMs: Long, val typedForSpeed: Long,
        /** Words per day, the last [DAYS] days, oldest first (today last). */
        val perDay: List<Int>, val today: Int
    ) {
        /** Words a minute, while actually typing (pauses over 2 seconds don't count); null until there is a minute of typing. */
        val wpm: Int? get() = if (activeMs < 60_000) null else ((typedForSpeed / 5.0) / (activeMs / 60_000.0)).toInt()
        /** Share of the auto-corrections you kept, in percent; null before there are any. */
        val keptPercent: Int? get() = if (corrections == 0L) null else (100 * (corrections - undone).coerceAtLeast(0) / corrections).toInt()
    }

    const val DAYS = 14
    /** A pause longer than this between two letters is not typing time. */
    const val GAP_MS = 2_000L

    /** Switched off in the settings: nothing is counted (what was counted stays until it is cleared). */
    @Volatile var enabled = true

    private val c = HashMap<String, Long>()
    private val days = HashMap<Int, Int>()
    private var lastLetterAt = 0L
    private var dirty = 0
    @Volatile private var dir: File? = null
    private val io = Background.serial()

    fun init(ctx: Context) {
        enabled = Prefs.of(ctx).getBoolean(Prefs.STATS, true)
        if (dir != null) return
        dir = ctx.applicationContext.filesDir
        synchronized(this) { load() }
    }

    private fun file() = dir?.let { File(it, "stats.json") }

    private fun load() {
        val f = file() ?: return
        if (!f.exists()) return
        runCatching {
            val o = JSONObject(f.readText())
            o.optJSONObject("c")?.let { j -> j.keys().forEach { k -> c[k] = j.optLong(k) } }
            o.optJSONObject("d")?.let { j -> j.keys().forEach { k -> k.toIntOrNull()?.let { d -> days[d] = j.optInt(k) } } }
        }
    }

    /** yyyymmdd of [now], in the phone's time zone. */
    fun day(now: Long): Int {
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        return cal.get(Calendar.YEAR) * 10000 + (cal.get(Calendar.MONTH) + 1) * 100 + cal.get(Calendar.DAY_OF_MONTH)
    }

    private fun add(key: String, n: Long = 1) { if (!enabled) return; c[key] = (c[key] ?: 0L) + n; if (++dirty >= 40) flush() }

    /** A letter was typed at [now] (uptime ms): counts it, and the time since the last one if it was part of the same burst. */
    @Synchronized fun letter(now: Long) {
        if (!enabled) return
        val gap = if (lastLetterAt == 0L) GAP_MS else now - lastLetterAt   // the very first letter starts a burst
        lastLetterAt = now
        if (gap in 1 until GAP_MS) { c["active"] = (c["active"] ?: 0L) + gap; c["speed"] = (c["speed"] ?: 0L) + 1 }
        add("letters")
    }

    /** The words of a stretch of speech ([text] is only counted, never kept). */
    fun spoken(text: String) = word(n = text.split(Regex("\\s+")).count { w -> w.any { it.isLetterOrDigit() } })

    /** A word was finished (space, punctuation, Enter, or a suggestion); [n] of them at once when they were spoken. */
    @Synchronized fun word(now: Long = System.currentTimeMillis(), n: Int = 1) {
        if (!enabled || n <= 0) return
        val d = day(now)
        days[d] = (days[d] ?: 0) + n
        // only the last weeks are kept per day
        if (days.size > DAYS + 7) days.keys.sorted().take(days.size - DAYS - 7).forEach { days.remove(it) }
        add("words", n.toLong())
    }

    @Synchronized fun correction() = add("corrections")
    @Synchronized fun undone() = add("undone")
    /** A suggestion was picked; [savedLetters] is how many letters it wrote that you didn't type. */
    @Synchronized fun picked(savedLetters: Int) { add("picked"); if (savedLetters > 0) add("saved", savedLetters.toLong()) }
    @Synchronized fun emoji() = add("emoji")
    @Synchronized fun translation() = add("translations")

    @Synchronized fun snapshot(now: Long = System.currentTimeMillis()): Snapshot {
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        val per = ArrayList<Int>()
        for (i in DAYS - 1 downTo 0) {
            val d = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -i) }
            per += days[day(d.timeInMillis)] ?: 0
        }
        fun g(k: String) = c[k] ?: 0L
        return Snapshot(g("words"), g("letters"), g("corrections"), g("undone"), g("picked"), g("saved"), g("emoji"), g("translations"),
            g("active"), g("speed"), per, per.last())
    }

    /** Writes the numbers now (in the background). */
    @Synchronized fun flush() {
        if (dirty == 0) return
        dirty = 0
        val f = file() ?: return
        val text = JSONObject().put("c", JSONObject(c.mapValues { it.value }.toMap()))
            .put("d", JSONObject(days.mapKeys { it.key.toString() }.mapValues { it.value }.toMap())).toString()
        Background.run(io) { runCatching { f.writeText(text) } }
    }

    @Synchronized fun clear() {
        c.clear(); days.clear(); dirty = 0; lastLetterAt = 0L
        val f = file() ?: return
        Background.run(io) { runCatching { f.delete() } }
    }

    /** For tests: forget everything without touching a file. */
    @Synchronized internal fun resetForTest() { c.clear(); days.clear(); dirty = 0; lastLetterAt = 0L; dir = null }
}
