package com.glass.keyboard

import com.glass.keyboard.lex.LexBuilder
import com.glass.keyboard.lex.LexPack
import com.glass.keyboard.lex.LexReader
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer

class LexFormatTest {
    private fun small(): ByteArray = LexBuilder("ar")
        .word("في", 250).word("أنا", 240).word("انا", 230).word("النهاردة", 174).word("ساعة", 150).word("شطرا", 75).word("شكرا", 210)
        .word("كلمةنادرة", 40, tier = 1)
        .pair("^", "أنا", 12).pair("انا", "النهاردة", 9).pair("أنا", "في", 4).triple("انا", "النهاردة", "في", 7)
        .build()

    @Test fun packedFileUnpacksToTheSameBytes() {
        val bytes = small()
        val f = File.createTempFile("lex", ".bin")
        LexPack.unpack(LexPack.pack(bytes).inputStream(), f)
        assertArrayEquals(bytes, f.readBytes())
    }

    @Test fun readsWhatWasWritten() {
        val r = LexReader(ByteBuffer.wrap(small()))
        assertEquals(8, r.size)
        assertEquals("في", r.word(0))                    // most common first
        assertEquals(1, r.tier(r.exact("كلمةنادرة")))
        val u = r.find("انا")                             // أنا and انا share a normal form, the common one first
        assertTrue(u >= 0)
        assertEquals(listOf("أنا", "انا"), r.group(u).map { r.word(it) })
        assertEquals(-1, r.find("انت"))
        assertEquals(-1, r.find("xyz"))                  // letters the list doesn't have
        val next = ArrayList<String>(); r.pairs(u) { i, _ -> next += r.word(i) }
        assertEquals(listOf("النهاردة", "في"), next)       // strongest first, both spellings of the context merged
        val start = ArrayList<String>(); r.pairs(-1) { i, _ -> start += r.word(i) }
        assertEquals(listOf("أنا"), start)
        val after2 = ArrayList<Int>(); r.triples(u, r.find("النهارده")) { _, v -> after2 += v }
        assertEquals(listOf(7), after2)
        val (lo, hi) = r.prefixRange("ش").let { it[0] to it[1] }
        assertEquals(setOf("شطرا", "شكرا"), (lo until hi).map { r.norm(it) }.toSet())
    }

    @Test fun headerGivesTheWordCount() {
        assertEquals(8, LexReader.wordCount(LexPack.pack(small()).inputStream()))
    }
}

class RareTierTest {
    private val d = TestDicts.dict("ar")

    @Test fun rareWordsAreKnownButNeverOffered() {
        // ياريت-like Egyptian words and rare ones are both known (no underline); a rare word is never a suggestion or a correction
        assertTrue(d.looksRight("مشعارف"))
        assertFalse(d.candidates("مشعا", null, 3).contains("مشعارف"))
    }
}

class EgyptianWordsTest {
    private val d = TestDicts.dict("ar", seed = true)

    @Test fun commonEgyptianWordsAreNotSplitOnSpace() {
        // the bug: a word with attached prefixes/suffixes was cut in two when space was pressed
        for (w in listOf("النهاردة", "ياريت", "وهيتصلح", "هيتصلحوا", "متزعلوش", "بيكلموني", "متزعلش", "هبعتهولك", "مبيردش", "وبعدين"))
            assertFalse(w, d.spaceSplit(w)?.auto == true)
    }

    @Test fun egyptianFormsLookRight() {
        for (w in listOf("هيتصلحوا", "متزعلوش", "بيكلموني", "هبعتهولك", "مبيردش", "ومتقولش")) {
            assertTrue(w, d.looksRight(w))
            assertNull(w, d.correction(w, null))
        }
    }
}
