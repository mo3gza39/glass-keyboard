package com.glass.keyboard

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.test.core.app.ApplicationProvider
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The README pictures, drawn by the keyboard's own code: ./gradlew testPublicReleaseUnitTest --tests '*ScreenshotsTest*'
 * -Dscreenshots=docs (skipped otherwise, so CI never writes files).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenshotsTest {
    private val out = System.getProperty("screenshots")

    private fun shot(name: String, theme: String, lang: String, night: Boolean, font: String = "system", weight: Int = 2, page: Int = 0,
                     pose: (GlassIME) -> Unit = {}) {
        val ctx0: Context = ApplicationProvider.getApplicationContext()
        val cfg = Configuration(ctx0.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or (if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
        }
        ctx0.resources.updateConfiguration(cfg, ctx0.resources.displayMetrics)
        Prefs.of(ctx0).edit().clear().putString(Prefs.THEME, theme).putString(Prefs.LANG, lang).putString(Prefs.SOUND, "off")
            .putString(Prefs.DIGITS, if (lang == "ar") "ar" else "en").putBoolean(Prefs.REAL_BLUR, false).putString(Prefs.KEY_FONT, font).putInt(Prefs.KEY_WEIGHT, weight).commit()
        val ime = Robolectric.buildService(GlassIME::class.java).create().get()
        val root = ime.onCreateInputView()
        val field = EditText(ctx0).apply { inputType = InputType.TYPE_CLASS_TEXT }
        val info = EditorInfo(); val ic = field.onCreateInputConnection(info); info.inputType = InputType.TYPE_CLASS_TEXT
        for ((f, v) in listOf("mStartedInputConnection" to ic, "mInputEditorInfo" to info, "mInputStarted" to true)) {
            android.inputmethodservice.InputMethodService::class.java.getDeclaredField(f).apply { isAccessible = true }.set(ime, v)
        }
        ime.onStartInputView(info, false)
        shadowOf(Looper.getMainLooper()).idle()
        if (page != 0) { ime.page = page; ime.rebuildLayout(); shadowOf(Looper.getMainLooper()).idle() }
        ime.bar.suggestions = if (lang == "ar") listOf("😂", "أنا", "يا") else listOf("you", "I", "😂")
        val w = 1080
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        root.layout(0, 0, w, root.measuredHeight)
        shadowOf(Looper.getMainLooper()).idle()
        pose(ime)
        val bmp = Bitmap.createBitmap(w, root.measuredHeight, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(if (night) 0xFF0B0D12.toInt() else 0xFFE9ECF2.toInt())
        root.draw(c)
        File(reviewOut ?: out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun reviewAll() {
        val dir = System.getProperty("review") ?: return
        val keep = out
        try {
            reviewOut = dir; File(dir).mkdirs()
            for (l in listOf("ar", "en", "fr", "es", "de")) for ((f, w) in listOf("system" to 2, "heavy" to 2, "heavy" to 3, "system" to 3))
                shot("$l-$f$w", "dark", l, true, f, w)
            // the space bar being swiped (half way, to the right, to the left, brought back), and the undo of a deleted text
            fun swipe(vararg dx: Float) = { ime: GlassIME ->
                val y = ime.kv.height - 60f
                fun ev(a: Int, x: Float) = ime.kv.dispatchTouchEvent(android.view.MotionEvent.obtain(0, 0, a, x, y, 0))
                ev(android.view.MotionEvent.ACTION_DOWN, 540f); for (d in dx) ev(android.view.MotionEvent.ACTION_MOVE, 540f + d)
                android.os.SystemClock.setCurrentTimeMillis(android.os.SystemClock.uptimeMillis() + 600); Unit
            }
            for (l in listOf("ar", "en")) {
                shot("swipe-right-$l", "dark", l, true, pose = swipe(180f)); shot("swipe-left-$l", "light", l, false, pose = swipe(-300f))
                shot("swipe-back-$l", "glass", l, true, pose = swipe(200f, 30f))
                shot("undo-$l", "dark", l, true) { ime ->
                    ime.bar.undoWord = ime.getString(R.string.undo); ime.bar.undoRight = true
                    ime.bar.undoAlts = if (l == "ar") listOf("أنا", "يا") else listOf("I", "the")
                    shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(600))
                }
            }
            for (pg in 1..3) { shot("ar-page$pg", "dark", "ar", true, page = pg); shot("en-page$pg", "dark", "en", true, page = pg) }
        } finally { reviewOut = null }
    }
    private var reviewOut: String? = null

    @Test fun pictures() {
        assumeTrue(out != null)
        File(out!!).mkdirs()
        shot("kb-light-ar", "light", "ar", false)
        shot("kb-dark-ar", "dark", "ar", true)
        shot("kb-light-en", "light", "en", false)
        shot("kb-liquid-dark-ar", "liquid", "ar", true)
        shot("kb-glass-dark-en", "glass", "en", true)
    }
}
