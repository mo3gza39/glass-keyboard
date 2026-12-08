package com.glass.keyboard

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
