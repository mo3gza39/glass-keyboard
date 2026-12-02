package com.glass.keyboard

import android.content.SharedPreferences

/** The emoji you use: the recent list (the emoji panel's first tab) and how often each was used (the emoji row). */
internal object EmojiHistory {
    private const val RECENT = "recent_emoji"
    private const val COUNTS = "emoji_counts"
    private const val SEP = '\u0001'

    fun recent(p: SharedPreferences): List<String> = (p.getString(RECENT, "") ?: "").split(SEP).filter { it.isNotEmpty() }

    private fun counts(p: SharedPreferences): Map<String, Int> = (p.getString(COUNTS, "") ?: "").split(SEP).mapNotNull {
        val i = it.lastIndexOf(':'); if (i > 0) it.substring(0, i) to (it.substring(i + 1).toIntOrNull() ?: 0) else null
    }.toMap()

    /** Emoji ordered by how often you use them (recent ones break ties). */
    fun top(p: SharedPreferences): List<String> {
        val counts = counts(p)
        val recent = recent(p)
        return (counts.keys + recent).distinct().sortedWith(compareByDescending<String> { counts[it] ?: 0 }.thenBy { recent.indexOf(it).let { i -> if (i < 0) 999 else i } })
    }

    /** [e] was used. When [learning] is off (incognito, private fields, learning switched off) nothing is recorded. */
    fun used(p: SharedPreferences, e: String, learning: Boolean) {
        if (!learning) return
        val c = counts(p).toMutableMap()
        c[e] = (c[e] ?: 0) + 1
        val l = (listOf(e) + recent(p).filter { it != e }).take(32)
        p.edit()
            .putString(COUNTS, c.entries.sortedByDescending { it.value }.take(60).joinToString(SEP.toString()) { "${it.key}:${it.value}" })
            .putString(RECENT, l.joinToString(SEP.toString()))
            .apply()
    }

    fun clear(p: SharedPreferences) { p.edit().remove(RECENT).remove(COUNTS).apply() }
}
