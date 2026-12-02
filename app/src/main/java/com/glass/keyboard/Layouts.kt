package com.glass.keyboard

/**
 * Key geometry is in "units": 1 unit = keyboard width / 1069 (the width of the SwiftKey
 * screenshots the layout was measured from). Keys are 86u wide with 22u gaps, letter rows are
 * 98u tall, the number row 79u, and rows are 30u apart.
 */
enum class KT { CHAR, SHIFT, BACK, SYM, PAGE, NUMPAD, EMOJI, GLOBE, SPACE, ENTER, SPACER }

class Key(
    val type: KT,
    val label: String = "",
    val out: String = label,
    val hint: String? = null,
    val alts: List<String> = emptyList(),
    val w: Float = 86f,
    val fn: Boolean = false,
    val num: Boolean = false,
    val big: Boolean = false,  // Arabic glyphs: larger, different baseline
    /** Number pad keys: larger face, centred in a tall key. */
    val pad: Boolean = false,
    /** Fully rounded ends (the pills of the number pad). */
    val pill: Boolean = false,
    /** Tall key covering this many rows (the + - * / column of the number pad). */
    val span: Int = 1,
    /** Stacked tap zones of a tall key, top to bottom: each one types its own text. */
    val parts: List<String> = emptyList(),
    /** Long-press popup laid out in rows of this many cells (0 = one row). */
    val altCols: Int = 0
) {
    var x = 0f; var y = 0f; var width = 0f; var height = 0f
    val cx get() = x + width / 2
}

class Row(val keys: List<Key>, val h: Float)

object Layouts {
    const val U_W = 1069f
    const val GAP = 22f
    const val ROW_GAP = 30f
    const val NUM_H = 79f
    const val ROW_H = 98f
    const val TOP_PAD = 13f
    const val BOTTOM_PAD = 26f
    const val TOTAL_H = TOP_PAD + NUM_H + ROW_GAP * 4 + ROW_H * 4 + BOTTOM_PAD

    /** Page ids: 0 letters, 1 symbols, 2 more symbols, 3 number pad. */
    const val PAGE_NUMPAD = 3
    /** Face of the pad's space key: drawn as a bracket by KeyboardView (not a font glyph). */
    const val SPACE_GLYPH = "\u2423"
    // The pad has four rows instead of five, so it is as tall as the letter keyboard: 3 x 134 + 99 = 79 + 4 x 98 + 30.
    private const val PAD_H = 134f
    private const val PAD_BOTTOM_H = 99f

    private val AR = listOf(
        listOf("ض" to listOf("١"), "ص" to listOf("٢"), "ث" to listOf("٣"), "ق" to listOf("٤"), "ف" to listOf("٥", "ڤ"),
            "غ" to listOf("٦"), "ع" to listOf("٧"), "ه" to listOf("٨", "ة", "هـ"), "خ" to listOf("٩"), "ح" to listOf("٠"), "ج" to listOf("چ")),
        listOf("ش" to listOf("ڜ"), "س" to listOf("#"), "ي" to listOf("ئ", "ى"), "ب" to listOf("پ"), "ل" to listOf("لا", "لأ", "لإ", "لآ"),
            "ا" to listOf("أ", "إ", "آ", "ء", "ٱ"), "ت" to listOf("ـ", "="), "ن" to listOf(")"), "م" to listOf("("), "ك" to listOf("گ"), "ط" to listOf("$")),
        listOf("ذ" to listOf("-", "ـ"), "ء" to listOf("ئ", "ؤ", "أ", "إ"), "ؤ" to listOf("ء"), "ر" to listOf("*"), "ى" to listOf("ئ", "ي"),
            "ة" to listOf("\"", "ه"), "و" to listOf("ؤ"), "ز" to listOf("ژ"), "ظ" to listOf("/"), "د" to listOf("+"))
    )
    /** Letter rows of each Latin shape; the small symbols stay in the same places whatever the shape. */
    val SHAPES = mapOf(
        "qwerty" to listOf("qwertyuiop", "asdfghjkl", "zxcvbnm"),
        "azerty" to listOf("azertyuiop", "qsdfghjklm", "wxcvbn'"),
        "qwertz" to listOf("qwertzuiop", "asdfghjkl", "yxcvbnm")
    )
    private val HINTS = listOf(
        listOf("%", "^", "~", "|", "[", "]", "<", ">", "{", "}"),
        listOf("@", "#", "&", "*", "-", "+", "=", "(", ")", "!"),
        listOf("_", "$", "\"", "'", ":", ";", "/")
    )
    private fun latRows(shape: String) = (SHAPES[shape] ?: SHAPES.getValue("qwerty")).mapIndexed { i, r ->
        r.mapIndexed { j, c -> c.toString() to HINTS[i][j] }
    }
    private val ACC = mapOf(
        "en" to mapOf("e" to listOf("é", "è", "ê", "ë"), "a" to listOf("á", "à", "â", "ä"), "o" to listOf("ó", "ô", "ö"),
            "u" to listOf("ú", "ü"), "i" to listOf("í", "ï"), "c" to listOf("ç"), "n" to listOf("ñ")),
        "fr" to mapOf("e" to listOf("é", "è", "ê", "ë"), "a" to listOf("à", "â", "æ"), "c" to listOf("ç"), "u" to listOf("ù", "û", "ü"),
            "i" to listOf("î", "ï"), "o" to listOf("ô", "œ"), "y" to listOf("ÿ")),
        "es" to mapOf("n" to listOf("ñ"), "a" to listOf("á"), "e" to listOf("é"), "i" to listOf("í"), "o" to listOf("ó"), "u" to listOf("ú", "ü")),
        "de" to mapOf("a" to listOf("ä"), "o" to listOf("ö"), "u" to listOf("ü"), "s" to listOf("ß"))
    )
    private val SYM1 = listOf(
        listOf("@", "#", "$", "_", "&", "-", "+", "(", ")", "/"),
        listOf("*", "\"", "'", ":", ";", "!", "?", "~", "|"),
        listOf("<", ">", "[", "]", "{", "}", "=")
    )
    private val SYM2 = listOf(
        listOf("£", "€", "¥", "¢", "©", "®", "™", "°", "•", "%"),
        listOf("×", "÷", "±", "≠", "≈", "…", "¿", "¡", "§"),
        listOf("«", "»", "“", "”", "‰", "\\", "^")
    )

    /** Faces of the digits, in the order 1 2 3 4 5 6 7 8 9 0. */
    private const val DIG_EN = "1234567890"
    private const val DIG_AR = "\u0661\u0662\u0663\u0664\u0665\u0666\u0667\u0668\u0669\u0660"

    /** Fractions that start with a digit: they come with a long press on it, after the digit in the other script. */
    private val FRACTIONS = mapOf(
        '1' to listOf("\u00BD", "\u2153", "\u00BC", "\u2155", "\u2159", "\u2150", "\u215B", "\u2151", "\u2152"),
        '2' to listOf("\u2154", "\u2156"), '3' to listOf("\u00BE", "\u2157", "\u215C"), '4' to listOf("\u2158"),
        '5' to listOf("\u215A", "\u215D"), '7' to listOf("\u215E")
    )

    /** The face of digit [d] (0..9) in the chosen script. */
    fun digitFace(d: Int, arabic: Boolean): String = (if (arabic) DIG_AR else DIG_EN)[(d + 9) % 10].toString()

    /** Long-press choices of digit [d]: the digit in the other script first (it sits next to the finger), then its fractions. */
    fun digitAlts(d: Int, arabic: Boolean): List<String> = listOf(digitFace(d, !arabic)) + (FRACTIONS[d.digitToChar()] ?: emptyList())

    /**
     * Long-press choices on the symbol pages: the Arabic forms, the tatweel (ـ, to stretch a word: تـــمام), dashes,
     * quotes and currencies that have no key of their own.
     */
    private val SYM_ALTS = mapOf(
        "-" to listOf("ـ", "–", "—", "•"), "_" to listOf("ـ"), "?" to listOf("؟", "¿"), "!" to listOf("¡", "‼"),
        "%" to listOf("٪", "‰"), "*" to listOf("×", "٭", "★"), "/" to listOf("÷", "\\"), ";" to listOf("؛"),
        "\"" to listOf("«", "»", "“", "”", "„"), "'" to listOf("‘", "’", "`"), "$" to listOf("€", "£", "¥", "¢", "₹", "﷼"),
        "(" to listOf("[", "{", "<"), ")" to listOf("]", "}", ">"), "=" to listOf("≠", "≈", "±"), "+" to listOf("±"),
        "." to listOf("…", "·"), "~" to listOf("≈"), "#" to listOf("№"), "&" to listOf("§"), "@" to listOf("©", "®")
    )

    /** The name on the space bar: "English / Español" when English is merged with a second language. */
    private fun spaceLabel(lang: String, merged: Boolean, second: String): String =
        if (merged) "English / ${Prefs.LANG_NAMES[second] ?: second}" else Prefs.LANG_NAMES[lang] ?: lang

    /** Letters the language's keyboard can produce, used for spelling-correction edits. */
    fun alphabet(lang: String): String = if (lang == "ar") "ضصثقفغعهخحجشسيبلاتنمكطذءؤرىةوزظدأإآئ"
    else "abcdefghijklmnopqrstuvwxyz" + (ACC[lang]?.values?.flatten()?.joinToString("") ?: "")

    /**
     * Number pad: a tall + - * / column, 1-9 in the middle, % space backspace on the right,
     * and a bottom row with the letters pill, comma, symbols, 0, =, dot and the enter pill.
     * Column widths: 140 + 3 x 230 + 140 (+ 4 gaps) = the same 1058 as every other row.
     */
    private fun numpad(ar: Boolean, arDigits: Boolean): List<Row> {
        fun digit(d: Int) = Key(KT.CHAR, digitFace(d, arDigits), alts = digitAlts(d, arDigits),
            w = 230f, num = true, pad = true, altCols = if (digitAlts(d, arDigits).size > 6) 5 else 0)
        val colW = 140f
        val rows = ArrayList<Row>()
        rows += Row(listOf(
            Key(KT.CHAR, "+", w = colW, fn = true, pad = true, span = 3, parts = listOf("+", "-", "*", "/")),
            digit(1), digit(2), digit(3),
            Key(KT.CHAR, "%", alts = listOf("\u2030", "\u00B0", "$", "\u20AC"), w = colW, fn = true, pad = true)
        ), PAD_H)
        rows += Row(listOf(
            Key(KT.SPACER, w = colW),
            digit(4), digit(5), digit(6),
            Key(KT.SPACE, SPACE_GLYPH, out = " ", w = colW, fn = true, pad = true)
        ), PAD_H)
        rows += Row(listOf(
            Key(KT.SPACER, w = colW),
            digit(7), digit(8), digit(9),
            Key(KT.BACK, w = colW, fn = true, pad = true)
        ), PAD_H)
        rows += Row(listOf(
            Key(KT.SYM, if (ar) "\u0623\u0628\u062C" else "ABC", w = colW, fn = true, pad = true, pill = true),
            Key(KT.CHAR, if (ar) "\u060C" else ",", alts = if (ar) listOf(",", "\u061B") else listOf(";", "\u060C"), w = 90f, fn = true, pad = true, num = true),
            Key(KT.PAGE, "!?#", w = 118f, pad = true),
            digit(0),
            Key(KT.CHAR, "=", alts = listOf("\u2260", "\u2248", "<", ">"), w = 118f, pad = true, num = true),
            Key(KT.CHAR, ".", alts = listOf(":", ",", "/"), w = 90f, fn = true, pad = true, num = true),
            Key(KT.ENTER, w = colW, fn = true, pad = true, pill = true)
        ), PAD_BOTTOM_H)
        return rows
    }

    /** [digits]: "ar" for ١٢٣ on the number row and the number pad, "en" for 123. Either way a long press gives the other script and the fractions. */
    fun build(lang: String, page: Int, shifted: Boolean, globe: Boolean, enter: Key, field: String = "text", digits: String = "en", second: String = "",
              shape: String = "qwerty"): List<Row> {
        // English merged with a second language: the accents of both on one keyboard
        val merged = lang == "en" && second.isNotEmpty()
        val ar = lang == "ar"
        val arDigits = digits == "ar"
        if (page == PAGE_NUMPAD) return numpad(ar, arDigits)
        val rows = ArrayList<Row>()
        rows += Row((1..10).map { n ->
            val d = n % 10
            // one row: even the 10 choices of 1 fit across the keyboard, and a second row would rise past the top of the window
            Key(KT.CHAR, digitFace(d, arDigits), alts = digitAlts(d, arDigits), num = true)
        }, NUM_H)
        when {
            page == 0 && ar -> {
                AR.forEachIndexed { i, r ->
                    // the digit on the first row's keys follows the chosen script too
                    val keys = r.map { (m, a0) ->
                        val a = a0.map { x -> val k = DIG_AR.indexOf(x); if (k >= 0) digitFace((k + 1) % 10, arDigits) else x }
                        Key(KT.CHAR, m, hint = a.first(), alts = a, w = 76.2f, big = true)
                    }.toMutableList()
                    if (i == 2) keys += Key(KT.BACK, w = 76.2f, fn = true)
                    rows += Row(keys, ROW_H)
                }
            }
            page == 0 -> {
                val acc: Map<String, List<String>> = if (merged) {
                    val a = ACC["en"].orEmpty(); val b = ACC[second].orEmpty()
                    (a.keys + b.keys).associateWith { ((a[it] ?: emptyList()) + (b[it] ?: emptyList())).distinct() }
                } else ACC[lang] ?: emptyMap()
                latRows(shape).forEachIndexed { i, r ->
                    val keys = r.map { (m, h) ->
                        val out = if (shifted) m.uppercase() else m
                        val a = listOf(h) + (acc[m] ?: emptyList()).map { if (shifted) it.uppercase() else it }
                        Key(KT.CHAR, out, out, hint = h, alts = a)
                    }.toMutableList()
                    if (i == 2) {
                        keys.add(0, Key(KT.SPACER, w = 0f)); keys.add(0, Key(KT.SHIFT, w = 118f, fn = true))
                        keys += Key(KT.SPACER, w = 0f); keys += Key(KT.BACK, w = 118f, fn = true)
                    }
                    rows += Row(keys, ROW_H)
                }
            }
            else -> {
                val src = if (page == 1) SYM1 else SYM2
                src.forEachIndexed { i, r ->
                    val keys = r.map { Key(KT.CHAR, it, alts = SYM_ALTS[it] ?: emptyList()) }.toMutableList()
                    if (i == 2) {
                        keys.add(0, Key(KT.SPACER, w = 0f))
                        keys.add(0, Key(KT.PAGE, if (page == 1) "=\\<" else "?123", w = 118f, fn = true))
                        keys += Key(KT.SPACER, w = 0f); keys += Key(KT.BACK, w = 118f, fn = true)
                    }
                    rows += Row(keys, ROW_H)
                }
            }
        }
        val symLabel = if (page != 0) (if (ar) "أبت" else "ABC") else (if (ar) "؟١٢٣" else "123")
        val bottom = ArrayList<Key>()
        bottom += Key(KT.SYM, symLabel, fn = true)
        // Symbol pages get a key to the number pad, right next to the space bar (it takes its room from the bar).
        val padKey = (page == 1 || page == 2) && field == "text"
        val web = field == "email" || field == "url"
        if (web) bottom += Key(KT.EMOJI, fn = true)
        if (globe && web) bottom += Key(KT.GLOBE, fn = true)
        if (web) {
            // Email / web address fields: @ or / next to space, and a .com key (long-press for .net, .org, .eg …).
            bottom += if (field == "email") Key(KT.CHAR, "@", alts = listOf("_", "-", "."), fn = true) else Key(KT.CHAR, "/", alts = listOf(":", "-", "_"), fn = true)
            bottom += Key(KT.SPACE, spaceLabel(lang, merged, second), out = " ", w = if (globe) 248f else 356f)
            bottom += Key(KT.CHAR, ".", alts = listOf("-", "_", ":", "/"), fn = true)
            bottom += Key(KT.CHAR, ".com", alts = listOf(".com", ".net", ".org", ".eg", ".com.eg", ".io"), fn = true)
        } else {
            // the comma sits next to the symbols key and the emoji key next to the space bar, where the thumb is
            bottom += if (ar) Key(KT.CHAR, "،", hint = null, alts = listOf("؛", ","), fn = true)
            else Key(KT.CHAR, ",", alts = listOf(";", "،"), fn = true)
            if (globe) bottom += Key(KT.GLOBE, fn = true)
            bottom += Key(KT.EMOJI, fn = true)
            if (padKey) bottom += Key(KT.NUMPAD, "0-9", fn = true)
            bottom += Key(KT.SPACE, spaceLabel(lang, merged, second), out = " ", w = (if (globe) 356f else 464f) - (if (padKey) 108f else 0f))
            bottom += Key(KT.CHAR, ".", hint = if (ar) "؟!" else ",!?",
                alts = if (ar) listOf("؟", "!", "،", ":", "ّ", "ْ", "َ", "ُ", "ِ", "ً", "ٌ", "ٍ")
                    else listOf("?", "!", ",", "'", ":") + (if (merged && second == "es") listOf("¿", "¡") else emptyList()),
                altCols = if (ar) 6 else 0, fn = true)
        }
        bottom += enter
        rows += Row(bottom, ROW_H)
        return rows
    }
}

/** Vertical unit: the horizontal unit times the user's height setting, capped so the keyboard never eats the screen. */
fun vScale(ctx: android.content.Context, width: Int): Float {
    val u = width / Layouts.U_W
    val scale = Prefs.of(ctx).getInt(Prefs.HEIGHT, 100).coerceIn(70, 140) / 100f
    val cap = ctx.resources.displayMetrics.heightPixels * 0.55f / Layouts.TOTAL_H
    return minOf(u * scale, cap)
}
