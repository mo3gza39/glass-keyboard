package com.glass.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spoken marks and commands in voice typing. */
class VoiceCommandsTest {
    private fun ar(s: String) = VoiceInput.applyCommands("ar", s)
    private fun en(s: String) = VoiceInput.applyCommands("en", s)

    @Test fun marksAreTypedAsMarks() {
        assertEquals("تمام؟", ar("تمام علامة استفهام"))
        assertEquals("اه، تمام", ar("اه فاصلة تمام"))
        assertEquals("ازيك\nعامل ايه", ar("ازيك سطر جديد عامل ايه"))
        assertEquals("see you? ok", en("see you question mark ok"))
        assertEquals("hi, there", en("Hi comma there").replaceFirst("Hi", "hi"))
    }

    @Test fun aFullStopOnlyAtTheEnd() {
        assertEquals("خلصت.", ar("خلصت نقطة"))
        assertEquals("في نقطة مهمة", ar("في نقطة مهمة"))
        assertEquals("done.", en("done period"))
        assertEquals("the period was long", en("the period was long"))
    }

    @Test fun ordinaryWordsAreLeftAlone() {
        assertEquals("الفاصل الإعلاني", ar("الفاصل الإعلاني"))
        assertEquals("أنا جاي", ar("أنا جاي"))
    }

    @Test fun deleteIsACommandOnlyOnItsOwn() {
        assertTrue(VoiceInput.isDeleteCommand("ar", "امسح"))
        assertTrue(VoiceInput.isDeleteCommand("en", "Delete that"))
        for (s in listOf("امسح دي", "امسح دى.", "امسح ده", "امسح آخر كلمة", "امسح اخر كلمه")) assertTrue(s, VoiceInput.isDeleteCommand("ar", s))
        assertFalse(VoiceInput.isDeleteCommand("ar", "امسح الترابيزة"))
    }

    @Test fun noSpaceBeforeASpokenMark() {
        assertEquals("؟", VoiceInput.spaced("؟", "تمام", false))
        assertEquals(" تمام", VoiceInput.spaced("تمام", "اه", false))
    }
}
