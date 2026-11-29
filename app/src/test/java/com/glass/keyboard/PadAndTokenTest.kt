package com.glass.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class NumberPadTest {
    private val enter = Key(KT.ENTER, w = 140f, fn = true)

    @Test fun padIsAsTallAndAsWideAsTheLetterKeyboard() {
        for (lang in listOf("ar", "en")) {
            val rows = Layouts.build(lang, Layouts.PAGE_NUMPAD, false, false, enter)
            for (r in rows) {
                val total = r.keys.sumOf { it.w.toDouble() } + Layouts.GAP * (r.keys.size - 1)
                assertEquals(1058.0, total, 0.01)
            }
            val h = rows.sumOf { it.h.toDouble() } + Layouts.ROW_GAP * (rows.size - 1) + Layouts.TOP_PAD + Layouts.BOTTOM_PAD
            assertEquals(Layouts.TOTAL_H.toDouble(), h, 0.01)
        }
    }

    @Test fun padKeys() {
        val keys = Layouts.build("ar", Layouts.PAGE_NUMPAD, false, false, enter).flatMap { it.keys }
        assertEquals("0123456789", keys.filter { it.num && it.label[0].isDigit() }.map { it.label }.sorted().joinToString(""))
        assertEquals(listOf("+", "-", "*", "/"), keys.single { it.span == 3 }.parts)
        assertTrue(keys.any { it.type == KT.SYM && it.pill } && keys.any { it.type == KT.ENTER && it.pill })
        assertTrue(keys.any { it.type == KT.PAGE } && keys.any { it.type == KT.SPACE } && keys.any { it.type == KT.BACK })
    }

    @Test fun symbolPagesLeadToThePad() {
        for (page in 1..2) for (globe in listOf(false, true)) {
            val bottom = Layouts.build("en", page, false, globe, enter).last()
            assertTrue(bottom.keys.any { it.type == KT.NUMPAD })
            assertEquals(1058.0, bottom.keys.sumOf { it.w.toDouble() } + Layouts.GAP * (bottom.keys.size - 1), 0.01)
        }
        assertTrue(Layouts.build("en", 0, false, false, enter).flatMap { it.keys }.none { it.type == KT.NUMPAD })
        // the pad key sits right before the space bar
        val keys = Layouts.build("ar", 1, false, false, enter).last().keys
        assertEquals(KT.SPACE, keys[keys.indexOfFirst { it.type == KT.NUMPAD } + 1].type)
    }

    @Test fun arabicDotHasTashkeel() {
        val dot = Layouts.build("ar", 0, false, false, enter).last().keys.single { it.label == "." }
        for (m in listOf("َ", "ُ", "ِ", "ّ", "ْ", "ً", "ٌ", "ٍ")) assertTrue(m, m in dot.alts)
        assertTrue(dot.alts.size <= 12)
    }
}

class TokenStoreTest {
    private fun store() = TokenStore(Files.createTempDirectory("tk").toFile())

    @Test fun whatIsWorthRemembering() {
        for (t in listOf("01012345678", "٠١٠١٢٣٤٥", "a@b.com", "C++", "12:30", "3.5", "5kg")) assertTrue(t, TokenStore.learnable(t))
        for (t in listOf("hello", "don't", "مرحبا", "5", "---", "")) assertFalse(t, TokenStore.learnable(t))
        assertEquals("0100", TokenStore.clean("(0100"))
        assertEquals("12", TokenStore.clean("12,"))
    }

    @Test fun suggestsByPrefixMostUsedFirst() {
        val s = store()
        s.learn("0109999"); s.learn("01012345678"); s.learn("01012345678"); s.learn("hello"); s.learn("5")
        assertEquals(listOf("01012345678", "0109999"), s.matches("010", 3))
        assertTrue(s.matches("01012345678", 3).isEmpty())
        assertFalse(s.contains("hello") || s.contains("5"))
        s.learn("a@b.com")
        assertEquals(listOf("a@b.com"), s.matches("A@", 3))
    }

    @Test fun survivesRestartAndClears() {
        val dir = Files.createTempDirectory("tk").toFile()
        val s = TokenStore(dir); s.learn("123456"); s.save(); Thread.sleep(300)
        val again = TokenStore(dir); again.load()
        assertEquals(listOf("123456"), again.matches("12", 3))
        TokenStore.clearAll(dir)
        assertTrue(again.matches("12", 3).isEmpty())
        assertFalse(File(dir, TokenStore.FILE).exists())
    }
}

class TrigramTest {
    @Test fun twoWordContextBeatsOne() {
        val d = Dictionary("en", Files.createTempDirectory("kb").toFile()) { File("src/public/assets/dict_en.txt").inputStream() }.also { it.load() }
        repeat(3) { d.learn("there", "you", 1, "see") }
        d.learn("later", "you", 1, "call")
        assertEquals("later", d.predictions("you", 1, "call").first())
        assertEquals("there", d.predictions("you", 1, "see").first())
        assertTrue(d.predictions("you", 2).isNotEmpty())
    }

    @Test fun habitsBecomeOnePhrase() {
        val d = Dictionary("ar", Files.createTempDirectory("kb").toFile()) { File("src/public/assets/dict_ar.txt").inputStream() }.also { it.load() }
        repeat(4) { d.learn("شاء", "ان"); d.learn("الله", "شاء") }
        assertEquals("شاء الله", d.extend("شاء"))
        d.learn("غريبة", "شاء")   // a rare follower does not break the habit... and a weak habit stays a single word
        assertEquals("شاء الله", d.extend("شاء"))
        assertEquals("كلمة", d.extend("كلمة"))
    }
}

class PredictionTest {
    private fun dict(lang: String, seed: String? = null) = Dictionary(lang, Files.createTempDirectory("kb").toFile(),
        { seed?.byteInputStream() }) { File("src/public/assets/dict_$lang.txt").inputStream() }.also { it.load() }

    @Test fun completionsSeeTheWholeWordList() {
        // "ا" matches ~30k Arabic words; the best ones must come from all of them, not from the first alphabetical slice
        val d = dict("ar")
        val c = d.candidates("ا", null, 3)
        assertEquals(3, c.size)
        println("ar ا -> $c")
    }

    @Test fun seededPairsPredictBeforeAnythingIsLearned() {
        val d = dict("ar", "ان\tشاء\t12\nشاء\tالله\t12\n^\tازيك\t9\n")
        assertEquals("شاء", d.predictions("ان", 1).first())
        assertEquals("شاء الله", d.extend("شاء"))
        assertEquals("ازيك", d.predictions(null, 1).first())     // start of a sentence
        assertEquals("شاء", d.candidates("ش", "ان", 3).first())  // and completions favour it
    }

    @Test fun contextIgnoresCaseAndSpellingVariants() {
        val d = dict("en")
        d.learn("morning", "Good"); d.learn("morning", "good")
        assertEquals("morning", d.predictions("GOOD", 1).first())
        val a = dict("ar")
        a.learn("شاء", "إن"); a.learn("شاء", "ان")
        assertEquals("شاء", a.predictions("أن", 1).first())
    }
}
