package com.glass.keyboard

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * How good the Arabic dictionary is on the held-out chat sentences (tools/lexicon/eval, never used to build it):
 * ./gradlew testPublicReleaseUnitTest --tests '*PredictionQualityTest*' -Pbench
 *
 * - next word: the typed word is among the 3 predictions after the words before it (and first; none shown at all)
 * - completion: letters typed before the word shows among the 3 suggestions
 * - wrongly changed: a correctly typed word that correction() or an automatic split would change
 * - underlined: a correctly typed word the spell checker would mark
 * - typos fixed: one letter replaced by its neighbour key, then corrected back to the word
 */
class PredictionQualityTest {
    private val rows = listOf("ضصثقفغعهخحج", "شسيبلاتنمكط", "ذءؤرىةوزظد")
    private fun neighbours(c: Char): List<Char> = rows.flatMap { r -> val i = r.indexOf(c); if (i < 0) emptyList() else listOfNotNull(r.getOrNull(i - 1), r.getOrNull(i + 1)) }

    @Test fun arabic() {
        assumeTrue(System.getProperty("bench") != null)
        val d = TestDicts.ar(java.nio.file.Files.createTempDirectory("kb").toFile())
        val word = Regex("[\\u0621-\\u063A\\u0641-\\u064A]+")
        val sentences = File("../tools/lexicon/eval/heldout_ar.txt").readLines().map { l -> word.findAll(l).map { it.value }.toList() }.filter { it.isNotEmpty() }
        var n = 0; var top3 = 0; var top1 = 0; var none = 0; var starts = 0; var startHit = 0
        var typed = 0L; var letters = 0L
        var changed = 0; var split = 0; var underlined = 0; var unknown = 0
        val changedEx = LinkedHashSet<String>(); val splitEx = LinkedHashSet<String>()
        var typos = 0; var fixed = 0; var wrongFix = 0
        val rnd = java.util.Random(7)
        for (ws in sentences) for ((i, w) in ws.withIndex()) {
            val prev = ws.getOrNull(i - 1); val prev2 = ws.getOrNull(i - 2)
            n++
            val p = d.predictions(prev, 3, prev2).map { d.norm(it) }
            if (p.isEmpty()) none++
            if (d.norm(w) in p) top3++
            if (p.firstOrNull() == d.norm(w)) top1++
            if (i == 0) { starts++; if (d.norm(w) in p) startHit++ }
            // letters until the word is offered (all of them when it never is)
            var k = 1
            while (k < w.length && d.candidates(w.substring(0, k), prev, 3, prev2).none { d.norm(it) == d.norm(w) }) k++
            typed += k; letters += w.length
            val c = d.correction(w, prev)
            if (c != null && d.norm(c) != d.norm(w)) { changed++; if (changedEx.size < 25) changedEx += "$w→$c" }
            val s = d.spaceSplit(w)
            if (s != null && s.auto) { split++; if (splitEx.size < 25) splitEx += "$w→${s.text}" }
            if (!d.looksRight(w)) underlined++
            if (!d.knows(w)) unknown++
            // a neighbour-key typo in a word of 4+ letters
            if (w.length >= 4) {
                val at = 1 + rnd.nextInt(w.length - 1)
                val nb = neighbours(w[at])
                if (nb.isNotEmpty()) {
                    val t = w.substring(0, at) + nb[rnd.nextInt(nb.size)] + w.substring(at + 1)
                    if (!d.knows(t)) {
                        typos++
                        val c2 = d.correction(t, prev)
                        if (c2 != null) { if (d.norm(c2) == d.norm(w)) fixed++ else wrongFix++ }
                    }
                }
            }
        }
        fun pc(a: Int, b: Int) = "%.1f%%".format(100.0 * a / b)
        println("QUALITY ar ($n words, ${sentences.size} sentences)")
        println("QUALITY next word top-3 ${pc(top3, n)}, first ${pc(top1, n)}, none ${pc(none, n)}, sentence start top-3 ${pc(startHit, starts)}")
        println("QUALITY completion: letters typed ${"%.1f%%".format(100.0 * typed / letters)} of the word")
        println("QUALITY unknown ${pc(unknown, n)}, underlined ${pc(underlined, n)}, wrongly corrected ${pc(changed, n)}, auto-split ${pc(split, n)}")
        println("QUALITY neighbour-key typos fixed ${pc(fixed, typos)}, changed to another word ${pc(wrongFix, typos)} ($typos typos)")
        // words of the training sentences the list doesn't have: real Egyptian words, so none should be changed
        val extra = File("../tools/lexicon/corpus/train_ar.txt").readLines().flatMap { l -> word.findAll(l).map { it.value }.toList() }
            .filter { it.length >= 3 && !d.knows(it) }.distinct()
        val bad = extra.filter { w -> d.correction(w, null)?.let { d.norm(it) != d.norm(w) } == true }
        println("QUALITY unlisted real words changed ${pc(bad.size, extra.size)} (${extra.size} words): ${bad.take(30).joinToString(" ") { "$it→${d.correction(it, null)}" }}")
        println("QUALITY corrected: ${changedEx.joinToString(" ")}")
        println("QUALITY split: ${splitEx.joinToString(" ")}")
    }
}
