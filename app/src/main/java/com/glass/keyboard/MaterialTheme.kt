package com.glass.keyboard

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Color
import android.os.Build

/**
 * The Material theme: the keyboard takes its colours from the wallpaper.
 *  - Android 12+: the phone's own Material You colours (made from the wallpaper by the system), so it matches the rest
 *    of the phone and changes when the wallpaper does.
 *  - Android 8.1–11: the wallpaper's main colour, turned into soft tones here.
 *  - Older: the keyboard's indigo.
 * Light or dark with the phone, like the other themes.
 */
object MaterialTheme {
    /** The keyboard's indigo, when the phone gives no colour. */
    const val FALLBACK_SEED = 0xFF4F46E5.toInt()

    fun of(c: Context, dark: Boolean): KbTheme =
        if (Build.VERSION.SDK_INT >= 31) system(c, dark) ?: fromSeed(seed(c), dark) else fromSeed(seed(c), dark)

    /** Android 12's palettes: neutral (backgrounds, letters), neutral variant (hints), accent 1 (the accent), accent 2 (function keys). */
    private fun system(c: Context, dark: Boolean): KbTheme? = runCatching {
        fun col(id: Int) = c.getColor(id)
        val r = android.R.color::class.java
        fun n1(tone: Int) = col(r.getField("system_neutral1_$tone").getInt(null))
        fun n2(tone: Int) = col(r.getField("system_neutral2_$tone").getInt(null))
        fun a1(tone: Int) = col(r.getField("system_accent1_$tone").getInt(null))
        fun a2(tone: Int) = col(r.getField("system_accent2_$tone").getInt(null))
        if (dark) KbTheme("material", n1(900), n1(900), n2(800), a2(800), n1(50), n2(400), 0x1AFFFFFF, a1(200), n2(700), a1(800), false, true)
        else KbTheme("material", n2(50), n2(50), n1(10), a2(100), n1(900), n2(500), 0x1F000000, a1(600), n1(10), a1(0), false, false)
    }.getOrNull()

    /** The wallpaper's main colour (Android 8.1+), or the keyboard's indigo. */
    fun seed(c: Context): Int {
        if (Build.VERSION.SDK_INT < 27) return FALLBACK_SEED
        // asked again at most every half minute: the keyboard is themed every time it shows, and this asks the system
        val now = android.os.SystemClock.uptimeMillis()
        if (seedAt != 0L && now - seedAt < 30_000) return lastSeed
        lastSeed = runCatching { WallpaperManager.getInstance(c).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)?.primaryColor?.toArgb() }
            .getOrNull() ?: FALLBACK_SEED
        seedAt = now
        return lastSeed
    }
    private var lastSeed = FALLBACK_SEED
    private var seedAt = 0L

    /** Tones of one colour: its hue, with the saturation tamed so backgrounds stay calm and letters stay readable. */
    fun fromSeed(seed: Int, dark: Boolean): KbTheme {
        val hsv = FloatArray(3); Color.colorToHSV(seed, hsv)
        val h = hsv[0]; val s = hsv[1]
        // grey wallpapers keep a grey keyboard with only a hint of colour
        fun tone(sat: Float, v: Float) = Color.HSVToColor(floatArrayOf(h, (s * sat).coerceIn(0f, 1f), v))
        val accent = Color.HSVToColor(floatArrayOf(h, s.coerceIn(0.45f, 0.85f), if (dark) 0.92f else 0.62f))
        return if (dark) KbTheme("material", tone(0.25f, 0.11f), tone(0.25f, 0.11f), tone(0.25f, 0.24f), tone(0.45f, 0.30f),
            0xFFF1F1F3.toInt(), 0xFF9A9AA2.toInt(), 0x1AFFFFFF, accent, tone(0.25f, 0.30f), 0xFF141416.toInt(), false, true)
        else KbTheme("material", tone(0.12f, 0.94f), tone(0.12f, 0.94f), tone(0.04f, 1f), tone(0.30f, 0.88f),
            0xFF1B1B1F.toInt(), 0xFF77767E.toInt(), 0x1F000000, accent, tone(0.04f, 1f), 0xFFFFFFFF.toInt(), false, false)
    }

    /** How far apart two colours are to the eye (contrast ratio, 1–21): letters must stay readable on every key. */
    fun contrast(a: Int, b: Int): Double {
        fun lum(c: Int): Double {
            fun ch(v: Int): Double { val x = v / 255.0; return if (x <= 0.03928) x / 12.92 else Math.pow((x + 0.055) / 1.055, 2.4) }
            return 0.2126 * ch(Color.red(c)) + 0.7152 * ch(Color.green(c)) + 0.0722 * ch(Color.blue(c))
        }
        val l1 = lum(a); val l2 = lum(b)
        return (maxOf(l1, l2) + 0.05) / (minOf(l1, l2) + 0.05)
    }
}
