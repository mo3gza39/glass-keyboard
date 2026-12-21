package com.glass.keyboard

import android.content.Context
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.EditText
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import android.os.Looper

/**
 * The real keyboard service typing into a real text field: keys go in, and what the field holds afterwards is checked.
 * (Robolectric runs Android's own code on the computer, so no phone is needed.)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KeyboardRobolectricTest {
    private lateinit var ctx: Context
    private lateinit var ime: GlassIME
    private lateinit var field: EditText

    @Before fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        Prefs.of(ctx).edit().clear().putString(Prefs.LANG, "en").putString(Prefs.SOUND, "off").commit()
        ime = Robolectric.buildService(GlassIME::class.java).create().get()
        ime.onCreateInputView()
    }

    /** Points the keyboard at a new field of [inputType], the way Android does when a field gets the focus. */
    private fun focus(inputType: Int = InputType.TYPE_CLASS_TEXT) {
        field = EditText(ctx).apply { this.inputType = inputType }
        val info = EditorInfo()
        val ic: InputConnection = field.onCreateInputConnection(info)
        info.inputType = inputType
        // the service keeps the started connection and field info in these fields (what bindInput/startInput fill in)
        setField("mStartedInputConnection", ic)
        setField("mInputEditorInfo", info)
        setField("mInputStarted", true)
        ime.onStartInputView(info, false)
        idle()
    }

    private fun setField(name: String, value: Any) {
        val f = android.inputmethodservice.InputMethodService::class.java.getDeclaredField(name)
        f.isAccessible = true; f.set(ime, value)
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** Waits until the dictionary for [lang] has loaded (it loads in the background). */
    private fun dictReady(lang: String) {
        val d = Lexicon.get(ctx, lang)
        val t0 = System.currentTimeMillis()
        while (!d.ready && System.currentTimeMillis() - t0 < 20_000) { Thread.sleep(50); idle() }
        Thread.sleep(200); idle()
        assertTrue("dictionary $lang did not load", d.ready)
    }

    private fun type(s: String) {
        for (c in s) {
            val k = if (c == ' ') Key(KT.SPACE, " ", out = " ") else Key(KT.CHAR, c.toString())
            ime.onKey(k); idle()
        }
    }

    private fun text() = field.text.toString()

    private fun learnedTokens(): Set<String> {
        val f = GlassIME::class.java.getDeclaredField("tokens").apply { isAccessible = true }
        val t = f.get(ime) as TokenStore
        return listOf("41", "12", "99", "+2", "01", "al").flatMap { t.matches(it, 10) }.toSet()
    }

    @Test fun aTypoIsCorrectedWhenSpaceIsPressed() {
        dictReady("en")
        focus()
        type("teh ")
        assertEquals("the ", text())
    }

    @Test fun aWordTypedRightStaysAsTyped() {
        dictReady("en")
        focus()
        type("hello ")
        assertEquals("hello ", text())
    }

    private fun enter() { ime.onKey(Key(KT.ENTER)); idle() }
    private fun action(a: Int) { ime.currentInputEditorInfo.imeOptions = a }

    @Test fun enterCorrectsAndLearnsTheLastWord() {
        dictReady("en")
        focus(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
        type("teh"); enter()
        assertTrue(text(), text().startsWith("the"))
        assertFalse(text(), text().contains("teh"))
        focus(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
        val d = Lexicon.get(ctx, "en")
        type("zorblax"); enter()
        assertTrue(d.learnedWords().any { it.first.equals("zorblax", true) })
    }

    @Test fun backspaceAfterEnterBringsTheTypedWordBack() {
        dictReady("en")
        focus(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
        type("hepl"); enter()
        // (its own word: putting it back teaches it, and the other tests share the dictionary)
        // Enter is sent as a key event, which this field (not in a window) doesn't get: its line break is put in by hand
        if (!text().endsWith("\n")) ime.currentInputConnection.commitText("\n", 1)
        assertEquals("help\n", text())
        ime.onKey(Key(KT.BACK)); idle()
        assertEquals("hepl", text())
    }

    @Test fun undoOfADeletedTextLeavesRoomForSuggestions() {
        dictReady("en"); focus()
        type("hello there ")
        val info = ime.currentInputEditorInfo
        ime.onBackSelect(2); idle(); ime.onBackSelectDone(false); idle()
        assertEquals("", text())
        fun check() {
            assertEquals(ctx.getString(R.string.undo), ime.bar.undoWord)
            assertTrue(ime.bar.undoRight)
            assertEquals(2, ime.bar.undoAlts.size)
        }
        check()
        // hidden and shown again in the same field: the same
        ime.onFinishInputView(false); ime.onStartInputView(info, false); idle(); check()
        // one of the two suggestions is written like any other, and the undo is over
        val pick = ime.bar.undoAlts[0]
        ime.onSuggestion(1, pick); idle()
        assertTrue(text(), text().startsWith(pick, ignoreCase = true)); assertEquals(null, ime.bar.undoWord)
    }

    @Test fun undoPutsTheDeletedTextBackButNotInAnotherField() {
        dictReady("en"); focus()
        type("hello there ")
        ime.onBackSelect(2); idle(); ime.onBackSelectDone(false); idle()
        ime.onUndoCorrection(); idle()
        assertEquals("hello there ", text())
        ime.onBackSelect(2); idle(); ime.onBackSelectDone(false); idle()
        focus()
        type("x"); ime.onKey(Key(KT.BACK)); idle()
        assertEquals(null, ime.bar.undoWord)
    }

    @Test fun swipingSpaceShowsTheLanguageAndCanBeCalledOff() {
        dictReady("en"); focus()
        val kv = ime.kv
        kv.measure(android.view.View.MeasureSpec.makeMeasureSpec(1080, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED))
        kv.layout(0, 0, 1080, kv.measuredHeight)
        fun ev(a: Int, x: Float) = kv.dispatchTouchEvent(android.view.MotionEvent.obtain(0, 0, a, x, kv.height - 40f, 0))
        val down = android.view.MotionEvent.ACTION_DOWN; val move = android.view.MotionEvent.ACTION_MOVE; val up = android.view.MotionEvent.ACTION_UP
        val next = ime.swipeLabel(1)
        // out and back: nothing is typed and the language stays
        ev(down, 540f); ev(move, 760f); ev(move, 550f); ev(up, 550f); idle()
        assertEquals("en", ime.lang); assertEquals("", text())
        // a tap that slides a little is still a space
        ev(down, 540f); ev(move, 600f); ev(up, 600f); idle()
        assertEquals(" ", text()); assertEquals("en", ime.lang)
        ev(down, 540f); ev(move, 760f); ev(up, 760f); idle()
        assertTrue(ime.lang != "en"); assertEquals(next, Prefs.LANG_NAMES[ime.lang])
    }

    @Test fun searchKeepsTheLastWordAsTyped() {
        dictReady("en")
        focus(); action(EditorInfo.IME_ACTION_SEARCH)
        type("teh"); enter()
        assertEquals("teh", text())
    }

    @Test fun spokenWordsAreCountedOneByOne() {
        dictReady("en"); focus()
        Stats.enabled = true
        val before = Stats.snapshot().words
        ime.commitSpoken("see you, tomorrow at 5 !")
        assertEquals(before + 5, Stats.snapshot().words)
    }

    @Test fun numberFieldsTeachTheKeyboardNothing() {
        focus(InputType.TYPE_CLASS_NUMBER)
        type("12345678 ")
        ime.onFinishInputView(true); idle()
        assertFalse(learnedTokens().any { it.startsWith("12345678") })
    }

    /** In Customize, a long press on a tool inside More and a drag onto its neighbour swaps them, and the order is saved. */
    @Test fun customizeLetsTheToolsInsideMoreBeDragged() {
        var saved: List<String>? = null
        val act = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val p = MorePanel(act, KbTheme.DARK, Tools.DEFAULT, {}, {}, moreIds = emptyList(), onMoreChange = { saved = it })
        act.setContentView(p)   // attached to a window, so the long-press timer runs
        fun layout() { idle(); p.measure(android.view.View.MeasureSpec.makeMeasureSpec(1080, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(1400, android.view.View.MeasureSpec.EXACTLY)); p.layout(0, 0, 1080, 1400) }
        layout()
        val head = p.getChildAt(0) as android.view.ViewGroup
        head.getChildAt(1).performClick(); idle(); layout()      // ✎ Customize
        val grid = ((p.getChildAt(1) as android.view.ViewGroup).getChildAt(0)) as android.view.ViewGroup
        val inner = (0 until grid.childCount).map { grid.getChildAt(it) }.last { it.javaClass.simpleName == "TileGrid" } as android.view.ViewGroup
        val a = inner.getChildAt(0); val b = inner.getChildAt(1)
        val before = Tools.ALL.filter { it.id !in Tools.DEFAULT && Tools.usable(act, it.id) }.map { it.id }
        fun ev(v: android.view.View, act: Int, x: Float, y: Float) = v.dispatchTouchEvent(android.view.MotionEvent.obtain(0, 0, act, x, y, 0))
        ev(a, android.view.MotionEvent.ACTION_DOWN, 10f, 10f)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(500))
        val dx = (b.left - a.left).toFloat()
        ev(a, android.view.MotionEvent.ACTION_MOVE, 10f + dx / 2, 10f)
        ev(a, android.view.MotionEvent.ACTION_MOVE, 10f + dx, 10f)
        ev(a, android.view.MotionEvent.ACTION_UP, 10f + dx, 10f); idle()
        assertEquals(listOf(before[1], before[0]) + before.drop(2), saved)
    }

    @Test fun moreOrderIsKeptAndUnknownToolsDropped() {
        val p = Prefs.of(ctx)
        assertTrue(Tools.more(p).isEmpty())
        Tools.setMore(p, listOf("calc", "nope", "undo"))
        assertEquals(listOf("calc", "undo"), Tools.more(p))
    }

    @Test fun cardNumbersAreNotLearnedInAChatEither() {
        focus()
        type("4111111111111111 ")
        ime.onFinishInputView(true); idle()
        assertFalse(learnedTokens().contains("4111111111111111"))
    }

    @Test fun internationalNumbersAndEmailsInAChatAreLearned() {
        focus()
        type("+201001234567 01001234567 99887766 ali@example.com ")
        ime.onFinishInputView(true); idle()
        val t = learnedTokens()
        assertTrue(t.toString(), t.contains("+201001234567") && t.contains("ali@example.com"))
        assertFalse(t.toString(), t.contains("01001234567") || t.contains("99887766"))
    }

    @Test fun withTheTranslationBoxOpenTheKeysDoNotReachTheField() {
        focus()
        ime.runTool("translate", fromPanel = false); idle()
        type("hi")
        assertEquals("", text())
        assertEquals("hi", ime.tr.ed.toString())
        ime.runTool("translate", fromPanel = false); idle()   // closed again: typing goes to the field
        type("ok")
        assertEquals("ok", text())
    }

    @Test fun numberFieldsGetWesternDigits() {
        Prefs.of(ctx).edit().putString(Prefs.DIGITS, "ar").commit()
        focus(InputType.TYPE_CLASS_PHONE)
        val kv = GlassIME::class.java.getDeclaredField("kv").apply { isAccessible = true }.get(ime) as KeyboardView
        val digits = kv.rows.flatMap { it.keys }.filter { it.type == KT.CHAR && it.label.length == 1 && it.label[0].isDigit() }.map { it.label[0] }
        assertTrue(digits.isNotEmpty())
        assertTrue("digits: $digits", digits.all { it in '0'..'9' })
    }

    @Test fun clipboardSearchFindsAndPastesAClip() {
        focus()
        ime.clips.clearAll()
        ime.clips.add("my address is 12 Nile St")
        ime.clips.add("see you tomorrow")
        ime.showMode(Mode.KEYS); ime.cs.open(); idle()
        type("nile")
        assertEquals("", text())   // the search is typed in its own box, not in the field
        assertEquals(listOf("my address is 12 Nile St"), ime.cs.results(ime.cs.ed.toString()).map { it.text })
        ime.onEnter(); idle()       // enter pastes the first clip found and closes the search
        assertEquals("my address is 12 Nile St", text())
        assertFalse(ime.cs.on)
    }

    @Test fun theCalculatorWritesTheSumAndItsResult() {
        focus()
        ime.runTool("calc", fromPanel = false); idle()
        assertEquals(Mode.CALC, ime.mode)
        ime.calcExpr = "12×3+4"
        ime.commit(Calc.line(ime.calcExpr)); idle()
        assertEquals("12×3+4 = 40", text())
    }

    @Test fun holdingASuggestionRemovesItForGood() {
        dictReady("en")
        focus()
        ime.askRemoveSuggestion("though")
        assertEquals("though", ime.bar.removeAsk)
        ime.answerRemoveSuggestion(true); idle()
        assertEquals(null, ime.bar.removeAsk)
        assertTrue("though" in ime.dict("en").hiddenWords())
        assertFalse(ime.dict("en").candidates("thou", null, 10).contains("though"))
        ime.dict("en").unhide("though")
    }

    @Test fun theSpaceAfterAPickedSuggestionCanBeTurnedOff() {
        dictReady("en")
        Prefs.of(ctx).edit().putBoolean(Prefs.SPACE_AFTER_PICK, false).commit()
        focus()
        type("hel")
        ime.handleSuggestion(1, "hello"); idle()
        assertEquals("hello", text())
    }

    @Test fun afterACorrectionTheStripOffersWhatYouTypedAndTheClosestWords() {
        dictReady("en")
        focus()
        type("teh ")
        assertEquals("the ", text())
        assertEquals("teh", ime.bar.undoWord)
        assertTrue(ime.bar.undoAlts.size <= 2)
        assertFalse(ime.bar.undoAlts.any { it.equals("the", true) || it.equals("teh", true) })
        // one of the words beside it takes the corrected word's place
        val alt = ime.bar.undoAlts.firstOrNull() ?: return
        ime.handleSuggestion(0, alt); idle()
        assertEquals("$alt ", text())
    }

    @Test fun theFirstCorrectionExplainsOneLetterBackOnce() {
        dictReady("en")
        focus()
        assertTrue(ime.bar.tools.any { it.id == "left" })   // a new install has it on the bar
        type("teh ")
        assertEquals(ctx.getString(R.string.tip_left_bar), ime.bar.tip)
        assertEquals("left", ime.bar.ringTool)
        ime.endTip()
        type("teh ")
        assertEquals(null, ime.bar.tip)
    }

    @Test fun aSuggestionPickedInTheMiddleOfTheTextKeepsTheCursorThere() {
        dictReady("en")
        focus()
        field.setText("hel world"); field.setSelection(3); idle()
        ime.updateSuggestions(); idle()
        ime.handleSuggestion(1, "hello"); idle()
        assertEquals("hello world", text())
        assertEquals(6, field.selectionStart)
    }

    @Test fun theHideButtonComesAfterAPauseAndGlowsOnlyTheFirstTimes() {
        focus()
        ime.showHideButton()
        assertFalse(ime.bar.hideShown)   // never while the keyboard is not on screen
        repeat(4) { n ->
            ime.slideHideIn()
            assertTrue(ime.bar.hideShown)
            assertEquals(n < 3, ime.bar.hideGlow)
            ime.stopIdleHide()
            assertFalse(ime.bar.hideShown)
        }
        // switched off in the settings: it never comes
        Prefs.of(ctx).edit().putBoolean(Prefs.HIDE_BUTTON, false).commit()
        ime.armIdleHide()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(20))
        assertFalse(ime.bar.hideShown)
    }

    @Test fun recentClipsAreInTimeOrderWithPinnedOnesInTheirPlace() {
        val store = ClipStore.shared(ctx)
        store.clearAll()
        val now = System.currentTimeMillis()
        store.add("old", now - 3000); store.add("pinned", now - 2000); store.add("new", now - 1000)
        store.togglePin(store.items.first { it.text == "pinned" })
        assertEquals(listOf("new", "pinned", "old"), store.filtered("all").map { it.text })
        assertEquals(listOf("pinned"), store.filtered("pinned").map { it.text })
    }
}
