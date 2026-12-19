package com.glass.keyboard.lex

import java.text.Normalizer

/**
 * The normal form words are matched in: case, accents and Arabic spelling variants don't count ("The" = "the",
 * "ان" = "إن"). Plain Kotlin with no Android parts: the build's lexicon generator uses this same code, so the
 * prebuilt index is sorted exactly the way the keyboard searches it.
 */
object Norm {
    fun of(lang: String, s: String): String {
        if (lang != "ar" && s.all { it.code < 128 }) {   // plain ASCII (most typing): no Unicode normalization needed
            val a = StringBuilder(s.length)
            for (c in s) if (c != '\'') a.append(c.lowercaseChar())
            return a.toString()
        }
        val b = StringBuilder(s.length)
        val low = s.lowercase()
        if (lang == "ar") {
            for (c in low) when (c) {
                'أ', 'إ', 'آ', 'ٱ' -> b.append('ا'); 'ة' -> b.append('ه'); 'ى', 'ئ' -> b.append('ي'); 'ؤ' -> b.append('و')
                in 'ً'..'ْ', in '\u0653'..'\u0655', '\u0670', 'ـ' -> {}
                else -> b.append(c)
            }
        } else {
            val d = Normalizer.normalize(low, Normalizer.Form.NFD)
            for (c in d) if (Character.getType(c) != Character.NON_SPACING_MARK.toInt() && c != '\'' && c != '’') b.append(c)
            return b.toString().replace("ß", "ss").replace("œ", "oe").replace("æ", "ae")
        }
        return b.toString()
    }
}
