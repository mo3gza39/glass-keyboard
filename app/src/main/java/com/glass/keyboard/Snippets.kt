package com.glass.keyboard

import org.json.JSONArray
import org.json.JSONObject

/**
 * Text shortcuts: a short trigger ("‎;sig‎") that space turns into a longer text (a signature, an address, a greeting).
 * Stored as a JSON list of {k: trigger, v: text}; the text may have several lines.
 */
object Snippets {
    data class Snippet(val key: String, val text: String)

    val DEFAULTS = listOf(Snippet(";sig", "مع خالص التحية"), Snippet(";brb", "be right back"))

    fun parse(raw: String?): List<Snippet> {
        if (raw == null) return DEFAULTS
        return runCatching {
            val a = JSONArray(raw)
            (0 until a.length()).map { a.getJSONObject(it) }.map { Snippet(it.getString("k"), it.getString("v")) }
                .filter { validKey(it.key) && it.text.isNotEmpty() }
        }.getOrDefault(emptyList())
    }

    fun encode(l: List<Snippet>): String = JSONArray().apply { l.forEach { put(JSONObject().put("k", it.key).put("v", it.text)) } }.toString()

    /** A trigger is one chunk with no spaces, at least two characters. */
    fun validKey(k: String) = k.length in 2..24 && k.none { it.isWhitespace() }

    fun find(l: List<Snippet>, token: String): Snippet? = if (token.length < 2) null else l.firstOrNull { it.key == token }

    /** Snippets whose trigger starts with what is typed (only once it starts like a trigger: ";" or the trigger's first two characters). */
    fun matching(l: List<Snippet>, token: String): List<Snippet> =
        if (token.isEmpty()) emptyList() else l.filter { it.key.startsWith(token) && (token.length >= 2 || !token[0].isLetterOrDigit()) }
}

/**
 * Quick commands typed at the end of a line and run by space: "/en" translates the line to English (any of the
 * keyboard's languages: /ar /en /fr /es /de), "/fix" corrects its spelling with the keyboard's dictionary.
 */
object QuickCommands {
    sealed class Cmd { data class To(val lang: String) : Cmd(); object Fix : Cmd() }

    fun parse(token: String): Cmd? {
        if (!token.startsWith("/") || token.length < 3) return null
        val n = token.substring(1).lowercase()
        if (n == "fix") return Cmd.Fix
        return if (n in Prefs.ALL_LANGS) Cmd.To(n) else null
    }

    /** The text the command works on: the line before it, without the spaces at its end. */
    fun target(before: String): String = before.substringAfterLast('\n').trimEnd()

    fun hasArabic(s: String) = s.any { it in '؀'..'ۿ' }

    /**
     * Corrects each word of [text] with [fix] (word, previous word) → better word or null; punctuation, spaces and
     * words with digits stay as they are.
     */
    fun fixWords(text: String, isWordChar: (Char) -> Boolean, fix: (String, String?) -> String?): String {
        val out = StringBuilder()
        var i = 0; var prev: String? = null
        while (i < text.length) {
            if (isWordChar(text[i])) {
                var j = i
                while (j < text.length && isWordChar(text[j])) j++
                val w = text.substring(i, j)
                val c = fix(w, prev)?.takeIf { it.isNotEmpty() } ?: w
                out.append(c); prev = c; i = j
            } else {
                if (!text[i].isWhitespace()) prev = null
                out.append(text[i]); i++
            }
        }
        return out.toString()
    }
}
