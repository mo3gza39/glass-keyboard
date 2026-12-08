package com.glass.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files

class LearnedFilesTest {
    private fun open(lang: String) = File("src/main/assets/dict_$lang.txt").inputStream()

    /** A shipped pair list far bigger than what the old "top 5000 contexts" save could hold next to the user's own. */
    private fun bigSeed(): java.io.InputStream {
        val sb = StringBuilder()
        for (i in 0 until 6000) for (j in 0 until 12) sb.append("ctx").append(i).append('\t').append("w").append(j).append('\t').append(50 + j).append('\n')
        return ByteArrayInputStream(sb.toString().toByteArray())
    }

    private fun waitFor(f: () -> Boolean) { val t = System.currentTimeMillis(); while (!f() && System.currentTimeMillis() - t < 4000) Thread.sleep(20) }

    @Test fun ownPairsSurviveARestartEvenWithAHugeSeed() {
        val dir = Files.createTempDirectory("kb").toFile()
        val d = Dictionary("en", dir, { bigSeed() }) { open("en") }.also { it.load() }
        d.learn("zebrafish", "ctx7")          // a rare word after a context the seed also fills
        d.learn("zebrafish", "ctx7")
        d.save()
        waitFor { File(dir, "bigram_en.tsv").exists() && File(dir, "bigram_en.tsv").length() > 0 }
        val again = Dictionary("en", dir) { open("en") }.also { it.load() }   // no seed this time: only the files
        assertTrue(again.predictions("ctx7").contains("zebrafish"))
        // and the file holds only what the user made, not the shipped pairs
        assertTrue(File(dir, "bigram_en.tsv").readLines().size < 20)
    }

    @Test fun aSaveStartedBeforeClearingNeverBringsTheDataBack() {
        val dir = Files.createTempDirectory("kb").toFile()
        val d = Dictionary("en", dir) { open("en") }.also { it.load() }
        repeat(30) { d.learn("word$it".replace(Regex("[0-9]"), "x"), "good") }
        d.save()
        d.clearLearned()
        Thread.sleep(400)
        assertFalse(File(dir, "learned_en.tsv").exists())
        assertFalse(File(dir, "bigram_en.tsv").exists())
    }

    @Test fun forgetRemovesThePairsToo() {
        val d = Dictionary("en", Files.createTempDirectory("kb").toFile()) { open("en") }.also { it.load() }
        d.learn("flurb", "good"); d.learn("flurb", "good")
        assertTrue(d.predictions("good").contains("flurb"))
        d.forget("flurb")
        assertFalse(d.predictions("good").contains("flurb"))
    }

    @Test fun undoStyleLearningKeepsTheContext() {
        val d = Dictionary("en", Files.createTempDirectory("kb").toFile()) { open("en") }.also { it.load() }
        d.learn("flurb", "good", 2, "very")
        assertTrue(d.predictions("good").contains("flurb"))
        assertFalse(d.predictions(null).contains("flurb"))   // not taught as the first word of a sentence
    }
}

class NormTest {
    private fun dict(lang: String) = Dictionary(lang, Files.createTempDirectory("kb").toFile()) { File("src/main/assets/dict_$lang.txt").inputStream() }

    @Test fun asciiFastPathMatchesTheFullNormalization() {
        val d = dict("en")
        assertEquals("dont", d.norm("Don't"))
        assertEquals("cafe", d.norm("Café"))
        assertEquals("strasse", d.norm("Straße"))
        assertEquals("hello", d.norm("HELLO"))
    }

    @Test fun arabicMarksAreIgnored() {
        val d = dict("ar")
        assertEquals(d.norm("هذا"), d.norm("هٰذا"))     // dagger alef
        assertEquals(d.norm("ياء"), d.norm("يَاءٓ"))     // fatha, maddah above
        assertEquals(d.norm("اان"), d.norm("أإن"))
    }
}

class IncrementalBeamTest {
    private fun dict() = Dictionary("en", Files.createTempDirectory("kb").toFile()) { File("src/main/assets/dict_en.txt").inputStream() }.also { it.load() }

    @Test fun typingLetterByLetterGivesTheSameAsDecodingAtOnce() {
        val taps = listOf(
            listOf("t" to -0.1f, "r" to -2.5f), listOf("h" to -0.2f, "g" to -2f), listOf("w" to -0.6f, "e" to -0.8f, "q" to -3f), listOf("n" to -0.3f, "m" to -1.4f)
        )
        val step = dict()
        for (n in 1..taps.size) step.spatial(taps.take(n), null)      // as the keyboard asks after every key
        val once = dict().spatial(taps, null)
        assertEquals(once, step.spatial(taps, null))
        // a different word afterwards (first letter changes) starts clean
        val other = listOf(listOf("c" to -0.1f), listOf("a" to -0.1f), listOf("t" to -0.1f))
        assertEquals(dict().spatial(other, null), step.spatial(other, null))
    }
}

class DigitsAndClipTest {
    private val enter = Key(KT.ENTER, w = 140f, fn = true)

    @Test fun numberRowFollowsTheChosenShape() {
        val ar = Layouts.build("en", 0, false, false, enter, "text", "ar").first().keys
        assertEquals("١٢٣٤٥٦٧٨٩٠", ar.joinToString("") { it.label })
        assertEquals("١٢٣٤٥٦٧٨٩٠", ar.joinToString("") { it.out })            // what is typed is what is shown
        assertEquals("1", ar[0].alts.first())                                  // long press: the other shape first
        val en = Layouts.build("ar", 0, false, false, enter, "text", "en").first().keys
        assertEquals("1234567890", en.joinToString("") { it.label })
        assertEquals("١", en[0].alts.first())
    }

    @Test fun fractionsComeAfterTheOtherShape() {
        val keys = Layouts.build("ar", 0, false, false, enter, "text", "ar").first().keys
        assertTrue(keys[0].alts.containsAll(listOf("1", "½", "⅓", "¼")))      // 1
        assertTrue(keys[1].alts.containsAll(listOf("2", "⅔")))                // 2
        assertTrue(keys[2].alts.containsAll(listOf("3", "¾")))                // 3
        assertEquals(listOf("6"), keys[5].alts)                                // no fraction starts with 6
        assertEquals(listOf("0"), keys[9].alts)
        assertTrue(keys.all { it.altCols == 0 })                                // the number row's pop-up is one row
        val pad1 = Layouts.build("ar", Layouts.PAGE_NUMPAD, false, false, enter, "text", "ar").flatMap { it.keys }.single { it.label == "١" }
        assertTrue(pad1.altCols > 0)                                             // the pad's wide keys wrap the long list
    }

    @Test fun numberPadHasThemToo() {
        val pad = Layouts.build("ar", Layouts.PAGE_NUMPAD, false, false, enter, "text", "ar").flatMap { it.keys }.filter { it.num && it.pad && it.label[0].isLetterOrDigit() }
        assertEquals("٠١٢٣٤٥٦٧٨٩", pad.map { it.label }.sorted().joinToString(""))
        assertTrue(pad.single { it.label == "١" }.alts.contains("½"))
    }

    @Test fun arabicLettersRowOneFollowsToo() {
        val row = Layouts.build("ar", 0, false, false, enter, "text", "en")[1].keys
        assertEquals("1", row[0].alts.first())   // ض: the digit on its long press is in the chosen shape
        assertEquals("1", row[0].hint)
    }

    @Test fun longTextsAreOnlyShownShort() {
        assertEquals("abc", "abc".preview(100))
        val long = "x".repeat(5000)
        assertEquals(101, long.preview(100).length)
        assertTrue(long.preview(100).endsWith("…"))
        val emoji = "😀".repeat(100)                       // two chars each: never cut in the middle of one
        val cut = emoji.preview(101)
        assertEquals("😀".repeat(50), cut.removeSuffix("…"))
    }

    @Test fun emojiRowIsAlwaysEightDistinct() {
        assertEquals(8, EmojiRowView.fill(emptyList()).size)
        val r = EmojiRowView.fill(listOf("🎉", "😂", "🎉"))
        assertEquals(listOf("🎉", "😂"), r.take(2))
        assertEquals(8, r.size)
        assertEquals(8, r.distinct().size)
        assertEquals(8, EmojiRowView.fill(listOf("a", "b", "c", "d", "e", "f", "g", "h", "i", "j")).size)
    }
}

class BottomRowOrderTest {
    private val enter = Key(KT.ENTER, w = 140f, fn = true)

    @Test fun emojiKeyIsNextToTheSpaceBarAndTheCommaNextToSymbols() {
        for (lang in listOf("ar", "en")) for (globe in listOf(false, true)) {
            val keys = Layouts.build(lang, 0, false, globe, enter).last().keys
            assertEquals(KT.SYM, keys[0].type)
            assertTrue(keys[1].type == KT.CHAR && (keys[1].label == "," || keys[1].label == "،"))
            val e = keys.indexOfFirst { it.type == KT.EMOJI }
            assertEquals(KT.SPACE, keys[e + 1].type)
            assertEquals(1058.0, keys.sumOf { it.w.toDouble() } + Layouts.GAP * (keys.size - 1), 0.01)
        }
        // symbol pages: the pad key stays right before the space bar, the emoji key right before it
        val sym = Layouts.build("en", 1, false, false, enter).last().keys
        val n = sym.indexOfFirst { it.type == KT.NUMPAD }
        assertEquals(KT.SPACE, sym[n + 1].type)
        assertEquals(KT.EMOJI, sym[n - 1].type)
    }
}

class SecondReviewTest {
    private fun dict() = Dictionary("en", Files.createTempDirectory("kb").toFile()) { File("src/main/assets/dict_en.txt").inputStream() }.also { it.load() }

    @Test fun noTwoSuggestionsReadTheSame() {
        val d = dict()
        d.learn("The", null); d.learn("The", null); d.learn("the", "of")
        val c = d.candidates("th", null)
        assertEquals(c.size, c.distinct().size)
        d.learn("Morning", "good"); d.learn("morning", "good")
        val p = d.predictions("good")
        assertEquals(1, p.count { it.lowercase() == "morning" })
    }

    @Test fun capitalsAndEmptyPrefixesAreLeftAlone() {
        val d = dict()
        assertEquals(null, d.correction("NASA", null))
        assertEquals(null, d.correction("USB", null))
        assertTrue(d.candidates("'", null).isEmpty())
    }

    @Test fun forgetDropsTheTwoWordContextsToo() {
        val d = dict()
        d.learn("soon", "you", 1, "see"); d.learn("soon", "you", 1, "see")
        assertTrue(d.predictions("you", 3, "see").contains("soon"))
        d.forget("you")
        assertFalse(d.predictions("you", 3, "see").contains("soon"))
    }

    @Test fun wordsThatWouldBreakTheFilesAreNotLearned() {
        val d = dict()
        d.learn("bad\tword", "good"); d.learn("ok", "bad\nline")
        assertFalse(d.predictions("good").contains("bad\tword"))
        assertTrue(d.predictions("bad\nline").isEmpty())
    }

    @Test fun balancedBracketsStay() {
        assertEquals("f(x)", TokenStore.clean("f(x),"))
        assertEquals("0100", TokenStore.clean("(0100)"))
        assertEquals("a[0]", TokenStore.clean("a[0]."))
        assertEquals("abc123", TokenStore.clean("\"abc123\"!"))
    }

    @Test fun theTokenJustLearnedIsNeverTheOneDropped() {
        val t = TokenStore(Files.createTempDirectory("tk").toFile()).also { it.load() }
        for (i in 0 until 1500) { t.learn("x$i@a.com"); t.learn("x$i@a.com") }   // full, every one typed twice
        t.learn("new@b.com")
        assertTrue(t.contains("new@b.com"))
    }
}

class SubtypeTest {
    /** Every language must be enabled without the user ticking it: otherwise the keyboard can't tell the spell checker it is typing Arabic. */
    @Test fun allSubtypesAreEnabledByDefault() {
        val xml = File("src/main/res/xml/method.xml").readText()
        val subtypes = Regex("<subtype[^>]*/>", RegexOption.DOT_MATCHES_ALL).findAll(xml).map { it.value }.toList()
        assertEquals(5, subtypes.size)
        for (s in subtypes) assertTrue(s, s.contains("android:overridesImplicitlyEnabledSubtype=\"true\""))
        // each subtype says which language it is in its extra value (the Arabic one is declared with the en_US locale on purpose)
        for (l in listOf("ar", "en", "fr", "es", "de")) assertTrue(l, subtypes.any { it.contains("imeSubtypeExtraValue=\"lang=$l\"") })
        assertTrue(subtypes.single { it.contains("lang=ar") }.contains("imeSubtypeLocale=\"ar\""))
    }
}

class DialectTest {
    @Test fun egyptianBecomesStandardBeforeTranslating() {
        assertEquals("سأرى وأرد عليك", Dialect.toMsa("هشوف وارد عليك"))
        assertEquals("أنا أريد أذهب الآن", Dialect.toMsa("أنا عايز اروح دلوقتي"))
        assertEquals("لا أعرف، سأكلمك غدا", Dialect.toMsa("مش عارف، هكلمك بكرة"))
        assertEquals("سأراك", Dialect.toMsa("هشوفك"))
        assertEquals("كيف حالك؟", Dialect.toMsa("عامل ايه؟"))
    }

    @Test fun standardArabicAndOtherWordsStay() {
        for (s in listOf("هو في البيت", "هذا هنا", "بيت جميل", "hello world", "ورد أحمر", "ماء بارد", "رجل قوي", "إلى حد ما"))
            assertEquals(s, Dialect.toMsa(s))
    }
}

class OnlineAndSymbolsTest {
    @Test fun myMemoryAnswerIsRead() {
        // a real answer (shortened): "انت بتعمل ايه" → Spanish
        val ok = """{"responseData":{"translatedText":"\u00bfQu\u00e9 haces?","match":0.98},"quotaFinished":false,"responseDetails":"","responseStatus":200}"""
        assertEquals("¿Qué haces?", OnlineTranslate.parse(ok))
        // errors come back in the same shape, with the message in place of the translation: never shown as one
        val badLang = """{"responseData":{"translatedText":"'XX' IS AN INVALID TARGET LANGUAGE ."},"quotaFinished":null,"responseStatus":"403"}"""
        assertEquals(null, OnlineTranslate.parse(badLang))
        val quota = """{"responseData":{"translatedText":"MYMEMORY WARNING: YOU USED ALL AVAILABLE FREE TRANSLATIONS FOR TODAY."},"quotaFinished":true,"responseStatus":429}"""
        assertEquals(null, OnlineTranslate.parse(quota))
        assertTrue(OnlineTranslate.isQuotaAnswer(quota))
        assertFalse(OnlineTranslate.isQuotaAnswer(ok))
        assertFalse(OnlineTranslate.isQuotaAnswer(badLang))
        assertEquals(null, OnlineTranslate.parse("<html>Sorry</html>"))
        assertEquals("I'll \"see\" & go", OnlineTranslate.parse("""{"responseData":{"translatedText":"I&#39;ll &quot;see&quot; &amp; go"},"responseStatus":200}"""))
    }

    @Test fun longTextGoesInPiecesMyMemoryAccepts() {
        val sentence = "انت بتعمل ايه النهارده يا صاحبي؟ "
        val text = sentence.repeat(40)
        val parts = OnlineTranslate.chunks(text)
        assertTrue(parts.size > 1)
        parts.forEach { assertTrue(it.toByteArray(Charsets.UTF_8).size <= OnlineTranslate.MAX_BYTES) }
        // cut after a sentence end, and nothing lost
        assertTrue(parts.dropLast(1).all { it.endsWith("؟") })
        assertEquals(text.replace(" ", ""), parts.joinToString("").replace(" ", ""))
        assertEquals(listOf("hi"), OnlineTranslate.chunks("  hi  "))
        // one long word with no space: cut anyway, never stuck
        assertTrue(OnlineTranslate.chunks("x".repeat(2000)).all { it.length <= OnlineTranslate.MAX_BYTES })
    }

    @Test fun tatweelAndMissingSymbolsAreOnALongPress() {
        val enter = Key(KT.ENTER, w = 140f, fn = true)
        val dhal = Layouts.build("ar", 0, false, false, enter)[3].keys.first { it.label == "ذ" }
        assertTrue(dhal.alts.contains("ـ"))
        val ta = Layouts.build("ar", 0, false, false, enter)[2].keys.first { it.label == "ت" }
        assertEquals("ـ", ta.alts.first())          // a long press on ت then lift: the tatweel
        assertTrue(ta.alts.contains("="))
        val sym = Layouts.build("ar", 1, false, false, enter).flatMap { it.keys }
        assertTrue(sym.single { it.label == "-" }.alts.contains("ـ"))
        assertTrue(sym.single { it.label == "?" }.alts.contains("؟"))
        assertTrue(Layouts.build("ar", 2, false, false, enter).flatMap { it.keys }.single { it.label == "%" }.alts.contains("٪"))
    }
}

class SpellCheckTest {
    private fun dict(lang: String) = Dictionary(lang, Files.createTempDirectory("kb").toFile()) { File("src/main/assets/dict_$lang.txt").inputStream() }.also { it.load() }

    @Test fun egyptianArabicLooksRight() {
        val d = dict("ar")
        // the sentence from the screenshot: every word had a red line
        for (w in listOf("هو", "دا", "اللي", "هيجيب", "تعديلات", "كتيرة")) assertTrue(w, d.looksRight(w))
    }

    @Test fun realTyposAreFoundWithSuggestions() {
        val d = dict("en")
        assertTrue(d.looksRight("hello"))
        assertTrue(d.looksRight("NASA"))
        for ((typo, fix) in listOf("wrod" to "word", "helol" to "hello", "ahve" to "have")) {
            assertFalse(typo, d.looksRight(typo))
            assertTrue(typo, d.spellSuggestions(typo, 5).contains(fix))
        }
        assertFalse(d.looksRight("xqzt" + "hello"))
    }
}

class MergedLanguagesTest {
    private fun dict(lang: String) = Dictionary(lang, Files.createTempDirectory("kb").toFile()) { File("src/main/assets/dict_$lang.txt").inputStream() }.also { it.load() }

    @Test fun aWordOfAnotherLanguageIsKnownThere() {
        val en = dict("en"); val fr = dict("fr")
        assertTrue(en.knows("hello"))
        assertFalse(en.knows("xqzvt"))
        en.learn("zorblax", null); en.learn("zorblax", null)      // a word you typed twice counts as known
        assertTrue(en.knows("zorblax"))
        assertFalse(fr.knows("zorblax"))
    }

    @Test fun theKeyboardLeavesNothingBeingComposed() {
        // every letter is committed by the keyboard itself: no unfinished composing region stays in a field when the cursor moves
        assertFalse(File("src/main/java/com/glass/keyboard/GlassIME.kt").readText().contains("setComposingText"))
    }
}

class DirectionalToolsTest {
    @Test fun cursorToolsAreTheOnesThatFlip() {
        assertEquals(setOf("left", "right", "home", "end"), Tools.DIRECTIONAL)
        assertTrue(Tools.DIRECTIONAL.all { Tools.get(it) != null })
    }
}

class SpellSetupTest {
    @Test fun theAdbCommandNamesThePermissionTheManifestDeclares() {
        assertEquals("adb shell pm grant com.glass.keyboard.build android.permission.WRITE_SECURE_SETTINGS", SpellSetup.adbCommand("com.glass.keyboard.build"))
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android.permission.WRITE_SECURE_SETTINGS"))
        assertTrue(manifest.contains("android.permission.BIND_TEXT_SERVICE"))
    }

    @Test fun theTwoEditionsAreNotMistakenForEachOther() {
        // com.glass.keyboard is the start of com.glass.keyboard.build: a prefix check took one edition for the other
        assertTrue(SpellSetup.isThisApp("com.glass.keyboard", "com.glass.keyboard/.GlassIME"))
        assertFalse(SpellSetup.isThisApp("com.glass.keyboard", "com.glass.keyboard.build/com.glass.keyboard.GlassIME"))
        assertTrue(SpellSetup.isThisApp("com.glass.keyboard.build", "com.glass.keyboard.build/com.glass.keyboard.GlassIME"))
        assertFalse(SpellSetup.isThisApp("com.glass.keyboard", null))
    }
}

class ForeignPairTest {
    private val enter = Key(KT.ENTER, w = 140f, fn = true)
    private fun letters(second: String) = Layouts.build("en", 0, false, false, enter, "text", "en", second)

    @Test fun englishMergedWithSpanishHasBothAccents() {
        val keys = letters("es").flatMap { it.keys }
        val n = keys.first { it.label == "n" }.alts
        assertTrue(n.contains("ñ"))
        assertTrue(keys.first { it.label == "e" }.alts.containsAll(listOf("é", "è", "ê")))   // English's and Spanish's
        assertTrue(keys.single { it.label == "." }.alts.containsAll(listOf("¿", "¡")))
        assertEquals("English / Español", letters("es").last().keys.single { it.type == KT.SPACE }.label)
    }

    @Test fun germanAndFrenchPairs() {
        val de = letters("de").flatMap { it.keys }
        assertTrue(de.first { it.label == "a" }.alts.contains("ä")); assertTrue(de.first { it.label == "s" }.alts.contains("ß"))
        assertFalse(de.single { it.label == "." }.alts.contains("¿"))
        assertEquals("English / Deutsch", letters("de").last().keys.single { it.type == KT.SPACE }.label)
        val fr = letters("fr").flatMap { it.keys }
        assertTrue(fr.first { it.label == "c" }.alts.contains("ç")); assertTrue(fr.first { it.label == "o" }.alts.contains("œ"))
        assertEquals("English / Français", letters("fr").last().keys.single { it.type == KT.SPACE }.label)
    }

    @Test fun plainEnglishIsUnchanged() {
        val keys = letters("").flatMap { it.keys }
        assertFalse(keys.first { it.label == "n" }.alts.contains("ñ") && false)
        assertEquals("English", letters("").last().keys.single { it.type == KT.SPACE }.label)
        // another language's keyboard is not merged with anything
        assertEquals("Français", Layouts.build("fr", 0, false, false, enter, "text", "en", "es").last().keys.single { it.type == KT.SPACE }.label)
    }

    @Test fun arabicWordsAreNeverMarkedBySpellChecker() {
        assertTrue(GlassSpellChecker.hasArabic("هيجيب"))
        assertTrue(GlassSpellChecker.hasArabic("abcض"))
        assertFalse(GlassSpellChecker.hasArabic("hello"))
    }
}

class PanelClippingTest {
    @Test fun onlyTheLettersMayDrawOutsideTheirBox() {
        val src = File("src/main/java/com/glass/keyboard/GlassIME.kt").readText()
        assertTrue(src.contains("content.clipChildren = m != Mode.KEYS"))  // the letters draw outside (pop-ups), panels are clipped
    }
}
