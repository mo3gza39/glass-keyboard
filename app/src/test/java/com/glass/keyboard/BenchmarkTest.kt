package com.glass.keyboard

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Speed and memory of the Arabic dictionary on this computer's JVM (a guide, not phone numbers):
 * ./gradlew testPublicReleaseUnitTest --tests '*BenchmarkTest*' -Pbench
 * Types every held-out sentence letter by letter, asking for completions at each letter and a correction and the
 * next-word predictions after each word, as the keyboard does.
 */
class BenchmarkTest {
    @Test fun arabic() {
        assumeTrue(System.getProperty("bench") != null)
        val sentences = File("../tools/lexicon/eval/heldout_ar.txt").readLines().filter { it.isNotBlank() }
        val rt = Runtime.getRuntime()
        fun used(): Long { repeat(3) { System.gc(); Thread.sleep(100) }; return rt.totalMemory() - rt.freeMemory() }
        val before = used()
        val t0 = System.nanoTime()
        val d = TestDicts.ar(Files.createTempDirectory("kb").toFile())
        val loadMs = (System.nanoTime() - t0) / 1e6
        val heapMb = (used() - before) / 1048576.0

        val times = ArrayList<Long>()
        fun timed(block: () -> Unit) { val s = System.nanoTime(); block(); times += System.nanoTime() - s }
        repeat(2) { round ->
            if (round == 1) times.clear()   // the first round warms the JIT up
            for (s in sentences) {
                val ws = s.split(' ').filter { it.isNotEmpty() }
                var prev: String? = null; var prev2: String? = null
                for (w in ws) {
                    for (k in 1..w.length) timed { d.candidates(w.substring(0, k), prev, 3, prev2) }
                    timed { d.correction(w, prev); d.spaceSplit(w) }
                    timed { d.predictions(w, 3, prev) }
                    prev2 = prev; prev = w
                }
            }
        }
        times.sort()
        fun p(q: Double) = times[((times.size - 1) * q).toInt()] / 1000.0
        println("BENCH ar: load ${"%.0f".format(loadMs)} ms, heap ${"%.1f".format(heapMb)} MB, " +
            "per call p50 ${"%.0f".format(p(0.5))} µs, p99 ${"%.0f".format(p(0.99))} µs, max ${"%.0f".format(p(1.0))} µs (${times.size} calls)")
    }
}
