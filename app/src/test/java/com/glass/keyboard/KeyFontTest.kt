package com.glass.keyboard

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The letter font and its weight, picked in Appearance: every font at every step, and the three-stop slider. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KeyFontTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private fun pick(font: String?, weight: Int?) {
        Prefs.of(ctx).edit().clear().apply { if (font != null) putString(Prefs.KEY_FONT, font); if (weight != null) putInt(Prefs.KEY_WEIGHT, weight) }.commit()
        Fonts.choose(ctx)
    }

    @Test fun everyFontAtEveryWeightUsesTheRightFile() {
        val expected = mapOf(
            ("system" to 1) to null, ("system" to 2) to null, ("system" to 3) to null,
            ("heavy" to 1) to null, ("heavy" to 2) to "heavy", ("heavy" to 3) to "heavy-black")
        for (f in Fonts.KEY_FONTS) for (w in Fonts.WEIGHTS) assertEquals("$f / $w", expected[f to w], Fonts.fileFor(f, w))
        assertEquals(listOf("system", "heavy"), Fonts.KEY_FONTS)
        assertEquals(1..3, Fonts.WEIGHTS)
    }

    @Test fun thePhonesFontGetsLighterOrBolderWithTheSlider() {
        assertEquals(listOf(400, 600, 800), Fonts.WEIGHTS.map { Fonts.systemWeight(it, bar = false) })
        assertEquals(listOf(500, 700, 900), Fonts.WEIGHTS.map { Fonts.systemWeight(it, bar = true) })
    }

    @Test fun theDefaultIsTheSystemFontAtMedium() {
        pick(null, null)
        assertEquals("system", Fonts.keyFont); assertEquals(2, Fonts.keyWeight)
        // the same as before the slider existed: semi-bold keys, bold suggestions
        assertSame(Fonts.w(600), Fonts.key(ctx)); assertSame(Fonts.w(700), Fonts.key(ctx, bar = true))
    }

    @Test fun unknownValuesFallBackToTheDefault() {
        pick("comic", 7)
        assertEquals("system", Fonts.keyFont); assertEquals(2, Fonts.keyWeight)
        pick("heavy", 0)
        assertEquals("heavy", Fonts.keyFont); assertEquals(2, Fonts.keyWeight)
        // Naskh Roboto was offered in Build 9 and is gone: whoever picked it gets the System font, at their weight
        pick("naskh", 3)
        assertEquals("system", Fonts.keyFont); assertEquals(3, Fonts.keyWeight)
        assertSame(Fonts.w(800), Fonts.key(ctx))
    }

    @Test fun heavyOnLightIsTheSystemFont() {
        pick("heavy", 1)
        assertSame(Fonts.w(400), Fonts.key(ctx)); assertSame(Fonts.w(500), Fonts.key(ctx, bar = true))
    }

    @Test fun everyBundledFileLoadsAndEachIsItsOwnFace() {
        val faces = HashSet<android.graphics.Typeface>()
        for (f in listOf("heavy")) for (w in Fonts.WEIGHTS) {
            val file = Fonts.fileFor(f, w) ?: continue
            ctx.assets.open("fonts/$file.ttf").close()
            pick(f, w)
            val face = Fonts.key(ctx)
            assertNotSame("$f / $w", Fonts.w(Fonts.systemWeight(w, false)), face)
            // the keys and the suggestions use the same file, loaded once
            assertSame(face, Fonts.key(ctx, bar = true)); assertSame(face, Fonts.faceFor(ctx, f, w, false))
            faces += face
        }
        assertEquals(2, faces.size)
    }

    private fun touch(v: View, action: Int, frac: Float) {
        val pad = 26 * v.resources.displayMetrics.density
        val x = pad + (v.width - 2 * pad) * frac
        val t = SystemClock.uptimeMillis()
        v.dispatchTouchEvent(MotionEvent.obtain(t, t, action, x, v.height / 2f, 0))
    }

    private fun stepped(rtl: Boolean): GlassSlider {
        val act = Robolectric.buildActivity(Activity::class.java).setup().get()
        val s = GlassSlider(act, 0xFF3D5AFE.toInt(), false).apply {
            labels = listOf("a", "b", "c"); steps = 3; progress = 1
            layoutDirection = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }
        act.setContentView(s, ViewGroup.LayoutParams(1000, ViewGroup.LayoutParams.WRAP_CONTENT))
        s.measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        s.layout(0, 0, 1000, s.measuredHeight)
        return s
    }

    @Test fun theWeightSliderHasThreeStopsAndNothingBetween() {
        val s = stepped(rtl = false)
        assertEquals(2, s.max)
        val seen = ArrayList<Int>(); s.onChange = { seen += it }
        touch(s, MotionEvent.ACTION_DOWN, 0.5f); assertEquals(1, s.progress)
        // anywhere along the track lands on the nearest of the three stops
        for ((f, want) in listOf(0.05f to 0, 0.24f to 0, 0.26f to 1, 0.6f to 1, 0.76f to 2, 1f to 2, 0.3f to 1, 0f to 0)) {
            touch(s, MotionEvent.ACTION_MOVE, f); assertEquals("at $f", want, s.progress)
        }
        touch(s, MotionEvent.ACTION_UP, 0f)
        assertTrue(seen.all { it in 0..2 })
        // each change is reported once, as it happens
        assertEquals(listOf(0, 1, 2, 1, 0), seen)
    }

    @Test fun inArabicTheSliderRunsRightToLeft() {
        val s = stepped(rtl = true)
        touch(s, MotionEvent.ACTION_DOWN, 0.02f); assertEquals(2, s.progress)
        touch(s, MotionEvent.ACTION_MOVE, 0.98f); assertEquals(0, s.progress)
        touch(s, MotionEvent.ACTION_UP, 0.98f)
    }

    @Test fun theAppearancePageSavesTheFontAndTheWeight() {
        Prefs.of(ctx).edit().clear().commit()
        val a = Robolectric.buildActivity(SettingsActivity::class.java, Intent().putExtra(SettingsActivity.EXTRA_PAGE, SettingsPage.LOOK.name)).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        fun all(v: View): List<View> = if (v is ViewGroup) listOf(v) + (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else listOf(v)
        val views = all(a.window.decorView)
        views.filterIsInstance<TextView>().first { it.text == "Heavy" }.performClick()
        assertEquals("heavy", Prefs.of(ctx).getString(Prefs.KEY_FONT, null))
        val slider = views.filterIsInstance<GlassSlider>().first { it.labels.size == 3 }
        assertEquals(3, slider.steps); assertEquals(1, slider.progress)
        slider.progress = 2
        assertEquals(3, Prefs.of(ctx).getInt(Prefs.KEY_WEIGHT, 0))
        slider.progress = 0
        assertEquals(1, Prefs.of(ctx).getInt(Prefs.KEY_WEIGHT, 0))
        // Heavy on light: the note that it is the System font shows
        val note = views.filterIsInstance<TextView>().first { it.text == a.getString(R.string.key_weight_heavy_light) }
        assertEquals(View.VISIBLE, note.visibility)
        slider.progress = 1
        assertEquals(View.GONE, note.visibility)
        views.filterIsInstance<TextView>().first { it.text == a.getString(R.string.key_font_system) }.performClick()
        slider.progress = 0
        assertEquals("system", Prefs.of(ctx).getString(Prefs.KEY_FONT, null))
        // the System font has its own light weight, so no note
        assertEquals(View.GONE, note.visibility)
        assertTrue(views.none { it is TextView && it.text == "Naskh Roboto" })
        assertNotNull(views.filterIsInstance<TextView>().firstOrNull { it.text == SettingsActivity.KEY_FONT_SAMPLE })
    }
}
