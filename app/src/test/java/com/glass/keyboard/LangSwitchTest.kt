package com.glass.keyboard

import android.content.Context
import android.os.Looper
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
/** Switching language right away, before the next language's word list has loaded, must not crash the keyboard. */
class LangSwitchTest {
    @Test fun switchingLanguageBeforeItsWordsLoadDoesNotCrash() {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        Prefs.of(ctx).edit().clear().putString(Prefs.LANG, "ar").putString(Prefs.LANGS, "ar,en,es").putString(Prefs.SOUND, "off").commit()
        val ime = Robolectric.buildService(GlassIME::class.java).create().get()
        ime.onCreateInputView()
        val field = EditText(ctx).apply { inputType = InputType.TYPE_CLASS_TEXT }
        val info = EditorInfo(); val ic = field.onCreateInputConnection(info); info.inputType = InputType.TYPE_CLASS_TEXT
        fun set(n: String, v: Any) { android.inputmethodservice.InputMethodService::class.java.getDeclaredField(n).apply { isAccessible = true }.set(ime, v) }
        set("mStartedInputConnection", ic); set("mInputEditorInfo", info); set("mInputStarted", true)
        ime.onStartInputView(info, false)
        fun idle() { repeat(40) { Thread.sleep(100); shadowOf(Looper.getMainLooper()).idle() } }
        idle()
        for (i in 0 until 4) {
            ime.switchLang(1); idle()
            ime.onKey(Key(KT.CHAR, "a")); idle()
        }
        assertEquals("en", ime.lang)   // ar → en → es → ar → en
        // every public question on a list that has not loaded yet answers "nothing", without throwing
        val d = Dictionary("de", java.nio.file.Files.createTempDirectory("kb").toFile(), source = { error("not yet") })
        d.topWords(3); d.predictions(null); d.predictions("hallo"); d.candidates("ha", null); d.correction("hallp", null)
        d.spaceSplit("hallowelt"); d.knows("hallo"); d.looksRight("hallo"); d.extend("hallo"); d.spellSuggestions("hallp", 3)
    }
}
