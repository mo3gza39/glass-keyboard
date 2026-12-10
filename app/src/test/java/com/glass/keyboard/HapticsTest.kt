package com.glass.keyboard

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The keyboard's buzz: stronger with the slider, only when vibration is on, and never out of the motor's range. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HapticsTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Test fun strongerMeansMorePowerOrALongerBuzz() {
        for (amp in listOf(true, false)) for (long in listOf(false, true)) {
            var last = Haptics.plan(Haptics.MIN, amp, long)
            for (s in Haptics.MIN + 1..Haptics.MAX) {
                val p = Haptics.plan(s, amp, long)
                assertTrue("$s $amp $long", p.first >= last.first && p.second >= last.second)
                last = p
            }
            val weak = Haptics.plan(Haptics.MIN, amp, long); val strong = Haptics.plan(Haptics.MAX, amp, long)
            assertTrue(if (amp) strong.second > weak.second else strong.first > weak.first)
        }
    }

    @Test fun powerAndLengthStayInRange() {
        for (s in -5..200) for (amp in listOf(true, false)) for (long in listOf(false, true)) {
            val (ms, power) = Haptics.plan(s, amp, long)
            assertTrue(ms in 6L..70L)
            if (amp) assertTrue(power in 1..255) else assertEquals(-1, power)
        }
        // out-of-range strengths are held at the ends
        assertEquals(Haptics.plan(Haptics.MIN, true, false), Haptics.plan(0, true, false))
        assertEquals(Haptics.plan(Haptics.MAX, true, false), Haptics.plan(500, true, false))
    }

    @Test fun aKeyBuzzesOnlyWhenVibrationIsOn() {
        val vib = shadowOf(Haptics.vibrator(ctx))
        Prefs.of(ctx).edit().clear().putBoolean(Prefs.HAPTIC, false).commit()
        Haptics.key(ctx)
        assertFalse(vib.isVibrating)
        Prefs.of(ctx).edit().putBoolean(Prefs.HAPTIC, true).putInt(Prefs.HAPTIC_STRENGTH, 100).commit()
        Haptics.key(ctx)
        assertTrue(vib.isVibrating)
        assertEquals(Haptics.plan(100, Haptics.canSetStrength(ctx), false).first, vib.milliseconds)
    }

    @Test fun theDefaultIsTheMiddle() {
        Prefs.of(ctx).edit().clear().commit()
        assertEquals(50, Haptics.strength(ctx))
        Prefs.of(ctx).edit().putInt(Prefs.HAPTIC_STRENGTH, 9999).commit()
        assertEquals(Haptics.MAX, Haptics.strength(ctx))
    }
}
