package com.glass.keyboard

/**
 * Punctuation and commands said out loud, in the language being spoken.
 *
 * Words that only ever mean a mark ("فاصلة", "علامة استفهام", "comma", "new line") are turned into it wherever they are
 * said. Words that are also ordinary words ("نقطة", "period", "point", "punto", "Punkt") only at the very end of what was
 * said, so "نقطة مهمة" stays as it is. A delete command works only when it is all that was said.
 */
object VoiceCommands {
    private class Mark(val phrase: String, val out: String, val anywhere: Boolean = true)

    private val MARKS: Map<String, List<Mark>> = mapOf(
        "ar" to listOf(
            Mark("علامة استفهام", "؟"), Mark("علامه استفهام", "؟"), Mark("علامة الاستفهام", "؟"),
            Mark("علامة تعجب", "!"), Mark("علامه تعجب", "!"), Mark("علامة التعجب", "!"),
            Mark("فقرة جديدة", "\n\n"), Mark("فقره جديده", "\n\n"), Mark("سطر جديد", "\n"),
            Mark("فاصلة", "،"), Mark("فاصله", "،"),
            Mark("نقطة", ".", anywhere = false), Mark("نقطه", ".", anywhere = false),
        ),
        "en" to listOf(
            Mark("question mark", "?"), Mark("exclamation mark", "!"), Mark("exclamation point", "!"),
            Mark("new paragraph", "\n\n"), Mark("new line", "\n"), Mark("comma", ","), Mark("full stop", "."),
            Mark("period", ".", anywhere = false),
        ),
        "fr" to listOf(
            Mark("point d'interrogation", "?"), Mark("point d’interrogation", "?"),
            Mark("point d'exclamation", "!"), Mark("point d’exclamation", "!"),
            Mark("nouveau paragraphe", "\n\n"), Mark("nouvelle ligne", "\n"), Mark("à la ligne", "\n"),
            Mark("virgule", ","), Mark("point final", "."), Mark("point", ".", anywhere = false),
        ),
        "es" to listOf(
            Mark("signo de interrogación", "?"), Mark("signo de exclamación", "!"),
            Mark("nuevo párrafo", "\n\n"), Mark("nueva línea", "\n"),
            Mark("coma", ","), Mark("punto final", "."), Mark("punto", ".", anywhere = false),
        ),
        "de" to listOf(
            Mark("fragezeichen", "?"), Mark("ausrufezeichen", "!"),
            Mark("neuer absatz", "\n\n"), Mark("neue zeile", "\n"),
            Mark("komma", ","), Mark("punkt", ".", anywhere = false),
        ),
    )

    private val DELETE: Map<String, Set<String>> = mapOf(
        "ar" to setOf("امسح", "امسحها", "امسحه", "امسح ده", "امسح دي", "امسح دا", "امسح الكلمة", "امسح الكلمه", "امسح اللي فات"),
        "en" to setOf("delete", "delete that", "scratch that", "erase that", "undo that"),
        "fr" to setOf("efface", "effacer", "efface ça", "supprime ça", "supprimer"),
        "es" to setOf("borra", "borrar", "borra eso", "elimina eso"),
        "de" to setOf("lösch das", "lösche das", "löschen", "lösch"),
    )

    private const val NO_SPACE_BEFORE = ",.?!:;،؛؟"

    /** True when [said] is only a delete command ("امسح", "delete that"). */
    fun isDelete(said: String, lang: String): Boolean {
        val s = said.trim().trimEnd('.', '!', '؟', '?').trim().lowercase()
        return s in (DELETE[lang] ?: emptySet())
    }

    /** [said] with the spoken marks written as marks, spaces tidied, and (in Latin languages) a capital after . ? ! */
    fun apply(said: String, lang: String): String {
        var s = " " + said.trim() + " "
        for (m in MARKS[lang] ?: emptyList()) {
            val re = Regex("(?<![\\p{L}\\p{M}])" + Regex.escape(m.phrase) + "(?![\\p{L}\\p{M}])" + if (m.anywhere) "" else "(?=[\\s.!?؟]*$)",
                RegexOption.IGNORE_CASE)
            s = re.replace(s) { " \u0000" + m.out + "\u0000 " }
        }
        if ('\u0000' !in s) return said.trim()
        s = tidy(s.replace("\u0000", ""))
        if (lang != "ar") s = capitalizeSentences(s)
        return s
    }

    /** No space before a mark, one after it; nothing around a line break. */
    private fun tidy(t: String): String {
        val sb = StringBuilder()
        for (c in t) {
            when {
                c in NO_SPACE_BEFORE -> { while (sb.endsWith(" ")) sb.setLength(sb.length - 1); sb.append(c) }
                c == '\n' -> { while (sb.endsWith(" ")) sb.setLength(sb.length - 1); sb.append(c) }
                c == ' ' -> if (sb.isNotEmpty() && !sb.endsWith(" ") && !sb.endsWith("\n")) sb.append(c)
                else -> {
                    if (sb.isNotEmpty() && sb.last() in NO_SPACE_BEFORE) sb.append(' ')
                    sb.append(c)
                }
            }
        }
        return sb.toString().trim(' ')
    }

    private fun capitalizeSentences(t: String): String {
        val sb = StringBuilder(t)
        var up = false
        for (i in sb.indices) {
            val c = sb[i]
            if (c in ".?!\n") up = true
            else if (c.isLetter()) { if (up && c.isLowerCase()) sb.setCharAt(i, c.uppercaseChar()); up = false }
        }
        return sb.toString()
    }
}
