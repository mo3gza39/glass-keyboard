package com.glass.keyboard

import com.glass.keyboard.lex.LexPack
import com.glass.keyboard.lex.LexReader
import java.io.File
import java.nio.file.Files

/** The shipped word lists for the plain JVM tests: the files the build generated (the test task passes their folder), unpacked as on a phone. */
object TestDicts {
    private val dir = File(System.getProperty("lexDir") ?: "build/generated/assets/genLexPublic")
    private val open = HashMap<String, LexReader>()

    @Synchronized fun lex(lang: String): LexSource {
        val r = open.getOrPut(lang) {
            val f = File.createTempFile("lex_$lang", ".bin").apply { deleteOnExit() }
            File(dir, "lex_$lang.pack").inputStream().buffered().use { LexPack.unpack(it, f) }
            LexReader.map(f)
        }
        return LexSource { r }
    }

    private fun seedFile(lang: String) = File("src/main/assets/seed_$lang.tsv")

    /** [lang]'s dictionary as the keyboard loads it, learning into [dir] (a new folder by default); [seed]: the hand-picked pairs, or none. */
    fun dict(lang: String, dir: File = Files.createTempDirectory("kb").toFile(), seed: Boolean = false, loaded: Boolean = true): Dictionary =
        Dictionary(lang, dir, { if (seed && seedFile(lang).exists()) seedFile(lang).inputStream() else null }, lex(lang)).also { if (loaded) it.load() }

    fun ar(dir: File): Dictionary = dict("ar", dir, seed = true)
}
