package com.glass.keyboard

/**
 * Key geometry is in "units": 1 unit = keyboard width / 1069 (the width of the SwiftKey
 * screenshots the layout was measured from). Keys are 86u wide with 22u gaps, letter rows are
 * 98u tall, the number row 79u, and rows are 30u apart.
 */
enum class KT { CHAR, SHIFT, BACK, SYM, PAGE, EMOJI, GLOBE, SPACE, ENTER, SPACER }

class Key(
    val type: KT,
    val label: String = "",
    val out: String = label,
    val hint: String? = null,
    val alts: List<String> = emptyList(),
    val w: Float = 86f,
    val fn: Boolean = false,
    val num: Boolean = false,
    val big: Boolean = false   // Arabic glyphs: larger, different baseline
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

    private val AR = listOf(
        listOf("ض" to listOf("١"), "ص" to listOf("٢"), "ث" to listOf("٣"), "ق" to listOf("٤"), "ف" to listOf("٥", "ڤ"),
            "غ" to listOf("٦"), "ع" to listOf("٧"), "ه" to listOf("٨", "ة", "هـ"), "خ" to listOf("٩"), "ح" to listOf("٠"), "ج" to listOf("چ")),
        listOf("ش" to listOf("ڜ"), "س" to listOf("#"), "ي" to listOf("ئ", "ى"), "ب" to listOf("پ"), "ل" to listOf("لا", "لأ", "لإ", "لآ"),
            "ا" to listOf("أ", "إ", "آ", "ء", "ٱ"), "ت" to listOf("="), "ن" to listOf(")"), "م" to listOf("("), "ك" to listOf("گ"), "ط" to listOf("$")),
        listOf("ذ" to listOf("-"), "ء" to listOf("ئ", "ؤ", "أ", "إ"), "ؤ" to listOf("ء"), "ر" to listOf("*"), "ى" to listOf("ئ", "ي"),
            "ة" to listOf("\"", "ه"), "و" to listOf("ؤ"), "ز" to listOf("ژ"), "ظ" to listOf("/"), "د" to listOf("+"))
    )
    private val LAT = listOf(
        listOf("q" to "%", "w" to "^", "e" to "~", "r" to "|", "t" to "[", "y" to "]", "u" to "<", "i" to ">", "o" to "{", "p" to "}"),
        listOf("a" to "@", "s" to "#", "d" to "&", "f" to "*", "g" to "-", "h" to "+", "j" to "=", "k" to "(", "l" to ")"),
        listOf("z" to "_", "x" to "$", "c" to "\"", "v" to "'", "b" to ":", "n" to ";", "m" to "/")
    )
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

    /** Letters the language's keyboard can produce, used for spelling-correction edits. */
    fun alphabet(lang: String): String = if (lang == "ar") "ضصثقفغعهخحجشسيبلاتنمكطذءؤرىةوزظدأإآئ"
    else "abcdefghijklmnopqrstuvwxyz" + (ACC[lang]?.values?.flatten()?.joinToString("") ?: "")

    fun build(lang: String, page: Int, shifted: Boolean, globe: Boolean, enter: Key, field: String = "text"): List<Row> {
        val ar = lang == "ar"
        val rows = ArrayList<Row>()
        val digitsAr = "١٢٣٤٥٦٧٨٩٠"
        rows += Row("1234567890".mapIndexed { i, c ->
            Key(KT.CHAR, c.toString(), alts = if (ar) listOf(digitsAr[i].toString()) else listOf(), num = true)
        }, NUM_H)
        when {
            page == 0 && ar -> {
                AR.forEachIndexed { i, r ->
                    val keys = r.map { (m, a) -> Key(KT.CHAR, m, hint = a.first(), alts = a, w = 76.2f, big = true) }.toMutableList()
                    if (i == 2) keys += Key(KT.BACK, w = 76.2f, fn = true)
                    rows += Row(keys, ROW_H)
                }
            }
            page == 0 -> {
                val acc = ACC[lang] ?: emptyMap()
                LAT.forEachIndexed { i, r ->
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
                    val keys = r.map { Key(KT.CHAR, it) }.toMutableList()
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
        bottom += Key(KT.EMOJI, fn = true)
        if (globe) bottom += Key(KT.GLOBE, fn = true)
        val web = field == "email" || field == "url"
        if (web) {
            // Email / web address fields: @ or / next to space, and a .com key (long-press for .net, .org, .eg …).
            bottom += if (field == "email") Key(KT.CHAR, "@", alts = listOf("_", "-", "."), fn = true) else Key(KT.CHAR, "/", alts = listOf(":", "-", "_"), fn = true)
            bottom += Key(KT.SPACE, Prefs.LANG_NAMES[lang] ?: lang, out = " ", w = if (globe) 248f else 356f)
            bottom += Key(KT.CHAR, ".", alts = listOf("-", "_", ":", "/"), fn = true)
            bottom += Key(KT.CHAR, ".com", alts = listOf(".com", ".net", ".org", ".eg", ".com.eg", ".io"), fn = true)
        } else {
            bottom += if (ar) Key(KT.CHAR, "،", hint = null, alts = listOf("؛", ","), fn = true)
            else Key(KT.CHAR, ",", alts = listOf(";", "،"), fn = true)
            bottom += Key(KT.SPACE, Prefs.LANG_NAMES[lang] ?: lang, out = " ", w = if (globe) 356f else 464f)
            bottom += Key(KT.CHAR, ".", hint = if (ar) "؟!" else ",!?",
                alts = if (ar) listOf("؟", "!", "ً", "،", ":") else listOf("?", "!", ",", "'", ":"), fn = true)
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
