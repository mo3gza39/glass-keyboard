package com.glass.keyboard

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The letter font picked in Appearance: the bundled files load, and anything unknown falls back to the phone's font. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KeyFontTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private fun pick(v: String?) { Prefs.of(ctx).edit().putString(Prefs.KEY_FONT, v).commit(); Fonts.choose(ctx) }

    @Test fun thePhonesFontIsTheDefault() {
        Prefs.of(ctx).edit().clear().commit(); Fonts.choose(ctx)
        assertEquals("system", Fonts.keyFont)
        assertSame(Fonts.w(600), Fonts.key(ctx, 600))
    }

    @Test fun anUnknownChoiceFallsBackToThePhonesFont() {
        pick("comic")
        assertEquals("system", Fonts.keyFont)
    }

    @Test fun bundledFontsLoadFromTheAssets() {
        for (f in listOf("naskh", "heavy")) {
            pick(f)
            assertNotSame(f, Fonts.w(600), Fonts.key(ctx, 600))
            // the same file is loaded once and then reused
            assertSame(Fonts.key(ctx, 600), Fonts.key(ctx, 600))
        }
        pick("naskh")
        assertNotSame(Fonts.key(ctx, 400), Fonts.key(ctx, 800))
        for (f in listOf("naskh-roboto-regular", "naskh-roboto-bold", "naskh-roboto-extrabold", "heavy")) ctx.assets.open("fonts/$f.ttf").close()
        pick("system")
    }
}
