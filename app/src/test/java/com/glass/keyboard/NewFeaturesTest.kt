package com.glass.keyboard

import android.text.InputType
import android.view.inputmethod.EditorInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** The network log keeps where a request went and how much text went with it, never the text or the link's query. */
class NetLogTest {
    @Before fun reset() = NetLog.resetForTest()

    @Test fun onlyTheHostIsKeptNeverTheQuery() {
        NetLog.log("https://translate.googleapis.com/translate_a/single?client=gtx&q=%D8%A7%D8%B2%D9%8A%D9%83", NetLog.Kind.TRANSLATE, true, 4)
        val e = NetLog.all().single()
        assertEquals("translate.googleapis.com", e.host)
        assertEquals(4, e.sentChars)
        assertFalse(e.line().contains("q="))
        assertFalse(e.line().contains("%D8"))
    }

    @Test fun aBurstOfTheSameRequestsIsOneLine() {
        repeat(30) { NetLog.log("https://media.giphy.com/media/x$it/200_s.gif", NetLog.Kind.GIF_PREVIEW, true, now = 1_000L + it) }
        val e = NetLog.all().single()
        assertEquals(30, e.count)
        // a minute later, or a failure, starts a new line
        NetLog.log("https://media.giphy.com/media/y/200_s.gif", NetLog.Kind.GIF_PREVIEW, true, now = 200_000L)
        NetLog.log("https://media.giphy.com/media/z/200_s.gif", NetLog.Kind.GIF_PREVIEW, false, now = 200_001L)
        assertEquals(3, NetLog.all().size)
        assertFalse(NetLog.all().first().ok)   // newest first
    }

    @Test fun onlyTheNewestLinesAreKept() {
        repeat(NetLog.MAX + 50) { NetLog.log("https://h$it.example/", NetLog.Kind.TRANSLATE, true, now = it * 100_000L) }
        assertEquals(NetLog.MAX, NetLog.all().size)
        assertEquals("h${NetLog.MAX + 49}.example", NetLog.all().first().host)
    }

    @Test fun aSavedLineReadsBack() {
        val e = NetLog.Entry(123L, "api.giphy.com", NetLog.Kind.GIF_SEARCH, false, 5, 2)
        val back = NetLog.Entry.parse(e.line())!!
        assertEquals(listOf(123L, "api.giphy.com", NetLog.Kind.GIF_SEARCH, false, 5, 2), listOf(back.time, back.host, back.kind, back.ok, back.sentChars, back.count))
        assertNull(NetLog.Entry.parse("garbage"))
    }
}

/** Typing statistics: numbers only, speed from typing time only, nothing while switched off. */
class StatsTest {
    @Before fun reset() { Stats.resetForTest(); Stats.enabled = true }

    @Test fun speedCountsOnlyTheTimeSpentTyping() {
        // two bursts of 151 letters 200 ms apart (300 gaps: a minute of typing), with a 10-minute pause between them that must not count
        var t = 1_000L
        repeat(151) { Stats.letter(t); t += 200 }
        t += 600_000
        repeat(151) { Stats.letter(t); t += 200 }
        val s = Stats.snapshot()
        assertEquals(302L, s.letters)
        assertEquals(60, s.wpm)   // 300 timed letters = 60 words of 5, in one minute of typing
    }

    @Test fun keptCorrectionsAndSavedLetters() {
        repeat(4) { Stats.correction() }
        Stats.undone()
        Stats.picked(5); Stats.picked(0)
        val s = Stats.snapshot()
        assertEquals(75, s.keptPercent)
        assertEquals(2L, s.picked)
        assertEquals(5L, s.saved)
        assertNull(Stats.snapshot().wpm)   // under a minute of typing: no speed yet
    }

    @Test fun wordsAreCountedPerDay() {
        val now = System.currentTimeMillis()
        repeat(3) { Stats.word(now) }
        Stats.word(now - 86_400_000L)
        val s = Stats.snapshot(now)
        assertEquals(Stats.DAYS, s.perDay.size)
        assertEquals(3, s.today)
        assertEquals(1, s.perDay[Stats.DAYS - 2])
        assertEquals(4L, s.words)
    }

    @Test fun nothingIsCountedWhileSwitchedOff() {
        Stats.enabled = false
        Stats.word(); Stats.letter(1); Stats.correction(); Stats.emoji()
        val s = Stats.snapshot()
        assertEquals(0L, s.words + s.letters + s.corrections + s.emoji)
    }
}

/** Per-app modes: a fixed language, remembering the last one, incognito and auto-correct per app. */
class AppModesTest {
    @Test fun aFixedLanguageWinsOverTheRememberedOne() {
        val p = FakePrefs()
        p.edit().putBoolean(AppModes.REMEMBER, true).apply()
        AppModes.usedLang(p, "com.chat", "en")
        assertEquals("en", AppModes.startLang(p, "com.chat", listOf("ar", "en")))
        AppModes.set(p, "com.chat", AppModes.Mode(lang = "ar"))
        assertEquals("ar", AppModes.startLang(p, "com.chat", listOf("ar", "en")))
        // a language that is not enabled any more is not used
        assertNull(AppModes.startLang(p, "com.chat", listOf("en", "fr")).takeIf { it == "ar" })
    }

    @Test fun nothingIsRememberedWhileRememberingIsOff() {
        val p = FakePrefs()
        AppModes.usedLang(p, "com.chat", "en")
        assertNull(AppModes.startLang(p, "com.chat", listOf("ar", "en")))
    }

    @Test fun aModeBackToNormalIsDropped() {
        val p = FakePrefs()
        AppModes.set(p, "com.code", AppModes.Mode(incognito = true, noCorrect = true))
        assertTrue(AppModes.get(p, "com.code").incognito)
        assertEquals(setOf("com.code"), AppModes.configured(p).keys)
        AppModes.set(p, "com.code", AppModes.Mode())
        assertTrue(AppModes.configured(p).isEmpty())
    }

    @Test fun recentAppsNewestFirstWithoutRepeats() {
        val p = FakePrefs()
        listOf("a", "b", "a", "c").forEach { AppModes.seen(p, it) }
        assertEquals(listOf("c", "a", "b"), AppModes.recent(p))
        repeat(AppModes.MAX_RECENT + 5) { AppModes.seen(p, "app$it") }
        assertEquals(AppModes.MAX_RECENT, AppModes.recent(p).size)
        AppModes.clear(p)
        assertTrue(AppModes.recent(p).isEmpty())
    }
}

/** What each kind of field gets. */
class FieldsTest {
    private val text = InputType.TYPE_CLASS_TEXT

    @Test fun namesAddressesAndFiltersAreNeverCorrected() {
        assertTrue(Fields.noAutoCorrect(text or InputType.TYPE_TEXT_VARIATION_PERSON_NAME))
        assertTrue(Fields.noAutoCorrect(text or InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS))
        assertTrue(Fields.noAutoCorrect(text or InputType.TYPE_TEXT_VARIATION_FILTER))
        assertTrue(Fields.noAutoCorrect(text or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS))
        assertFalse(Fields.noAutoCorrect(text or InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE))
        assertFalse(Fields.noAutoCorrect(text))
    }

    @Test fun kinds() {
        assertEquals(FieldKind.EMAIL, Fields.kind(text or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS))
        assertEquals(FieldKind.URL, Fields.kind(text or InputType.TYPE_TEXT_VARIATION_URI))
        assertEquals(FieldKind.TEXT, Fields.kind(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_TEXT_VARIATION_URI))
    }

    @Test fun theEnterKeyShowsTheFieldsAction() {
        assertEquals(R.drawable.ic_next, Fields.enterIcon(EditorInfo.IME_ACTION_NEXT, false))
        assertEquals(R.drawable.ic_done, Fields.enterIcon(EditorInfo.IME_ACTION_DONE, false))
        assertEquals(R.drawable.ic_search, Fields.enterIcon(EditorInfo.IME_ACTION_SEARCH, false))
        assertEquals(R.drawable.ic_enter, Fields.enterIcon(EditorInfo.IME_ACTION_DONE, true))
    }
}

/** The translation can't hang: every answer has a time limit, and a missing language is reported, not waited for. */
class TranslationNeverHangsTest {
    private val src = File("src/main/java/com/glass/keyboard/Support.kt").readText()

    @Test fun noWaitForWifiInsideATranslation() {
        // the old code waited on downloadModelIfNeeded(requireWifi) inside every translation: away from Wi-Fi it never answered
        val body = src.substringAfter("object Translate {").substringBefore("object Glass {")
        assertFalse(body.contains("downloadModelIfNeeded"))
        assertTrue(body.contains("TIMEOUT_MS"))
        assertTrue(Translate.TIMEOUT_MS in 3_000L..15_000L)
    }
}
