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

    @Test fun theFirstSuggestionsFollowWhatYouStartWith() {
        for ((lang, old, now) in listOf(Triple("en", listOf("the", "he", "she"), "tomorrow"), Triple("ar", listOf("انا", "في", "بس"), "صباح"))) {
            val d = dict(lang)
            for (w in old) repeat(40) { d.learn(w, null) }
            assertTrue(d.predictions(null).toString(), d.predictions(null).containsAll(old))
            // a new habit gets in without having to pass the old counts, and one stray start doesn't
            d.learn("ثلاجة".takeIf { lang == "ar" } ?: "fridge", null)
            repeat(5) { d.learn(now, null) }
            val p = d.predictions(null)
            assertTrue("$lang $p", now in p)
            assertTrue("$lang $p", p.none { it == "ثلاجة" || it == "fridge" })
            assertTrue("$lang $p", p.count { it in old } == 2)
        }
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

    @Test fun userHabitsBeatShippedSeedsAndRecentWordsRankFirst() {
        val d = dict("en")
        // even against massive English seed counts, a habit typed a few times takes the lead
        repeat(3) { d.learn("ship", "i") }
        assertEquals("ship", d.predictions("i").first())
        // recently used learned word surfaces on prefix completion and typo recovery
        repeat(3) { d.learn("glassy", null) }
        assertEquals("glassy", d.candidates("glas", null).first())
        assertEquals("glassy", d.correction("glasy", null))
    }

    @Test fun arabicNeighborRepeatedAndInternalTyposAreFixed() {
        val d = dict("ar")
        assertEquals("الكروت", d.correction("ابكروت", null))
        assertEquals("البرنامج", d.correction("البرنامح", null))
        assertEquals("عايز", d.correction("عاييز", null))
        assertEquals("مظبوط", d.correction("مظبوووط", null))
        assertEquals("شغال", d.correction("شغاال", null))
        assertEquals("التعديلات", d.correction("التعديلا", null))
        assertEquals("بالتفصيل", d.correction("بالتفصبيل", null))
        // valid Egyptian affixed words and geminated roots stay protected
        for (w in listOf("هراجع", "هبارك", "اجدده")) assertNull("$w was wrongly changed", d.correction(w, null))
        // learned Egyptian/tech words are also recovered from 1-letter typos
        repeat(3) { d.learn("كومبايل", null) }
        assertEquals("كومبايل", d.correction("كومنايل", null))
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

    @Test fun shortRealWordsAreNeverChangedByTouch() {
        val d = dict("ar")
        // ى sits beside ة, and ة counts as ه in the list: دى must not become ده, however the taps landed
        val di = listOf(certain("د"), listOf("ى" to -0.6f, "ة" to -0.8f))
        assertNull(d.spatialCorrection("دى", di, null))
        for ((w, t) in listOf("دي" to listOf(certain("د"), listOf("ي" to -0.7f, "س" to -0.72f)), "من" to listOf(listOf("م" to -0.7f, "ن" to -0.7f), certain("ن"))))
            assertNull("$w was changed", d.spatialCorrection(w, t, null))
        assertNull("one letter is left alone", d.spatialCorrection("ت", listOf(listOf("ت" to -0.7f, "و" to -0.75f)), null))
    }

    @Test fun hamzaIsOfferedButNeverPutIn() {
        val d = dict("ar")
        for (w in listOf("اسلام", "احمد", "اخبار", "الاسكندريه", "امبارح"))
            assertNull("$w was changed", d.correction(w, null))
        assertTrue(d.candidates("اخبار", null).toString(), d.candidates("اخبار", null).contains("أخبار"))
    }

    @Test fun aSlipTypedOnceIsNotOffered() {
        val d = dict("en")
        d.learn("morninqq", "good")
        assertTrue(d.candidates("morninq", null).none { it == "morninqq" })
        assertTrue(d.candidates("morninq", "good").none { it == "morninqq" })
        assertTrue(d.predictions("good", 10).none { it == "morninqq" })
        d.learn("morninqq", "good")
        assertTrue(d.candidates("morninq", null).contains("morninqq"))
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
