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

/** The ⋯ panel: its tools keep the order the user dragged them into, and it covers the suggestion strip too. */
class MorePanelOrderTest {
    @Test fun rearrangedToolsKeepTheirPlacesAmongTheOthers() {
        // "clip" and "emoji" are on the bar (not shown in the panel); the shown ones are rearranged around them
        val order = listOf("settings", "clip", "translate", "emoji", "copy", "paste")
        val shown = listOf("paste", "settings", "copy", "translate")
        assertEquals(listOf("paste", "clip", "settings", "emoji", "copy", "translate"), Tools.merge(order, shown))
    }

    @Test fun everyToolHasAPlaceInTheOrder() {
        val all = Tools.ALL.map { it.id }
        assertEquals(all.toSet(), Tools.merge(all, all.reversed()).toSet())
    }

    @Test fun morePanelTakesTheSuggestionStripsPlace() {
        val ime = File("src/main/java/com/glass/keyboard/GlassIME.kt").readText()
        assertTrue(ime.contains("val hideStrip = m == Mode.EMOJI || m == Mode.CLIP || m == Mode.MORE"))
    }
}

/** Voice typing: spoken marks become marks, and a delete command is only a command when it is all that was said. */
class VoiceCommandsTest {
    private fun ar(s: String) = VoiceCommands.apply(s, "ar")
    private fun en(s: String) = VoiceCommands.apply(s, "en")

    @Test fun arabicMarks() {
        assertEquals("إزيك، عامل إيه؟", ar("إزيك فاصلة عامل إيه علامة استفهام"))
        assertEquals("تمام.", ar("تمام نقطة"))
        assertEquals("أول سطر\nتاني سطر", ar("أول سطر سطر جديد تاني سطر"))
    }

    @Test fun aWordThatIsAlsoAMarkStaysInsideASentence() {
        assertEquals("دي نقطة مهمة", ar("دي نقطة مهمة"))
        assertEquals("the period of time", en("the period of time"))
        assertEquals("It was a long period.", en("It was a long period period"))
    }

    @Test fun englishMarksAndCapitals() {
        assertEquals("hello, how are you? Fine.", en("hello comma how are you question mark fine period"))
        assertEquals("Wow! Great", en("Wow exclamation mark great"))
    }

    @Test fun nothingSaidAsAMarkLeavesTheTextAlone() {
        assertEquals("just words here", en("just words here"))
        assertEquals("كلام عادي", ar("كلام عادي"))
    }

    @Test fun deleteOnlyWhenItIsAllThatWasSaid() {
        assertTrue(VoiceCommands.isDelete("امسح", "ar"))
        assertTrue(VoiceCommands.isDelete("Delete that", "en"))
        assertFalse(VoiceCommands.isDelete("امسح الصحون بعد الأكل", "ar"))
        assertFalse(VoiceCommands.isDelete("delete", "ar"))
    }

    @Test fun aMarkSaidFirstSticksToTheTextBefore() {
        assertEquals("، وبعدين", VoiceInput.spaced(ar("فاصلة وبعدين"), "كلام", false).let { it })
        assertEquals(" وبعدين", VoiceInput.spaced("وبعدين", "كلام", false))
    }
}
