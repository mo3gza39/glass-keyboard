package com.glass.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The calculator's arithmetic and what its keys do to the sum being typed. */
class CalcTest {
    private fun r(e: String) = Calc.result(e)

    @Test fun timesAndDivideComeFirst() {
        assertEquals("40", r("12×3+4"))
        assertEquals("14", r("2+3×4"))
        assertEquals("20", r("(2+3)×4"))
        assertEquals("2.5", r("10÷4"))
        assertEquals("0.3333333333", r("1÷3"))
        assertEquals("-6", r("−2×3"))
        assertEquals("-1", r("2×−3+5"))
    }

    @Test fun percentLikeAPhoneCalculator() {
        assertEquals("220", r("200+10%"))
        assertEquals("180", r("200−10%"))
        assertEquals("20", r("80×25%"))
        assertEquals("0.5", r("50%"))
    }

    @Test fun bracketsNextToANumberMultiply() {
        assertEquals("8", r("2(3+1)"))
        assertEquals("12", r("(3+1)3"))
    }

    @Test fun anUnfinishedSumHasNoResultYet() {
        assertNull(r("12×"))
        assertNull(r("(3+4"))
        assertNull(r(""))
        assertNull(r("5÷0"))
    }

    @Test fun insertWritesTheSumAndItsResult() {
        assertEquals("12×3+4 = 40", Calc.line("12×3+4"))
        assertEquals("12×", Calc.line("12×"))   // not complete: only what was typed
        assertEquals("7", Calc.line("7"))
    }

    @Test fun keys() {
        var e = ""
        for (k in listOf("1", "2", "×", "3", "+", "4")) e = Calc.press(e, k)
        assertEquals("12×3+4", e)
        assertEquals("12×3−", Calc.press("12×3+", "−"))   // a second operator replaces the first
        assertEquals("1.5", listOf("1", ".", ".", "5").fold("") { a, k -> Calc.press(a, k) })   // one point per number
        assertEquals("2×(", Calc.press("2", "()"))
        assertEquals("2×(3)", Calc.press("2×(3", "()"))
        assertEquals("5×(−3", Calc.press("5×3", "±"))
        assertEquals("5×3", Calc.press("5×(−3", "±"))
        assertEquals("", Calc.press("12×3", "C"))
        assertEquals("12×", Calc.press("12×3", "⌫"))
        assertEquals("0.", Calc.press("", "."))
    }

    @Test fun arabicDigitsAndPlainSignsAreRead() {
        assertEquals("40", r("١٢×٣+٤"))
        assertEquals("1", r("3-2"))
        assertEquals("6", r("2*3"))
    }
}

/** What voice typing writes into the field. */
class VoiceTest {
    @Test fun aSpaceAfterAWordAndACapitalAtTheStart() {
        assertEquals(" how are you", VoiceInput.spaced("how are you", "Hi", capital = false))
        assertEquals("How are you", VoiceInput.spaced("how are you", "", capital = true))
        assertEquals("ازيك", VoiceInput.spaced("ازيك", "", capital = false))
        assertEquals(" ازيك", VoiceInput.spaced(" ازيك ", "يا", capital = false))
        assertEquals("ok", VoiceInput.spaced("ok", "(", capital = false))
        assertEquals("ok", VoiceInput.spaced("ok", "a ", capital = false))
    }

    @Test fun egyptianArabicIsAskedFor() {
        assertEquals("ar-EG", VoiceInput.locale("ar"))
        assertEquals("en-US", VoiceInput.locale("en"))
    }

    @Test fun theNewToolsAreThere() {
        val ids = Tools.ALL.map { it.id }
        assertTrue("calc" in ids && "voice" in ids)
        assertEquals(Mode.CALC, Mode.forTool("calc"))
        assertEquals(Mode.VOICE, Mode.forTool("voice"))
    }
}

/** Typing in English must not ask the other app or re-lay out the window on every key. */
class ResponsivenessTest {
    private val ime = File("src/main/java/com/glass/keyboard/GlassIME.kt").readText()
    private val kv = File("src/main/java/com/glass/keyboard/KeyboardView.kt").readText()

    @Test fun aNewLayoutDoesNotRelayoutTheWindow() {
        // the height never depends on the rows; requestLayout here re-measured the whole keyboard window twice per sentence (shift on, off)
        val setter = kv.substringAfter("var rows: List<Row>").substringBefore("\n")
        assertFalse(setter.contains("requestLayout"))
    }

    @Test fun lettersDoNotAskTheAppAboutCapitals() {
        val onKeyEnd = ime.substringAfter("override fun onKey(k: Key, text: String?)").substringBefore("override fun onBackRepeat")
        assertTrue(onKeyEnd.contains("isLetterOrDigit()"))
        assertTrue(onKeyEnd.contains("TYPE_TEXT_FLAG_CAP_CHARACTERS"))
    }
}

/** The three fixes from the keyboard-complaints report: right words stay, no offensive offers, removing a suggestion. */
class SuggestionsTrustTest {
    private fun dict(lang: String, dir: File = java.nio.file.Files.createTempDirectory("kb").toFile()) =
        Dictionary(lang, dir) { File("src/main/assets/dict_$lang.txt").inputStream() }.also { it.load() }

    @Test fun aWordInTheListIsNeverChangedByAutoCorrect() {
        // these used to become can't, more, help, house, out, over, doing, play
        val d = dict("en")
        for (w in listOf("rant", "lore", "yelp", "rouse", "pout", "mover", "doings", "flay")) assertNull("$w was changed", d.correction(w, null))
        // the most common 30,000 words, each typed as it is: none is changed (only case, like i → I)
        val changed = File("src/main/assets/dict_en.txt").readLines().take(30000).map { it.substringBefore('\t') }
            .filter { w -> w.all { it.isLetter() } }.filter { w -> d.correction(w, null)?.let { it.lowercase() != w.lowercase() } == true }
        assertTrue("changed: ${changed.take(20)}", changed.isEmpty())
        // real typos are still fixed
        assertEquals("the", d.correction("teh", null))
    }

    @Test fun offensiveWordsAreNotOfferedUnlessYouUseThem() {
        val d = dict("en"); d.blockOffensive = true
        assertFalse(d.candidates("fuc", null, 5).any { Offensive.has("en", it) })
        assertFalse(d.candidates("nig", null, 10).any { Offensive.has("en", it) })
        assertFalse(d.topWords(300).any { Offensive.has("en", it) })
        // used twice yourself: offered again
        d.learn("fucking", null); d.learn("fucking", null)
        assertTrue(d.shows("fucking"))
        // with blocking off (V's default) everything is offered as before
        val v = dict("en"); v.blockOffensive = false
        assertTrue(v.shows("shit"))
        assertTrue(Offensive.has("ar", "شرموطة") && Offensive.has("ar", "شَرموطه") && !Offensive.has("ar", "كلب"))
    }

    @Test fun aRemovedSuggestionNeverComesBackEvenAfterARestart() {
        val dir = java.nio.file.Files.createTempDirectory("kb").toFile()
        val d = dict("en", dir)
        assertTrue(d.candidates("thou", null, 5).contains("though"))
        d.hide("though")
        assertFalse(d.candidates("thou", null, 10).contains("though"))
        assertNull(d.correction("thoug", null)?.takeIf { it == "though" })
        assertEquals(listOf("though"), d.hiddenWords())
        Thread.sleep(400)   // written in the background
        val again = dict("en", dir)
        assertEquals(listOf("though"), again.hiddenWords())
        again.unhide("though")
        assertTrue(again.candidates("thou", null, 5).contains("though"))
    }
}

/** Scanning errors from the subtitles ("couid", "wouid") are not in the English list, so they are corrected like any typo. */
class EnglishListTest {
    @Test fun scanningErrorsAreCorrected() {
        val d = Dictionary("en", java.nio.file.Files.createTempDirectory("kb").toFile()) { File("src/main/assets/dict_en.txt").inputStream() }.also { it.load() }
        assertEquals("could", d.correction("couid", null))
        assertEquals("would", d.correction("wouid", null))
        assertEquals("please", d.correction("piease", null))
    }
}
