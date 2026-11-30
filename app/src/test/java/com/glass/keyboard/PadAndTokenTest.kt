package com.glass.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

class BackupTest {
    @Test fun exportThenImportMergesAndIsRepeatable() {
        val a = Files.createTempDirectory("a").toFile(); val b = Files.createTempDirectory("b").toFile()
        File(a, "learned_ar.tsv").writeText("شاء\t5\nكلمة\t2")
        File(a, "bigram_ar.tsv").writeText("ان\tشاء\t9")
        File(a, TokenStore.FILE).writeText("01012345678\t3")
        File(b, "learned_ar.tsv").writeText("شاء\t7")      // the other device knows it better
        val text = Backup.export(a)
        assertTrue(text.startsWith(Backup.HEADER))
        assertTrue(Backup.import(b, text) > 0)
        val merged = File(b, "learned_ar.tsv").readLines().associate { it.substringBefore('\t') to it.substringAfter('\t').toInt() }
        assertEquals(7, merged["شاء"]); assertEquals(2, merged["كلمة"])      // larger count wins, new words are added
        assertEquals("ان\tشاء\t9", File(b, "bigram_ar.tsv").readText())
        val once = File(b, "learned_ar.tsv").readText()
        Backup.import(b, text)
        assertEquals(once, File(b, "learned_ar.tsv").readText())                // importing twice changes nothing
    }

    @Test fun rejectsOtherFilesAndUnsafeNames() {
        val d = Files.createTempDirectory("c").toFile()
        assertEquals(-1, Backup.import(d, "hello"))
        Backup.import(d, Backup.HEADER + "\n@@ ../evil.tsv\nx\t1\n@@ learned_en.tsv\nok\t1\n")
        assertTrue(File(d, "learned_en.tsv").exists())
        assertFalse(File(d.parentFile, "evil.tsv").exists())
    }
}

class OtpTest {
    @Test fun findsTheCode() {
        assertEquals("482913", Otp.extract("Your verification code is 482913. Do not share it."))
        assertEquals("1234", Otp.extract("1234 is your OTP for login"))
        assertEquals("123456", Otp.extract("رمز التحقق الخاص بك هو ١٢٣٤٥٦"))
        assertEquals("556677", Otp.extract("كود التفعيل: 556-677"))
        assertEquals(null, Otp.extract("Your order 123456 has shipped"))      // no keyword: not a code
        assertEquals(null, Otp.extract("Call 01012345678 for the code"))     // a phone number is not a code
    }

    @Test fun codesAreNotLearnedAsNumbers() {
        OtpHolder.offer("908172")
        assertTrue(OtpHolder.isRecent("908172"))
        assertEquals("908172", OtpHolder.current())
        OtpHolder.consume()
        assertEquals(null, OtpHolder.current())
        assertTrue(OtpHolder.isRecent("908172"))
    }
}

class GifParseTest {
    @Test fun readsGiphyResponse() {
        val json = """{"data":[{"id":"abc","url":"https://giphy.com/gifs/abc","images":{"fixed_width_small_still":{"url":"https://m/s.gif"},"fixed_width":{"url":"https://m/200.gif"}}},
            {"id":"bad","images":{}}],"meta":{"status":200}}"""
        val items = GifApi.parse(json)
        assertEquals(1, items.size)
        assertEquals("https://m/s.gif", items[0].preview); assertEquals("https://m/200.gif", items[0].send); assertEquals("https://giphy.com/gifs/abc", items[0].page)
    }
}

class GifRealResponseTest {
    @Test fun parsesARealGiphyResponse() {
        val json = javaClass.getResourceAsStream("/giphy_search.json")!!.bufferedReader().use { it.readText() }
        val items = GifApi.parse(json)
        assertEquals(3, items.size)
        for (i in items) {
            assertTrue(i.preview.startsWith("https://") && i.send.startsWith("https://") && i.page.startsWith("https://"))
            assertTrue(i.id.isNotEmpty())
        }
    }
}

class TranslationTest {
    private val src = File("src/main/java/com/glass/keyboard").listFiles { f -> f.extension == "kt" }!!

    @Test fun everyTextOnScreenIsTranslated() {
        val missing = ArrayList<String>()
        val call = Regex("L\\.[tf]\\([^,]+, \"((?:[^\"\\\\]|\\\\.)*)\"")
        for (f in src) for (m in call.findAll(f.readText())) {
            val key = m.groupValues[1]
            if (L.entry(key) == null) missing += "${f.name}: $key"
        }
        assertTrue("not in the table: $missing", missing.isEmpty())
    }

    @Test fun placeholdersMatchInEveryLanguage() {
        val bad = ArrayList<String>()
        val table = Regex("\"((?:[^\"\\\\]|\\\\.)*)\" to arrayOf").findAll(File("src/main/java/com/glass/keyboard/Strings.kt").readText())
        for (m in table) {
            val key = m.groupValues[1].replace("\\\"", "\"")
            val e = L.entry(key) ?: continue
            val ph = Regex("\\{\\d}").findAll(key).map { it.value }.toSet()
            if (e.size != 4 || e.any { t -> t.isBlank() || Regex("\\{\\d}").findAll(t).map { it.value }.toSet() != ph }) bad += key
        }
        assertTrue("bad entries: $bad", bad.isEmpty())
    }
}

class SpaceSplitTest {
    private fun dict(lang: String) = Dictionary(lang, Files.createTempDirectory("kb").toFile(),
        { File("src/main/assets/seed_$lang.tsv").inputStream() }) { File("src/public/assets/dict_$lang.txt").inputStream() }.also { it.load() }

    @Test fun english() {
        val d = dict("en")
        for ((typed, want) in listOf("howare" to "how are", "thankyou" to "thank you", "inthe" to "in the", "toomuch" to "too much",
            "iloveyou" to "I love you", "ofthe" to "of the")) {
            val r = d.spaceSplit(typed)
            assertEquals(typed, want, r?.text)
            assertTrue("$typed should be applied on space", r!!.auto)
        }
        // a piece as short as "up" has no pair behind it, so that one is only suggested, not applied
        assertEquals("whats up", d.spaceSplit("whatsup")?.text)
        assertFalse(d.spaceSplit("whatsup")!!.auto)
        // real words are left alone
        for (w in listOf("together", "already", "tomorrow", "nowhere", "however", "alright", "myself", "nothing", "without", "another", "hello"))
            assertNull(w, d.spaceSplit(w))
    }

    @Test fun typosAreNotTurnedIntoPhrases() {
        val d = dict("en")
        for (w in listOf("youol", "aregt", "hoube", "whoee", "gotha", "timus")) assertFalse(w, d.spaceSplit(w)?.auto == true)
    }

    @Test fun arabic() {
        val d = dict("ar")
        for ((typed, want) in listOf("انشاءالله" to "ان شاء الله", "كيفحالك" to "كيف حالك", "مشعارف" to "مش عارف", "شكراجدا" to "شكرا جدا", "انتفين" to "انت فين")) {
            val r = d.spaceSplit(typed)
            assertEquals(typed, want, r?.text)
            assertTrue("$typed should be applied on space", r!!.auto)
        }
        for (w in listOf("الحمدلله", "بعدين", "وبعدين", "شكرا", "ازيك")) assertNull(w, d.spaceSplit(w))
    }

    @Test fun keepsCaseAndLearnedWords() {
        val d = dict("en")
        assertEquals("How are", d.spaceSplit("Howare")?.text)
        d.learn("howare", null, 2)
        assertNull(d.spaceSplit("howare"))      // something the user types on purpose is never split
    }
}
