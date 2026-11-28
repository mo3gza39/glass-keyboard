package com.glass.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DictionaryTest {
    private fun dict(lang: String): Dictionary {
        val dir = Files.createTempDirectory("kb").toFile()
        return Dictionary(lang, dir) { File("src/public/assets/dict_$lang.txt").inputStream() }.also { it.load() }
    }

    @Test fun english() {
        val d = dict("en")
        println("en th -> " + d.candidates("th", null))
        println("en helo -> " + d.correction("helo", null) + " im -> " + d.correction("im", null) + "  teh -> " + d.correction("teh", null) + "  dont -> " + d.correction("dont", null))
        assertEquals("I", d.correction("i", null))
        assertEquals("the", d.correction("teh", null))
        assertEquals("don't", d.correction("dont", null))
        assertNull(d.correction("hello", null))
        assertTrue(d.candidates("tom", null).isNotEmpty())
    }

    @Test fun arabic() {
        val d = dict("ar")
        println("ar ان -> " + d.candidates("ان", null))
        println("ar عام -> " + d.candidates("عام", null))
        println("ar correction انا -> " + d.correction("انا", null) + "  ازيك -> " + d.correction("ازيك", null) + "  مكتبه -> " + d.correction("مكتبه", null))
        println("ar typo كيفك->" + d.correction("كيفك", null) + "  ممكم -> " + d.correction("ممكم", null) + "  عاوزه -> " + d.correction("عاوزه", null) + "  الحمدلله -> " + d.correction("الحمدلله", null) + "  شكرل -> " + d.correction("شكرل", null) + "  مستشفي -> " + d.correction("مستشفي", null) + "  الى -> " + d.correction("الى", null) + "  هقولك -> " + d.correction("هقولك", null) + "  بيكتبوا -> " + d.correction("بيكتبوا", null) + "  الكتب -> " + d.correction("الكتب", null) + "  مدرسى -> " + d.correction("مرسة", null))
    }

    @Test fun learning() {
        val d = dict("en")
        d.learn("glassy", null, 2)
        assertNull(d.correction("glassy", null))
        d.learn("morning", "good"); d.learn("morning", "good")
        assertEquals("morning", d.predictions("good").first())
        println("fr ca -> " + dict("fr").candidates("ca", null) + "  es ma -> " + dict("es").candidates("man", null) + "  de schon -> " + dict("de").correction("schon", null) + "/" + dict("de").correction("fur", null))
    }
}

class SpatialTest {
    private fun dict(lang: String) = Dictionary(lang, java.nio.file.Files.createTempDirectory("kb").toFile()) {
        java.io.File("src/public/assets/dict_$lang.txt").inputStream()
    }.also { it.load() }

    private fun certain(c: String) = listOf(c to -0.05f)

    @Test fun arabicNeighbourKeys() {
        val d = dict("ar")
        val centred = listOf(certain("أ"), certain("ف"), listOf("ط" to -0.13f, "ك" to -2.1f), certain("ر"))
        val edge = listOf(certain("أ"), certain("ف"), listOf("ط" to -0.62f, "ك" to -0.78f), certain("ر"))
        println("أفطر centred tap -> " + d.spatialCorrection("أفطر", centred, null))
        println("أفطر edge tap -> " + d.spatialCorrection("أفطر", edge, null))
        assertEquals("أفكر", d.spatialCorrection("أفطر", edge, null))
        assertNull(d.spatialCorrection("أفطر", centred, null))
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
