package com.glass.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DictionaryTest {
    private fun dict(lang: String): Dictionary {
        return TestDicts.dict(lang)
    }

    @Test fun english() {
        val d = dict("en")
        assertEquals("the", d.candidates("th", null).first())
        // "helo" is in the list (subtitles): a listed word is never changed now; a typo that is not a word still is
        assertEquals("help", d.correction("hepl", null))
        assertEquals("I'm", d.correction("im", null))
        assertEquals("I", d.correction("i", null))
        assertEquals("the", d.correction("teh", null))
        assertEquals("don't", d.correction("dont", null))
        assertNull(d.correction("hello", null))
        assertTrue(d.candidates("tom", null).isNotEmpty())
    }

    @Test fun arabic() {
        val d = dict("ar")
        // completions: the hamza forms of "ان" come first, and the word itself
        val an = d.candidates("ان", null)
        assertTrue("ان -> $an", an.containsAll(listOf("أن", "ان", "إن")))
        assertEquals("عام", d.candidates("عام", null).first())
        // Egyptian words and words with attached pronouns are left as typed, not "corrected"
        for (w in listOf("انا", "ازيك", "كيفك", "عاوزه", "هقولك", "بيكتبوا", "الكتب", "الحمدلله", "الى", "مستشفي"))
            assertNull("$w was corrected", d.correction(w, null))
        // a real typo is fixed
        assertEquals("شكرا", d.correction("شكرل", null))
    }

    @Test fun learning() {
        val d = dict("en")
        d.learn("glassy", null, 2)
        assertNull(d.correction("glassy", null))
        d.learn("morning", "good"); d.learn("morning", "good")
        assertEquals("morning", d.predictions("good").first())
        assertTrue(dict("fr").candidates("ca", null).contains("ça"))
        assertTrue(dict("es").candidates("man", null).contains("mañana"))
        assertNull(dict("de").correction("schon", null))
    }
}

class SpatialTest {
    private fun dict(lang: String) = TestDicts.dict(lang)

    private fun certain(c: String) = listOf(c to -0.05f)

    @Test fun arabicNeighbourKeys() {
        val d = dict("ar")
        // شطرا is a word, but a rare one: a tap on the edge between ط and ك is شكرا, one in the middle of ط stays
        // (أفطر/أفكر was the example before the Egyptian web counts made أفطر common too)
        val centred = listOf(certain("ش"), listOf("ط" to -0.13f, "ك" to -2.1f), certain("ر"), certain("ا"))
        val edge = listOf(certain("ش"), listOf("ط" to -0.62f, "ك" to -0.78f), certain("ر"), certain("ا"))
        assertEquals("شكرا", d.spatialCorrection("شطرا", edge, null))
        assertNull(d.spatialCorrection("شطرا", centred, null))
    }

    @Test fun englishNeighbourKeys() {
        val d = dict("en")
        // "thw" with the w tap close to e
        val taps = listOf(certain("t"), certain("h"), listOf("w" to -0.6f, "e" to -0.8f, "q" to -3f))
        println("thw -> " + d.spatialCorrection("thw", taps, null))
        assertEquals("the", d.spatialCorrection("thw", taps, null))
        // a real word typed cleanly stays
        val cat = listOf(certain("c"), certain("a"), listOf("t" to -0.1f, "r" to -2.5f, "y" to -2.5f))
        assertNull(d.spatialCorrection("cat", cat, null))
    }
}
