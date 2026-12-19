package com.glass.keyboard

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration

object Prefs {
    fun of(c: Context): SharedPreferences = c.getSharedPreferences("glass", Context.MODE_PRIVATE)
    fun blockOffensive(p: SharedPreferences) = p.getBoolean(BLOCK_OFFENSIVE, BuildConfig.BLOCK_OFFENSIVE)
    const val THEME = "theme"        // auto | light | dark | glass
    const val SOUND = "sound"        // modern | classic | off
    const val VOLUME = "volume"      // 0..100
    const val HAPTIC = "haptic"
    const val HAPTIC_STRENGTH = "haptic_strength"  // 10..100: how strong the keyboard's buzz is (default 50); see Haptics
    const val SWIPE = "swipe_space"  // true: swipe on space switches language, globe hidden
    const val LANGS = "langs"        // comma list of enabled language ids
    const val LANG = "lang"          // current language id
    const val TR_TO = "tr_to"
    const val SUGG = "sugg"
    const val POPUP = "key_popup"
    const val AUTOCORRECT = "autocorrect"
    const val INTRO_CLIP = "intro_clip"   // the clipboard explained itself (once)
    const val INTRO_MORE = "intro_more"   // the tools panel explained itself (once)
    const val HIDE_BUTTON = "hide_button"     // the hide button comes after a while without typing
    const val HIDE_GLOW_N = "hide_glow_n"     // how many times it came glowing
    const val SWIPE_TAUGHT = "swipe_taught"   // "swipe the toolbar down" was shown (once)
    const val WELCOMED = "welcomed"     // the welcome screens were seen or skipped
    const val TIP_LEFT = "tip_left_done"     // the first correction explained "one letter back" (once)
    const val HINTS = "key_hints"      // small symbols on the keys
    const val REAL_BLUR = "real_blur"  // Liquid: blur what is behind the keyboard (Android 12+, when the phone allows it)
    const val HEIGHT = "height_scale"  // keyboard height, 70..140 (percent)
    const val LOWER = "lower_keyboard"  // how far the keys go down into the navigation bar's strip, 0..100 (percent of it); 0 = above it
    const val DIGITS = "digits_style"  // ar | en: the digits on the number row and the number pad (default Arabic ١٢٣; long press gives the other)
    const val EMOJI_ROW = "emoji_row"  // a row with your 8 most used emoji above the letters (off by default)
    const val TR_ONLINE = "tr_online"  // translate online with MyMemory (falls back to the on-device model)
    /** Off until you turn it on: what you type is sent to MyMemory only when you chose that. */
    const val TR_ONLINE_DEFAULT = false
    const val MM_EMAIL = "mymemory_email"  // optional: sent to MyMemory so it allows ~50,000 characters a day instead of ~5,000
    const val SECOND = "second_lang"   // "" | es | de | fr: the keyboard is Arabic, and switching gives English merged with this language
    const val LEARN = "learn"          // learn new words, numbers and emoji habits while typing (on by default)
    const val CLIP_KEEP = "clip_keep"  // hours an unpinned clipboard item is kept: 1, 24, 168 (a week, default), 0 = until deleted
    const val MY_EMAILS = "my_emails"  // your own addresses, offered first in email fields
    const val BLOCK_OFFENSIVE = "block_offensive"   // swear words and slurs never offered (on in Build, off in V)
    const val SPACE_AFTER_PICK = "space_after_pick" // a space after a picked suggestion (on by default)
    const val SHOTS = "shots"          // a new screenshot offered in the strip and the last ones in the clipboard (needs the photos permission)
    const val COMMANDS = "commands"    // quick commands /ar /en /fix typed at the end of a sentence
    const val INLINE_AUTOFILL = "inline_autofill"  // passwords / cards / addresses from the autofill service in the strip (Android 11+)
    const val ONE_HAND = "one_hand"    // off | left | right: the letters narrower, on one side of the screen
    const val KEY_FONT = "key_font"    // system | heavy: the font of the keys and the suggestion strip (default system)
    const val KEY_WEIGHT = "key_weight" // 1 light | 2 medium | 3 bold: how bold that font is (default 2); see Fonts.fileFor
    const val STATS = "stats"          // count typing statistics (numbers only); on by default

    /**
     * Settings saved by older versions, renamed once: the sound sets were "ios" (now "modern") and "modern" (now
     * "classic"). The sounds themselves are the same files; only the names changed.
     */
    fun migrate(p: SharedPreferences) {
        if (p.getInt("prefs_version", 0) >= 1) return
        val e = p.edit()
        when (p.getString(SOUND, null)) { "ios" -> e.putString(SOUND, "modern"); "modern" -> e.putString(SOUND, "classic") }
        e.putInt("prefs_version", 1).apply()
    }

    /** Shape of the Latin letters for [lang]: qwerty | azerty | qwertz. */
    fun layoutKey(lang: String) = "layout_$lang"
    fun layout(p: SharedPreferences, lang: String): String =
        (p.getString(layoutKey(lang), "qwerty") ?: "qwerty").takeIf { it in listOf("qwerty", "azerty", "qwertz") } ?: "qwerty"

    /** Auto-correct for one language (the general switch has to be on too). */
    fun autocorrectKey(lang: String) = "autocorrect_$lang"

    val ALL_LANGS = listOf("ar", "en", "fr", "es", "de")
    val LANG_NAMES = mapOf("ar" to "العربية", "en" to "English", "fr" to "Français", "es" to "Español", "de" to "Deutsch")

    /** The language one of the keyboard's subtypes stands for: its extra value ("lang=ar"), else the start of its locale. */
    fun subtypeLang(s: android.view.inputmethod.InputMethodSubtype?): String? {
        if (s == null) return null
        val x = s.extraValue.split(',').firstOrNull { it.startsWith("lang=") }?.substring(5)
        return x?.ifEmpty { null } ?: s.locale.substringBefore('_').substringBefore('-').ifEmpty { null }
    }

    /** The language merged with English ("es", "de", "fr"), or "" when English stands alone. */
    fun second(p: SharedPreferences): String = (p.getString(SECOND, "") ?: "").takeIf { it in listOf("es", "de", "fr") } ?: ""

    fun enabledLangs(p: SharedPreferences): List<String> {
        // with a merged pair the keyboard has two layouts: Arabic, and English together with the second language
        if (second(p).isNotEmpty()) return listOf("ar", "en")
        val l = (p.getString(LANGS, null) ?: ALL_LANGS.joinToString(",")).split(",").filter { it in ALL_LANGS }
        return l.ifEmpty { listOf("ar", "en") }
    }
}

class KbTheme(
    val name: String,
    val bg: Int, val bar: Int, val key: Int, val fn: Int, val fg: Int, val hint: Int,
    val line: Int, val acc: Int, val pop: Int, val glass: Boolean, val dark: Boolean,
    /** Glass only: how opaque the frosted keys are (letter keys; function keys get ~60% of it). */
    val glassBase: Float = 0f,
    /** Liquid: floating panel, flat soft keys, regular-weight letters, capsule toolbar. */
    val liquid: Boolean = false
) {
    /** Text and icons drawn on the accent colour: white or near-black, whichever reads better on it, in every theme. */
    val onAcc: Int = if (MaterialTheme.contrast(0xFFFFFFFF.toInt(), acc or 0xFF000000.toInt()) >=
        MaterialTheme.contrast(0xFF141416.toInt(), acc or 0xFF000000.toInt())) 0xFFFFFFFF.toInt() else 0xFF141416.toInt()

    companion object {
        // One accent everywhere: royal blue #3D5AFE on light themes, its lighter shade #6B8CFF on dark ones (Glass night keeps white)
        val LIGHT = KbTheme("light", 0xFFD8D8D8.toInt(), 0xFFFAFAFA.toInt(), 0xFFFAFAFA.toInt(), 0xFFEDEDED.toInt(),
            0xFF2B2B2B.toInt(), 0xFF9B9B9B.toInt(), 0x1F000000, 0xFF3D5AFE.toInt(), 0xFFFAFAFA.toInt(), false, false)
        val DARK = KbTheme("dark", 0xFF141416.toInt(), 0xFF1F1F22.toInt(), 0xFF3A3A3E.toInt(), 0xFF2A2A2E.toInt(),
            0xFFF2F2F2.toInt(), 0xFF8E8E93.toInt(), 0x1AFFFFFF, 0xFF6B8CFF.toInt(), 0xFF4A4A4F.toInt(), false, true)
        /** Night glass: dark scrim over the picture, smoky keys, white letters. */
        val GLASS = KbTheme("glass", 0x66000000, 0x26000000, 0x29FFFFFF, 0x14FFFFFF,
            0xFFFFFFFF.toInt(), 0xB3FFFFFF.toInt(), 0x33FFFFFF, 0xFFFFFFFF.toInt(), 0xF0202230.toInt(), true, true, 0.13f)
        /** Day glass: light frosted scrim, milky keys, dark letters. */
        val GLASS_LIGHT = KbTheme("glass", 0x59FFFFFF, 0x4DFFFFFF, 0x8CFFFFFF.toInt(), 0x59FFFFFF,
            0xFF1C1D22.toInt(), 0x99000000.toInt(), 0x80FFFFFF.toInt(), 0xFF3D5AFE.toInt(), 0xF5FFFFFF.toInt(), true, false, 0.50f)

        /** Liquid, night: smoky panel, soft translucent keys. */
        val LIQUID = KbTheme("liquid", 0xB3141418.toInt(), 0x33FFFFFF, 0x2EFFFFFF, 0x17FFFFFF,
            0xFFFFFFFF.toInt(), 0x8CFFFFFF.toInt(), 0x1AFFFFFF, 0xFF6B8CFF.toInt(), 0xF22C2C32.toInt(), false, true, liquid = true)
        /** Liquid, day: milky panel, near-white keys, dark letters. */
        val LIQUID_LIGHT = KbTheme("liquid", 0xB8EEF0F5.toInt(), 0x8CFFFFFF.toInt(), 0xE6FFFFFF.toInt(), 0x80D5D8E0.toInt(),
            0xFF1C1C1E.toInt(), 0x8A3C3C43.toInt(), 0x14000000, 0xFF3D5AFE.toInt(), 0xFAFFFFFF.toInt(), false, false, liquid = true)

        fun current(c: Context): KbTheme {
            val sysDark = (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            return when (Prefs.of(c).getString(Prefs.THEME, "auto")) {
                "light" -> LIGHT
                "dark" -> DARK
                "glass" -> if (sysDark) GLASS else GLASS_LIGHT
                "liquid" -> if (sysDark) LIQUID else LIQUID_LIGHT
                "material" -> MaterialTheme.of(c, sysDark)
                else -> if (sysDark) DARK else LIGHT
            }
        }
    }
}

/** Weighted fonts that also work before Android 9 (Typeface.create with an int weight is API 28). */
object Fonts {
    private val cache = HashMap<Int, android.graphics.Typeface>()
    fun w(weight: Int): android.graphics.Typeface = cache.getOrPut(weight) {
        if (android.os.Build.VERSION.SDK_INT >= 28) android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, weight, false)
        else if (weight >= 600) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
    }

    /** The choices of [Prefs.KEY_FONT], in the order the settings show them. A saved font no longer offered (Naskh
     *  Roboto, in Build 9) reads as System. */
    val KEY_FONTS = listOf("system", "heavy")
    /** The steps of [Prefs.KEY_WEIGHT]: 1 light, 2 medium (the default), 3 bold. Nothing in between. */
    val WEIGHTS = 1..3
    const val DEFAULT_WEIGHT = 2

    /**
     * The bundled file for [font] at weight [step], or null for the phone's own font:
     *  - system: always the phone's font.
     *  - heavy: light has no Heavy file, so it is the phone's font; then Heavy, then Heavy Black.
     */
    fun fileFor(font: String, step: Int): String? = when (font) {
        "heavy" -> when (step) { 1 -> null; 3 -> "heavy-black"; else -> "heavy" }
        else -> null
    }

    /** The phone's font weight for [step]: the keys 400 / 600 / 800, the suggestion strip a step bolder (500 / 700 / 900). */
    fun systemWeight(step: Int, bar: Boolean): Int = (when (step) { 1 -> 400; 3 -> 800; else -> 600 }) + (if (bar) 100 else 0)

    /**
     * The font and weight picked for the keys and the suggestion strip. Read once each time the keyboard shows
     * ([choose]), not on every frame. A value the app doesn't know falls back to the default.
     */
    @Volatile var keyFont = "system"; private set
    @Volatile var keyWeight = DEFAULT_WEIGHT; private set
    fun choose(c: android.content.Context) {
        val p = Prefs.of(c)
        keyFont = p.getString(Prefs.KEY_FONT, "system")?.takeIf { it in KEY_FONTS } ?: "system"
        keyWeight = p.getInt(Prefs.KEY_WEIGHT, DEFAULT_WEIGHT).takeIf { it in WEIGHTS } ?: DEFAULT_WEIGHT
    }

    private val files = HashMap<String, android.graphics.Typeface>()
    /** The face for [font] at [step]; [bar] for the suggestion strip. A file that fails to load gives the phone's font. */
    fun faceFor(c: android.content.Context, font: String, step: Int, bar: Boolean): android.graphics.Typeface {
        val file = fileFor(font, step) ?: return w(systemWeight(step, bar))
        return synchronized(files) {
            files.getOrPut(file) {
                runCatching { android.graphics.Typeface.createFromAsset(c.assets, "fonts/$file.ttf") }.getOrNull()
                    ?: return w(systemWeight(step, bar))
            }
        }
    }
    /** The face the keyboard uses now (see [choose]). */
    fun key(c: android.content.Context, bar: Boolean = false) = faceFor(c, keyFont, keyWeight, bar)
}
