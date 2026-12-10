package com.glass.keyboard

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * The keyboard's own buzz, as strong as the slider in Sound & vibration says (only the keyboard's keys; the settings
 * and the rest of the phone keep the phone's own feel). The phone's "touch feedback" has no strength, and many phones
 * drop it when their own touch vibration is off, so the keyboard drives the vibrator itself.
 *
 * Strength is made two ways: phones that can set how hard the motor runs (amplitude, Android 8+) get a short pulse at
 * that power; the others can only run it longer or shorter, so a stronger setting is a longer pulse.
 */
object Haptics {
    const val MIN = 10
    const val MAX = 100
    const val DEFAULT = 50

    /** How long (ms) and how hard (1–255, or -1 for the phone's only power) to buzz at [strength] (10–100). */
    fun plan(strength: Int, amplitude: Boolean, long: Boolean): Pair<Long, Int> {
        val s = strength.coerceIn(MIN, MAX)
        val f = (s - MIN) / (MAX - MIN).toFloat()               // 0 at the weakest, 1 at the strongest
        return if (amplitude) {
            val ms = (if (long) 30L else 12L) + (f * (if (long) 10 else 6)).toLong()
            ms to (40 + f * 215).toInt().coerceIn(1, 255)
        } else {
            val ms = (if (long) 25L else 6L) + (f * (if (long) 35 else 24)).toLong()
            ms to -1
        }
    }

    fun strength(c: Context) = Prefs.of(c).getInt(Prefs.HAPTIC_STRENGTH, DEFAULT).coerceIn(MIN, MAX)

    fun vibrator(c: Context): Vibrator? =
        if (Build.VERSION.SDK_INT >= 31) (c.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        else @Suppress("DEPRECATION") (c.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)

    /** Whether this phone can set the strength itself (otherwise the slider changes the length). */
    fun canSetStrength(c: Context) = Build.VERSION.SDK_INT >= 26 && vibrator(c)?.hasAmplitudeControl() == true

    /** One buzz at [strength] (the saved one by default); [long] for a long press. */
    fun buzz(c: Context, long: Boolean = false, strength: Int = strength(c)) {
        val v = vibrator(c)?.takeIf { it.hasVibrator() } ?: return
        val amp = canSetStrength(c)
        val (ms, power) = plan(strength, amp, long)
        runCatching {
            if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createOneShot(ms, if (amp) power else VibrationEffect.DEFAULT_AMPLITUDE))
            else @Suppress("DEPRECATION") v.vibrate(ms)
        }
    }

    /** The buzz of a key press, if vibration is on in the settings. */
    fun key(c: Context, long: Boolean = false) { if (Prefs.of(c).getBoolean(Prefs.HAPTIC, false)) buzz(c, long) }
}
