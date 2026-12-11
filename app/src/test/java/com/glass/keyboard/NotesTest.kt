package com.glass.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The release notes are picked by the phone's language, and the APK's hash is read from the release text. */
class NotesTest {
    private val md = "<!--lang:en-->\n## Build 11\n- one\n\n<!--lang:ar-->\n## Build 11\n- واحد\n\n<!--lang:fr-->\n## Build 11\n- un\n\n---\n\n**Check**\n- cert: `${"a".repeat(64)}`\n- file: `${"b".repeat(64)}`\n"

    @Test fun picksTheLanguageOfThePhone() {
        assertTrue(Notes.forLang(md, "ar").contains("واحد"))
        assertTrue(Notes.forLang(md, "fr").contains("un"))
        assertFalse(Notes.forLang(md, "ar").contains("one"))
    }

    @Test fun fallsBackToEnglishThenToTheWholeText() {
        assertTrue(Notes.forLang(md, "de").contains("one"))
        assertEquals("## Old\n- text", Notes.forLang("## Old\n- text\n\n---\n\nfingerprints", "ar"))
    }

    @Test fun leavesTheFingerprintsOutOfTheNotes() {
        assertFalse(Notes.forLang(md, "en").contains("cert"))
    }

    @Test fun readsTheFilesHashNotTheKeys() {
        assertEquals("b".repeat(64), Notes.fileSha(md))
        assertEquals("", Notes.fileSha("no hashes here"))
    }

    @Test fun theRealNotesHaveAllFiveLanguages() {
        val real = java.io.File("../BUILD_NOTES.md").takeIf { it.exists() }?.readText() ?: java.io.File("BUILD_NOTES.md").readText()
        for (l in listOf("en", "ar", "fr", "es", "de")) assertTrue("$l missing", Regex("(?m)^<!--lang:$l-->$").containsMatchIn(real))
        assertTrue(Notes.forLang(real, "ar").any { it in '؀'..'ۿ' })
    }
}
