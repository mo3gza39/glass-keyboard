package com.glass.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextEditTest {
    @Test fun typingAndDeletingHappenAtTheCursor() {
        val e = TextEdit()
        e.insert("helo world")
        e.setCursor(3)           // hel|o world
        e.insert("l")            // hell|o world
        assertEquals("hello world", e.toString())
        assertEquals("hell", e.before())
        e.moveBy(1); e.deleteChar()   // hell| world
        assertEquals("hell world", e.toString())
        e.setCursor(e.length); e.deleteBefore(6)
        assertEquals("hell", e.toString()); assertEquals(4, e.cursor)
        e.setCursor(0); e.deleteChar()
        assertEquals("hell", e.toString())
    }

    @Test fun anEmojiIsOneCharacter() {
        val e = TextEdit()
        e.insert("a😀b")
        e.setCursor(2)  // inside the pair: moved after it
        assertEquals(3, e.cursor)
        e.deleteChar()
        assertEquals("ab", e.toString())
        e.setCursor(0); e.insert("😀"); e.moveBy(-1)
        assertEquals(0, e.cursor)
    }

    @Test fun replaceBeforeKeepsWhatComesAfter() {
        val e = TextEdit()
        e.insert("teh cat"); e.setCursor(3)
        e.replaceBefore(3, "the")
        assertEquals("the cat", e.toString()); assertEquals(3, e.cursor)
    }
}

class EmailSuggestTest {
    @Test fun ownAddressesFirstThenDomains() {
        val own = listOf("saeed@gmail.com")
        assertEquals(listOf("saeed@gmail.com"), EmailSuggest.build("", own))
        assertEquals(listOf("saeed@gmail.com", "@gmail.com", "@yahoo.com"), EmailSuggest.build("sa", own))
        assertEquals(listOf("@gmail.com"), EmailSuggest.build("ali@g", emptyList()))
        assertTrue(EmailSuggest.build("ali@gmail.com", emptyList()).isEmpty())
    }

    @Test fun savedListIsParsed() {
        assertEquals(listOf("a@b.com", "c@d.eg"), EmailSuggest.saved("a@b.com\nnot-mail, c@d.eg\na@b.com"))
    }
}

class SnippetsTest {
    @Test fun roundTripAndMatching() {
        val l = listOf(Snippets.Snippet(";sig", "Saeed\nGlass"), Snippets.Snippet(";addr", "Cairo"))
        val back = Snippets.parse(Snippets.encode(l))
        assertEquals(l, back)
        assertEquals("Saeed\nGlass", Snippets.find(back, ";sig")?.text)
        assertNull(Snippets.find(back, ";si"))
        assertEquals(listOf(";sig"), Snippets.matching(back, ";s").map { it.key })
        assertTrue(Snippets.matching(back, "s").isEmpty())   // a plain letter does not pull shortcuts up
    }

    @Test fun commands() {
        assertEquals(QuickCommands.Cmd.To("en"), QuickCommands.parse("/en"))
        assertEquals(QuickCommands.Cmd.Fix, QuickCommands.parse("/FIX"))
        assertNull(QuickCommands.parse("/x"))
        assertNull(QuickCommands.parse("/ja"))
        assertEquals("second line", QuickCommands.target("first\nsecond line  "))
        val fixed = QuickCommands.fixWords("teh cat, 2 dgos!", { it.isLetter() }) { w, _ -> mapOf("teh" to "the", "dgos" to "dogs")[w] }
        assertEquals("the cat, 2 dogs!", fixed)
    }
}

class ShapesTest {
    private val enter = Key(KT.ENTER)
    private fun letters(shape: String) = Layouts.build("fr", 0, false, false, enter, shape = shape).drop(1).take(3)
        .map { r -> r.keys.filter { it.type == KT.CHAR }.joinToString("") { it.label } }

    @Test fun azertyAndQwertz() {
        assertEquals(listOf("azertyuiop", "qsdfghjklm", "wxcvbn'"), letters("azerty"))
        assertEquals(listOf("qwertzuiop", "asdfghjkl", "yxcvbnm"), letters("qwertz"))
        assertEquals(listOf("qwertyuiop", "asdfghjkl", "zxcvbnm"), letters("qwerty"))
    }

    @Test fun accentsFollowTheLetterNotThePlace() {
        val e = Layouts.build("fr", 0, false, false, enter, shape = "azerty").flatMap { it.keys }.first { it.label == "e" }
        assertTrue("é" in e.alts)
    }
}
