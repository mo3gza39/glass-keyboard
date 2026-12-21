package com.glass.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the word lists must hold, and what they must not (tools/lexicon). */
class WordListTest {
    private fun fixes(lang: String, vararg p: Pair<String, String>) {
        val d = TestDicts.dict(lang)
        for ((typed, want) in p) assertEquals("$lang: $typed", want, d.correction(typed, null))
    }
    private fun kept(lang: String, vararg words: String) {
        val d = TestDicts.dict(lang)
        for (w in words) { assertTrue("$lang: $w is not known", d.knows(w)); assertNull("$lang: $w was changed", d.correction(w, null)) }
    }

    @Test fun egyptianWordsPeopleType() = kept("ar", "ضايع", "ساكتة", "ساكته", "كبدة", "عباية", "شرايح", "رايق", "نايمين", "دايخ", "مصايب", "اسيب", "أسيب",
        "اوردر", "أوردر", "ابعتلي", "سايق", "تيتة", "دافية", "اللي", "اللى", "احنا", "بيقولى", "برومبت", "انستاباي")

    @Test fun arabicSlipsAreFixed() {
        fixes("ar", "شكرل" to "شكرا")
        val d = TestDicts.dict("ar")
        // a rare word inside an affixed one doesn't make a slip look right any more
        for (w in listOf("مغلش", "بشرعة")) assertFalse(w, d.looksRight(w))
        assertFalse(d.candidates("عبائ", null, 5).contains("عبائة"))
    }

    @Test fun adultWordsAreNeverOffered() {
        val d = TestDicts.dict("ar")
        for (p in listOf("سكس", "صورس", "شرم", "شرام", "قحب", "متنا", "طيز"))
            for (w in d.candidates(p, null, 8)) assertFalse("$p offers $w", listOf("سكس", "شرموط", "شراميط", "قحب", "متناك", "طيز").any { it in d.norm(w) } && w != p)
        assertNull(d.correction("متناك", null))      // typed by hand, one is left alone
    }

    @Test fun englishContractions() {
        fixes("en", "youve" to "you've", "weve" to "we've", "hasnt" to "hasn't", "werent" to "weren't", "wheres" to "where's", "hadnt" to "hadn't", "theyve" to "they've", "couldve" to "could've")
        kept("en", "you've", "we've", "he'll", "where's", "weren't", "ill", "wed", "shell", "well", "were", "its", "lets", "onion")
    }

    @Test fun commonMisspellingsAreNotWords() = fixes("en", "recieve" to "receive", "definately" to "definitely", "wierd" to "weird", "freind" to "friend", "couid" to "could")

    @Test fun modernWords() {
        kept("en", "ChatGPT", "TikTok", "COVID", "screenshot", "livestream", "unfollow", "tbh", "smh", "logout")
        for (l in listOf("fr", "es", "de")) kept(l, "WhatsApp", "TikTok", "Covid", "podcast".let { if (l == "de") "Podcast" else it })
    }

    @Test fun capitalsArePutIn() {
        fixes("en", "cairo" to "Cairo", "egypt" to "Egypt", "monday" to "Monday", "iphone" to "iPhone", "Iphone" to "iPhone", "cairo's" to "Cairo's")
        fixes("de", "haus" to "Haus", "montag" to "Montag", "zeit" to "Zeit")
        // both forms are words: left as typed
        kept("de", "essen", "Essen", "morgen", "schon", "sie", "Sie")
        kept("en", "may", "Cairo", "apple", "us", "it")
        assertEquals("iPhone", TestDicts.dict("en").candidates("Iphon", null).first())
    }

    @Test fun frenchElisions() {
        fixes("fr", "cetait" to "c'était", "jai" to "j'ai", "quil" to "qu'il", "daccord" to "d'accord", "lhomme" to "l'homme", "etait" to "était")
        kept("fr", "l'homme", "qu'il", "aujourd'hui", "l'orthopédiste", "L'homme")
        assertTrue(TestDicts.dict("fr").candidates("l'hom", null, 5).contains("l'homme"))
    }

    @Test fun missingAccents() {
        fixes("es", "tambien" to "también", "manana" to "mañana", "adios" to "adiós")
        fixes("de", "konnen" to "können", "madchen" to "Mädchen")
        kept("es", "practico", "publico", "seria", "solo")
    }

    @Test fun nextWordsInEveryLanguage() {
        assertTrue(TestDicts.dict("fr").predictions("il", 5).isNotEmpty())
        assertTrue(TestDicts.dict("es").predictions("buenos", 5).contains("días"))
        assertTrue(TestDicts.dict("de").predictions("vielen", 5).contains("Dank"))
    }

    @Test fun aNameInTheMiddleOfASentenceStays() = assertNull(TestDicts.dict("en").correction("Kamadra", "mister"))
}
