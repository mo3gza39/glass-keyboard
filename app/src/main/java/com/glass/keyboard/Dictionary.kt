package com.glass.keyboard

import android.content.Context
import com.glass.keyboard.lex.LexReader
import com.glass.keyboard.lex.Norm
import java.io.File

/** Opens a language's prebuilt word list ([LexReader]); called once, on the loading thread. */
fun interface LexSource { fun open(): LexReader }

/**
 * Lens, the prediction engine.
 *
 * Word list for one language (frequency 1..250, from public subtitle and web word counts), prebuilt at build time and
 * mapped into memory ([LexReader]), with the shipped word pairs and triples; plus what the keyboard learns while typing:
 * word counts and which word follows which.
 *
 * The list has two tiers. Tier 0: words to suggest and to correct to. Tier 1: rare words that are only known, so they
 * are never underlined, corrected or split, but never offered either (a rare misspelling in the sources must not stop a
 * typo one letter away from being fixed).
 */
class Dictionary(
    val lang: String, private val dir: File,
    /** Hand-picked word pairs and triples (prev, next, count per line), ahead of the big shipped ones. */
    private val seed: () -> java.io.InputStream? = { null },
    private val source: LexSource
) {
    constructor(ctx: Context, lang: String) : this(lang, ctx.filesDir,
        { try { ctx.assets.open("seed_$lang.tsv") } catch (e: java.io.IOException) { null } }, LexSource { LexFiles.open(ctx, lang) })

    @Volatile private var lexOrNull: LexReader? = null
    /**
     * The word list; an empty one until [load] has mapped the real one. (The keyboard asks for words as soon as a language
     * is switched to, before its list has loaded: with no list at all that crashed the keyboard.)
     */
    private val lex: LexReader get() = lexOrNull ?: EMPTY_LEX
    /** Index of the most common word that is [w] up to case, or null. */
    private fun exactIdx(w: String): Int? = lex.exact(lowKey(w)).takeIf { it >= 0 }
    private fun lowKey(w: String) = String(CharArray(w.length) { Character.toLowerCase(w[it]) })
    /** The words whose normal form is [n], most common first, or null. */
    private fun group(n: String): IntArray? = lex.find(n).let { if (it < 0) null else lex.group(it) }
    private fun known(n: String) = lex.find(n) >= 0
    private fun word(i: Int) = lex.word(i)
    private fun core(i: Int) = lex.tier(i) == 0
    /**
     * Words the user typed, with counts. Read by the spell checker on its own threads while the keyboard writes it, so it
     * is a concurrent map (a plain HashMap there could be read in the middle of a change). Capped at [MAX_LEARNED].
     */
    private val learned = java.util.concurrent.ConcurrentHashMap<String, Int>()
    /** The hand-picked pairs and the user's own: context (normal form) -> next word as typed -> count. */
    private val bigram = HashMap<String, HashMap<String, Int>>()
    /** Two words of context: "see you" → soon. Key is "first second". */
    private val trigram = HashMap<String, HashMap<String, Int>>()
    /** Only pairs the user actually typed (separate from shipped seed counts, so personal habits outrank generic seeds). */
    private val userBigram = HashMap<String, HashMap<String, Int>>()
    private val userTrigram = HashMap<String, HashMap<String, Int>>()
    /** Session recency for learned words and pairs (monotonically increasing sequence numbers, O(1) lookup). */
    private val recentAt = HashMap<String, Int>()
    private val pairAt = HashMap<String, Int>()
    private var recentSeq = 0
    private var pairSeq = 0
    /**
     * Pairs the user made or changed, newest last ("context" + SEP + "word"). Only these are written to the files: the
     * hand-picked pairs live in the same maps, and saving "the biggest contexts" let them push the user's own pairs out.
     */
    private val ubi = LinkedHashSet<String>()
    private val uti = LinkedHashSet<String>()
    private fun touch(set: LinkedHashSet<String>, key: String, limit: Int) { set.remove(key); set.add(key); if (set.size > limit) set.remove(set.first()) }
    private val alphabet = Layouts.alphabet(lang)
    /** Context key: case, accents and Arabic spelling variants don't split what was learned ("The" = "the", "ان" = "إن"). */
    /** A few hundred recent ones: [k3] asks for two different words in a row, which kept evicting a one-slot cache. */
    private val nkCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private fun nk(s: String): String {
        nkCache[s]?.let { return it }
        return norm(s).also { if (nkCache.size > 512) nkCache.clear(); nkCache[s] = it }
    }
    /** Normalized form of each learned word: normalizing all of them on every key press was a cost that grew with use. */
    private val lnorm = HashMap<String, String>()
    private fun ln(w: String): String = lnorm.getOrPut(w) { norm(w) }
    private fun k3(prev2: String, prev: String) = nk(prev2) + " " + nk(prev)
    /** The "word" before the first word of a sentence. */
    private val START = "^"
    /** Words of the hand-picked pairs in normalized form; they count as common even if the word list ranks them low. */
    private val seedWords = HashSet<String>()
    /** The hand-picked sentence starts and their counts, to tell them from how often the user really started with a word. */
    private val seedStarts = HashMap<String, Int>()
    /** Hand-picked and learned pairs with both sides normalized: "how" -> {"are": 7}. */
    private val bigramN = HashMap<String, HashMap<String, Int>>()
    /** Words (normal form) the user asked to forget: the shipped pairs leave them out until the keyboard restarts. */
    private val forgotten = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())
    /** Top words for prefixes the file has none for (longer ones that still match thousands of words). */
    private val prefixTop = java.util.concurrent.ConcurrentHashMap<String, IntArray>()
    /** True while [bigram], [trigram], [learned] are complete (they are filled on a background thread before the word list). */
    @Volatile private var userReady = false
    @Volatile var ready = false; private set
    private var seenEpoch = epoch
    private var dirty = 0
    /** Bumped whenever the pairs change, so the per-context tables built from them ([follow]) are built again. */
    @Volatile private var pairsGen = 0

    private val learnedFile get() = File(dir, "learned_$lang.tsv")
    private val bigramFile get() = File(dir, "bigram_$lang.tsv")
    private val trigramFile get() = File(dir, "trigram_$lang.tsv")
    private val hiddenFile get() = File(dir, "hidden_$lang.txt")

    /**
     * Words you removed from the suggestions (a long press on one): never suggested, predicted or written by auto-correct
     * again. Typed by hand they are left as they are. Lower-cased.
     */
    private val hidden: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** Swear words and slurs are never offered (suggested, predicted, or put in by auto-correct) unless you use them yourself. */
    @Volatile var blockOffensive = false

    /** Whether [w] may be offered: not removed by you, and not an offensive word you haven't used yourself. */
    fun shows(w: String): Boolean {
        if (hidden.isNotEmpty() && w.split(' ').any { it.lowercase() in hidden }) return false
        if (blockOffensive && w.split(' ').any { Offensive.has(lang, it) && (learned[it] ?: 0) < 2 }) return false
        return true
    }

    /** Removes [word] from the suggestions for good (and forgets it, if it was learned). */
    fun hide(word: String) {
        val w = word.trim().lowercase()
        if (w.isEmpty() || !safe(w)) return
        hidden += w
        if (learned.containsKey(word)) forget(word)
        learned.keys.filter { it.lowercase() == w }.forEach { forget(it) }
        saveHidden()
    }

    /** Lets a removed word be suggested again. */
    fun unhide(word: String) { if (hidden.remove(word.lowercase())) saveHidden() }

    /** The words you removed from the suggestions, A to Z. */
    fun hiddenWords(): List<String> { sync(); return hidden.sorted() }

    private fun saveHidden() {
        val text = hidden.sorted().joinToString("\n")
        val gen = fileGen
        Background.run(io) { synchronized(fileLock) { if (gen == fileGen) runCatching { writeAtomic(hiddenFile, text) } } }
    }

    fun load() {
        loadUser()   // pairs and learned words first: next-word suggestions work while the word list is being opened
        lexOrNull = source.open()
        ready = true
    }

    /** The part that changes while the keyboard runs: shipped word pairs, then what the user learned. */
    private fun loadUser() {
        userReady = false
        learned.clear(); lnorm.clear(); bigram.clear(); trigram.clear(); userBigram.clear(); userTrigram.clear(); recentAt.clear(); pairAt.clear(); recentSeq = 0; pairSeq = 0; seedWords.clear(); seedStarts.clear(); bigramN.clear(); ubi.clear(); uti.clear(); dirty = 0
        hidden.clear()
        runCatching { if (hiddenFile.exists()) hiddenFile.forEachLine { l -> l.trim().takeIf { it.isNotEmpty() }?.let { hidden += it } } }
        forgotten.clear(); pairsGen++
        runCatching {
            seed()?.bufferedReader()?.useLines { lines -> lines.forEach { l ->
                val p = l.split('\t')
                if (p.size == 3) {
                    val c = p[2].toIntOrNull() ?: 1
                    bigram.getOrPut(nk(p[0])) { HashMap() }.merge(p[1], c) { a, b -> maxOf(a, b) }
                    val a0 = norm(p[0]); val b0 = norm(p[1])
                    bigramN.getOrPut(a0) { HashMap() }.merge(b0, c) { a, b -> maxOf(a, b) }
                    if (a0 != "^") seedWords += a0 else seedStarts[p[1]] = c
                    seedWords += b0
                }
                else if (p.size == 4) trigram.getOrPut(k3(p[0], p[1])) { HashMap() }.merge(p[2], p[3].toIntOrNull() ?: 1) { a, b -> maxOf(a, b) }
            } }
        }
        runCatching {
            if (learnedFile.exists()) learnedFile.forEachLine { l ->
                val p = l.split('\t'); if (p.size == 2) learned[p[0]] = p[1].toIntOrNull() ?: 1
            }
            if (learned.size > MAX_LEARNED) trimLearned()   // a file saved before the cap, or a big import
            if (bigramFile.exists()) bigramFile.forEachLine { l ->
                val p = l.split('\t')
                if (p.size == 3) {
                    val c = p[2].toIntOrNull() ?: 1
                    val k = nk(p[0])
                    bigram.getOrPut(k) { HashMap() }[p[1]] = c
                    userBigram.getOrPut(k) { HashMap() }[p[1]] = c
                    ubi += k + SEP + p[1]
                    pairAt[k + SEP + p[1]] = ++pairSeq
                    bigramN.getOrPut(norm(p[0])) { HashMap() }.merge(norm(p[1]), c) { a, b -> maxOf(a, b) }
                }
            }
            if (trigramFile.exists()) trigramFile.forEachLine { l ->
                val p = l.split('\t')
                if (p.size == 3) {
                    val k = p[0].split(' ').joinToString(" ") { nk(it) }
                    val c = p[2].toIntOrNull() ?: 1
                    trigram.getOrPut(k) { HashMap() }[p[1]] = c
                    userTrigram.getOrPut(k) { HashMap() }[p[1]] = c
                    uti += k + SEP + p[1]
                    pairAt["3" + SEP + k + SEP + p[1]] = ++pairSeq
                }
            }
        }
        pairsGen++
        userReady = true
    }

    private fun sync() { if (ready && seenEpoch != epoch) { seenEpoch = epoch; loadUser() } }

    companion object {
        /** A list with no words, used until the real one is loaded. */
        private val EMPTY_LEX by lazy { LexReader(java.nio.ByteBuffer.wrap(com.glass.keyboard.lex.LexBuilder("en").build())) }
        /** Bumped when the learned files change behind a running keyboard (import, clear), so it reloads them. */
        @Volatile private var epoch = 0
        /** Everything that touches the learned files holds this, so a save that was already running can't write after a clear or an import. */
        private val fileLock = Any()
        /** Bumped by every clear / import: a background save that was prepared before it is dropped instead of bringing the old data back. */
        /** Changed only under [fileLock]; read without it, so the keyboard never waits for a write in progress. */
        @Volatile private var fileGen = 0
        private const val SEP = '\u0001'
        /** At most this many learned words: the least used ones go first. Without a cap every key press got slower with use. */
        const val MAX_LEARNED = 20_000
        /** One writer for every language: saves are written in the order they were made, an older one never lands last. */
        private val io = Background.serial()
        /** A real word this short is never changed by where the taps landed. */
        private const val REAL_SHORT = 3
        /** ... when it is at least this common: "thw" is in the list too, near its end. */
        private const val SHORT_FREQ = 100
        /** How far from the edge between two keys (in log-likelihood) a tap may be and still change a real word. */
        private const val EDGE = 0.6
        /** How common the word inside an affixed word must be (1..250), and its fewest letters, for [arabicParts]. */
        private const val PARTS_FREQ = 130
        private const val PARTS_LEN = 3
        fun reloadAll() { synchronized(fileLock) { fileGen++ }; epoch++ }

        /** For writing the learned files from outside (import): saves prepared before it are dropped, none can land in the middle. */
        fun <T> withFiles(block: () -> T): T = synchronized(fileLock) { fileGen++; block() }
    }

    fun norm(s: String): String = Norm.of(lang, s)

    /**
     * What follows one context, from the shipped pairs (or triples) and the hand-picked and learned ones, by the normal
     * form of the next word: a pair learned as "انا" also helps "أنا". Built once per context and kept while the pairs
     * don't change.
     */
    private class Follow(val gen: Int) {
        /** Normal form (its number in the word list) -> strength. */
        val byU = HashMap<Int, Int>()
        /** Next words that are not in the word list, by normal form. */
        val other = HashMap<String, Int>()
        fun put(u: Int, c: Int) { if ((byU[u] ?: 0) < c) byU[u] = c }
    }
    private val follows = java.util.concurrent.ConcurrentHashMap<String, Follow>()
    private val noFollow = Follow(-1)

    private fun followOf(key: String, build: (Follow) -> Unit): Follow {
        val g = pairsGen
        follows[key]?.let { if (it.gen == g) return it }
        if (follows.size > 64) follows.clear()
        return Follow(g).also { build(it); follows[key] = it }
    }
    private fun addMap(f: Follow, m: Map<String, Int>?, normalized: Boolean) {
        m?.forEach { (w, c) ->
            val n = if (normalized) w else nk(w)
            val u = lex.find(n)
            if (u >= 0) f.put(u, c) else if ((f.other[n] ?: 0) < c) f.other[n] = c
        }
    }
    /** What follows [prev] (null: the start of a sentence). */
    private fun follow(prev: String?): Follow {
        if (!ready) return noFollow
        val k = if (prev == null) START else nk(prev)
        return followOf("2$k") { f ->
            addMap(f, bigramN[k], true)
            val u0 = if (prev == null) -1 else lex.find(k)
            if (k !in forgotten && (prev == null || u0 >= 0)) { val fu = forgottenU(); lex.pairs(u0) { i, v -> val u = lex.normOf(i); if (u !in fu) f.put(u, v) } }
        }
    }
    private fun follow(prev2: String, prev: String): Follow {
        if (!ready) return noFollow
        val k = k3(prev2, prev)
        return followOf("3$k") { f ->
            addMap(f, trigram[k], false)
            val a = nk(prev2); val b = nk(prev)
            if (a !in forgotten && b !in forgotten) {
                val u1 = lex.find(a); val u2 = lex.find(b)
                val fu = forgottenU()
                if (u1 >= 0 && u2 >= 0) lex.triples(u1, u2) { i, v -> val u = lex.normOf(i); if (u !in fu) f.put(u, v) }
            }
        }
    }
    private fun forgottenU(): Set<Int> = if (forgotten.isEmpty()) emptySet() else forgotten.mapNotNull { lex.find(it).takeIf { u -> u >= 0 } }.toSet()
    private fun Follow.of(word: String, idx: Int): Int =
        if (idx >= 0) byU[lex.normOf(idx)] ?: 0 else { val n = nk(word); other[n] ?: lex.find(n).let { if (it >= 0) byU[it] ?: 0 else 0 } }

    private fun recentBonus(word: String): Int {
        val at = recentAt[word] ?: return 0
        val age = recentSeq - at
        return if (age in 0..120) (60.0 * Math.exp(-age / 28.0)).toInt() else 0
    }

    private fun pairRecency(key: String, scale: Double): Int {
        val at = pairAt[key] ?: return 0
        val age = pairSeq - at
        return if (age in 0..200) (scale * Math.exp(-age / 25.0)).toInt() else 0
    }

    private fun score(word: String, idx: Int, prev: String?, prev2: String? = null): Int {
        var s = if (idx >= 0) lex.freq(idx) else 120
        val l = learned[word] ?: 0
        if (l > 0 && !once(word)) {
            s += minOf(65 + l * 18, 210)
            s += recentBonus(word)
        } else if (l > 0) {
            s += 20
        }
        if (prev != null) {
            follow(prev).of(word, idx).let { if (it > 0) s += 80 + minOf(it * 15, 120) }
            val ub = userBigram[nk(prev)]?.get(word) ?: 0
            if (ub > 0 && !once(word)) s += if (ub == 1) 35 else 65 + minOf(ub * 18, 130)
        }
        if (prev != null && prev2 != null) {
            follow(prev2, prev).of(word, idx).let { if (it > 0) s += 60 + minOf(it * 12, 100) }
            val ut = userTrigram[k3(prev2, prev)]?.get(word) ?: 0
            if (ut > 0 && !once(word)) s += 90 + minOf(ut * 25, 160)
        }
        return s
    }

    /**
     * Typed only once and not one of the common listed words: it may be a slip, so it isn't offered yet. The second time it
     * is (a word picked from the strip as typed, or put back after a correction, counts as two).
     */
    private fun once(w: String) = learned[w] == 1 && w !in seedWords && norm(w) !in seedWords && exactIdx(w).let { it == null || !core(it) }

    private fun prefixExists(p: String): Boolean { val u = lex.lowerBound(p); return u < lex.normCount && lex.startsWith(u, p) }

    private fun lm(word: String, idx: Int, prev: String?) = score(word, idx, prev) / 30.0

    // The beam after each letter of the word being typed. The next key press adds one letter, so only that step is computed.
    private var beamTaps: List<List<Pair<String, Float>>> = emptyList()
    private var beamSteps: List<List<Pair<String, Double>>> = emptyList()
    private var beamWidth = 0

    /** Best prefixes (with log-probabilities) for [taps], or null when no word starts like any of them. Reuses the steps shared with the last call. */
    private fun beamFor(taps: List<List<Pair<String, Float>>>, beam: Int): List<Pair<String, Double>>? {
        var same = 0
        if (beam == beamWidth) while (same < taps.size && same < beamTaps.size && taps[same] == beamTaps[same]) same++
        val steps = ArrayList<List<Pair<String, Double>>>(taps.size)
        for (i in 0 until same) steps += beamSteps[i]
        var cur: List<Pair<String, Double>> = if (same == 0) listOf("" to 0.0) else steps[same - 1]
        for (i in same until taps.size) {
            val next = HashMap<String, Double>()
            for ((p, s) in cur) for ((c, lp) in taps[i]) {
                val np = p + norm(c)
                val ns = s + lp
                if ((next[np] ?: Double.NEGATIVE_INFINITY) < ns && prefixExists(np)) next[np] = ns
            }
            if (next.isEmpty()) return null
            cur = next.entries.sortedByDescending { it.value }.take(beam).map { it.key to it.value }
            steps += cur
        }
        beamTaps = taps.toList(); beamSteps = steps; beamWidth = beam
        return cur
    }

    /**
     * Touch-aware decoding: given where each letter tap landed (nearby letters with log-probabilities),
     * find the dictionary words of the same length that best explain the taps, weighted by how common they are.
     */
    fun spatial(taps: List<List<Pair<String, Float>>>, prev: String?, beam: Int = 48): List<Pair<String, Double>> {
        sync()
        if (!ready || taps.isEmpty() || taps.size > 20) return emptyList()
        val cur = beamFor(taps, beam) ?: return emptyList()
        val out = HashMap<String, Double>()
        for ((n, s) in cur) group(n)?.let { ids ->
            val best = ids.filter { core(it) }.maxByOrNull { score(word(it), it, prev) } ?: return@let
            val w = word(best)
            out[w] = s + lm(w, best, prev)
        }
        // learned words not in the word list
        for ((w, c) in learned) {
            if (c < 2 || w.length != taps.size || exactIdx(w) != null) continue
            var s = 0.0; var ok = true
            for (i in w.indices) {
                val o = taps[i].firstOrNull { norm(it.first) == norm(w[i].toString()) }
                if (o == null) { ok = false; break }
                s += o.second
            }
            if (ok) out[w] = s + lm(w, -1, prev)
        }
        return out.entries.filter { shows(it.key) }.sortedByDescending { it.value }.take(5).map { it.key to it.value }
    }

    /** Spatial auto-correction: a different word only when it explains the taps clearly better than what was typed. */
    fun spatialCorrection(typed: String, taps: List<List<Pair<String, Float>>>, prev: String?): String? {
        if ((learned[typed] ?: 0) >= 2 || typed.length < 2 || taps.size != typed.length) return null
        val res = spatial(taps, prev)
        if (res.isEmpty()) return null
        val idx = exactIdx(typed)
        var own = 0.0
        for (i in typed.indices) own += taps[i].firstOrNull { norm(it.first) == norm(typed[i].toString()) }?.second?.toDouble() ?: -4.5
        own += if (idx != null) maxOf(lm(typed, idx, prev), lm(word(idx), idx, prev)) else if (lang == "ar" && arabicParts(norm(typed))) 2.6 else 1.2
        val (best, bs) = res[0]
        if (norm(best) == norm(typed) || !onTheKeys(typed, best, taps)) return null
        val real = idx != null || (lang == "ar" && arabicParts(norm(typed)))
        // a real word is only changed when the finger was on the edge between two keys, never when it was clearly on its
        // own key, and a very short common one not at all: most of its neighbours are words too
        val short = typed.length <= REAL_SHORT && (idx == null || lex.freq(idx) >= SHORT_FREQ)
        if (real && (short || touchGap(typed, best, taps) > EDGE)) return null
        return if (bs - own > (if (real) 3.0 else 0.4)) matchCase(typed, best) else null
    }

    /** True when every letter of [w] that differs from [typed] is itself a key near the tap (ة near ى doesn't make it ه: دى is not ده). */
    private fun onTheKeys(typed: String, w: String, taps: List<List<Pair<String, Float>>>): Boolean {
        if (w.length != typed.length) return true
        for (i in w.indices) {
            val c = Character.toLowerCase(w[i]); val n = norm(c.toString())
            if (n == norm(typed[i].toString())) continue
            // accents (Latin) and the alef forms are typed with the plain key; ه/ة and ي/ى are different keys far apart
            val plain = lang != "ar" || c in "اأإآ"
            if (taps[i].none { if (plain) norm(it.first) == n else it.first == c.toString() }) return false
        }
        return true
    }

    /** How much likelier the tapped keys are than the keys of [w], at the letter where they differ most (0 = right on the edge). */
    private fun touchGap(typed: String, w: String, taps: List<List<Pair<String, Float>>>): Double {
        if (w.length != typed.length) return 99.0
        fun at(i: Int, c: Char): Float { val n = norm(c.toString()); return taps[i].filter { norm(it.first) == n }.maxOfOrNull { it.second } ?: -9f }
        return w.indices.maxOf { (at(it, typed[it]) - at(it, w[it])).toDouble() }
    }

    private val normAlphabet by lazy { alphabet.map { norm(it.toString()) }.filter { it.length == 1 }.toSet() }

    /** Adjacent keys on the standard layout for [lang], used to prioritize real neighbor-key typos even without touch coordinates. */
    private val keyNeighbors: Map<Char, Set<Char>> by lazy {
        val rows = if (lang == "ar") listOf("ضصثقفغعهخحج", "شسيبلاتنمكط", "ذءؤرىةوزظد")
        else listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
        val m = HashMap<Char, MutableSet<Char>>()
        for (r in rows.indices) {
            val row = rows[r]
            for (c in row.indices) {
                val ch = norm(row[c].toString()).firstOrNull() ?: continue
                val set = m.getOrPut(ch) { HashSet() }
                for (dr in -1..1) {
                    val nr = r + dr
                    if (nr !in rows.indices) continue
                    for (dc in -1..1) {
                        if (dr == 0 && dc == 0) continue
                        val nc = c + dc
                        if (nc in rows[nr].indices) {
                            norm(rows[nr][nc].toString()).firstOrNull()?.let { if (it != ch) set += it }
                        }
                    }
                }
            }
        }
        m
    }

    /** True when [a] and [b] (same length) differ by one neighbor-key substitution or one adjacent letter transposition. */
    private fun isNeighborOrSwap(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var d1 = -1; var d2 = -1
        for (i in a.indices) {
            if (a[i] != b[i]) {
                if (d1 < 0) d1 = i else if (d2 < 0) d2 = i else return false
            }
        }
        if (d1 < 0) return false
        if (d2 < 0) return keyNeighbors[a[d1]]?.contains(b[d1]) == true
        return d2 == d1 + 1 && a[d1] == b[d2] && a[d2] == b[d1]
    }

    /** Variants of [p] with repeated consecutive letters reduced (e.g. عاييز → عايز, مظبوووط → مظبوط, اللله → الله). */
    private fun collapseRepeats(p: String): List<String> {
        var hasRun = false
        for (i in 1 until p.length) if (p[i] == p[i - 1]) { hasRun = true; break }
        if (!hasRun) return emptyList()
        val out = LinkedHashSet<String>()
        // 1. Full collapse of every run to a single character
        val sb = StringBuilder(p.length)
        for (i in p.indices) if (i == 0 || p[i] != p[i - 1]) sb.append(p[i])
        if (sb.length >= 2 && sb.toString() != p) out += sb.toString()
        // 2. Collapse runs of 3+ down to 2 (preserves valid double letters like الله / hello)
        val sb2 = StringBuilder(p.length)
        var run = 0
        for (i in p.indices) {
            run = if (i > 0 && p[i] == p[i - 1]) run + 1 else 1
            if (run <= 2) sb2.append(p[i])
        }
        if (sb2.length >= 2 && sb2.toString() != p) out += sb2.toString()
        // 3. Drop one character from each run individually
        var i = 0
        while (i < p.length) {
            var j = i + 1
            while (j < p.length && p[j] == p[i]) j++
            if (j - i >= 2) {
                val reduced = p.removeRange(i, i + 1)
                if (reduced.length >= 2) out += reduced
            }
            i = j
        }
        return out.toList()
    }

    /** True when [p] has a 3+ character run or a doubled Arabic long vowel (اا/يي/وو) — distinguishes slips from geminated roots (اجدده). */
    private fun hasVowelOrTripleRepeat(p: String): Boolean {
        var run = 1
        for (i in 1 until p.length) {
            if (p[i] == p[i - 1]) {
                run++
                if (run >= 3 || (lang == "ar" && p[i] in "ايو")) return true
            } else run = 1
        }
        return false
    }

    /**
     * One-letter edits. For Arabic corrections we protect word edges (prefixes and attached pronouns like كيفك → يفك),
     * while allowing internal deletions/insertions on longer words (4+ letters) and missing final letters on 5+ letter words.
     */
    private fun edits1(w: String, correcting: Boolean = false): Set<String> {
        val out = HashSet<String>()
        val a = normAlphabet
        val keepEnd = correcting && lang == "ar"
        for (i in 0..w.length) {
            if (i < w.length) {
                if (!keepEnd || (w.length >= 4 && i in 1 until w.length - 1)) out += w.removeRange(i, i + 1)
            }
            if (i < w.length - 1) out += w.substring(0, i) + w[i + 1] + w[i] + w.substring(i + 2)
            for (c in a) {
                if (i < w.length && !(keepEnd && i == w.length - 1 && w[i] in "كهي")) out += w.substring(0, i) + c + w.substring(i + 1)
                if (!keepEnd || (w.length >= 4 && i in 1 until w.length) || (w.length >= 5 && i == w.length)) out += w.substring(0, i) + c + w.substring(i)
            }
        }
        out.remove(w)
        return out
    }

    private fun matchCase(typed: String, w: String): String =
        // (a word that starts small and goes on with a capital keeps that: Iph → iPhone, not IPhone)
        if (lang != "ar" && typed.isNotEmpty() && typed[0].isUpperCase() && w.getOrNull(1)?.isUpperCase() != true) w.replaceFirstChar { it.uppercase() } else w

    /** French words that lose their vowel before another word: l'homme, qu'il, jusqu'à. */
    private val elisions = setOf("l", "d", "j", "m", "t", "s", "n", "c", "qu", "jusqu", "lorsqu", "puisqu", "quoiqu")

    /** The parts of a French word typed after an elision (l' + homme), or before a possessive 's (Cairo + 's), or null. */
    private fun apart(typed: String): Triple<String, String, String>? {
        val i = typed.indexOfFirst { it == '\'' || it == '’' }
        if (i <= 0 || i == typed.length - 1) return null
        if (lang == "fr" && lowKey(typed.substring(0, i)) in elisions && norm(typed[i + 1].toString()).let { it.isNotEmpty() && it[0] in "aeiouyh" })
            return Triple(typed.substring(0, i + 1), typed.substring(i + 1), "")
        if (i == typed.length - 2 && typed[i + 1] == 's') return Triple("", typed.substring(0, i), typed.substring(i))
        return null
    }

    /** The most common words that start with [p] (norms [lo], [hi]): from the file for short prefixes, else found once and kept. */
    private fun topOf(p: String, lo: Int, hi: Int): IntArray = lex.prefixTop(p) ?: prefixTop.getOrPut(p) {
        if (prefixTop.size > 4000) prefixTop.clear()
        // word index = rank: the most common are the smallest indices
        val heap = java.util.PriorityQueue<Int>(LexReader.TOP_PER_PREFIX + 2, compareByDescending<Int> { it })
        for (u in lo until hi) for (i in lex.group(u)) { heap.add(i); if (heap.size > LexReader.TOP_PER_PREFIX) heap.poll() }
        heap.toIntArray()
    }

    /** Up to [n] best candidates for the partially typed word, best first. */
    fun candidates(typed: String, prev: String?, n: Int = 3, prev2: String? = null, taps: List<List<Pair<String, Float>>> = emptyList()): List<String> {
        val own = wordCandidates(typed, prev, n, prev2, taps)
        if (lang != "fr") return own
        val (head, rest, _) = apart(typed) ?: return own
        // l'ho: the listed words (l'homme), then any word that goes after the elision
        val listed = own.filter { norm(it).startsWith(norm(typed)) }
        return (listed + wordCandidates(rest, null, n * 2).filter { norm(it).take(1) in "aeiouyh" }.map { head + it } + own).distinct().take(n)
    }

    private fun wordCandidates(typed: String, prev: String?, n: Int, prev2: String? = null, taps: List<List<Pair<String, Float>>> = emptyList()): List<String> {
        sync()
        if (!ready || typed.isEmpty()) return emptyList()
        val p = norm(typed)
        if (p.isEmpty()) return emptyList()   // only an apostrophe or a tatweel: it would match the whole list
        val best = HashMap<String, Int>()
        fun put(w: String, s: Int) { if ((best[w] ?: Int.MIN_VALUE) < s) best[w] = s }
        val (lo, hi) = lex.prefixRange(p)
        fun consider(idx: Int, len: Int) {
            if (len != p.length && !core(idx)) return     // a rare word only when it is typed in full
            val w = word(idx)
            var s = score(w, idx, prev, prev2)
            if (len == p.length) s += 60 else s -= (len - p.length) * 2
            put(w, s)
        }
        // every match for a long prefix; for a short one (thousands of matches) the 80 most frequent
        if (lex.wordsIn(lo, hi) <= LexReader.BIG_PREFIX) { for (u in lo until hi) { val len = lex.normLength(u); for (idx in lex.group(u)) consider(idx, len) } }
        else for (idx in topOf(p, lo, hi)) consider(idx, lex.normLength(lex.normOf(idx)))
        for ((w, c) in learned) if (c > 0 && ln(w).startsWith(p) && !once(w)) put(w, score(w, exactIdx(w) ?: -1, prev, prev2) + if (ln(w) == p) 60 else 0)
        // words that tend to follow the previous one count even when rare ("شاء" after "ان")
        if (prev != null) {
            val ctx = HashSet<String>()
            bigram[nk(prev)]?.keys?.let { ctx += it }
            if (prev2 != null) trigram[k3(prev2, prev)]?.keys?.let { ctx += it }
            for (w in ctx) if (norm(w).startsWith(p) && !once(w)) put(w, score(w, exactIdx(w) ?: -1, prev, prev2) + if (norm(w) == p) 60 else 0)
            val f = follow(prev); val f3 = if (prev2 != null) follow(prev2, prev) else noFollow
            for (u in f.byU.keys + f3.byU.keys) if (lex.startsWith(u, p)) {
                val idx = lex.groupFirst(u)
                put(word(idx), score(word(idx), idx, prev, prev2) + if (lex.normLength(u) == p.length) 60 else 0)
            }
        }
        // touch-aware suggestions while typing: neighbor-key slips surface immediately in the strip
        if (taps.size == typed.length && taps.size >= 2) {
            for ((w, spScore) in spatial(taps, prev)) {
                if (norm(w) != p) put(w, score(w, exactIdx(w) ?: -1, prev, prev2) + 20 + (spScore * 6.0).toInt())
            }
        }
        // repeated-letter slips (عاييز → عايز, مظبوووط → مظبوط)
        if (p.length >= 3 && 'ـ' !in typed) {
            for (r in collapseRepeats(p)) {
                group(r)?.forEach { idx -> if (core(idx)) put(word(idx), score(word(idx), idx, prev, prev2) - 10) }
                for ((w, c) in learned) if (c >= 2 && ln(w) == r) put(w, score(w, exactIdx(w) ?: -1, prev, prev2) - 10)
            }
        }
        if (p.length >= 3) {
            val e1 = edits1(p)
            for (e in e1) {
                val pen = if (isNeighborOrSwap(p, e)) 15 else 45
                group(e)?.forEach { idx -> if (core(idx)) put(word(idx), score(word(idx), idx, prev, prev2) - pen) }
            }
            // also recover 1-edit typos into the user's own frequently typed words
            for ((w, c) in learned) {
                if (c < 2) continue
                val nlw = ln(w)
                if (nlw != p && kotlin.math.abs(nlw.length - p.length) <= 1 && nlw in e1) {
                    val pen = if (isNeighborOrSwap(p, nlw)) 15 else 45
                    put(w, score(w, exactIdx(w) ?: -1, prev, prev2) - pen)
                }
            }
        }
        // "the" from the list and "The" learned at a sentence start would both show as the same word
        return best.entries.sortedByDescending { it.value }.asSequence().map { matchCase(typed, it.key) }.distinct().filter { shows(it) }.take(n).toList()
    }

    /** The word to auto-correct [typed] to when the user finishes it, or null to keep it. Never a word that may not be offered. */
    fun correction(typed: String, prev: String?, prev2: String? = null): String? = correctionAny(typed, prev, prev2)?.takeIf { shows(it) }

    private fun correctionAny(typed: String, prev: String?, prev2: String? = null): String? {
        sync()
        if (!ready || typed.isEmpty() || typed.any { it.isDigit() }) return null
        if (lang == "en" && typed == "i") return "I"
        if (typed.length > 1 && typed.all { !it.isLetter() || it.isUpperCase() }) return null   // NASA, USB: typed in capitals on purpose
        val p = norm(typed)
        if (p.isEmpty()) return null
        val own = exactIdx(typed)
        if ((learned[typed] ?: 0) >= 2) return null
        // A word that is in the list is left as typed: "rant", "lore", "yelp" are words, and changing a right word is the
        // most hated thing a keyboard does. (It used to become the common word one letter away: rant → can't, lore → more,
        // 326 of the 30,000 most common English words.) The common word still shows as a suggestion, to pick by hand.
        // Only its capitals are put in, when the list knows no small form of it: cairo → Cairo, iphone → iPhone, haus → Haus.
        // Always protect valid Egyptian/Arabic affixed words (e.g. هراجع, هبارك, كيفك, هقولك)
        if (lang == "ar" && arabicParts(p)) return null
        val rareArSlip = own != null && lang == "ar" && !core(own) && lex.freq(own) <= 65 && p.length >= 5
        if (own != null && !rareArSlip) {
            val w = word(own)
            if (lang == "ar" || w == typed || w.none { it.isUpperCase() }) return null
            return if (group(p)?.any { word(it) == lowKey(typed) } == true) null else matchCase(typed, w).takeIf { it != typed }
        }
        // Same word up to normalisation. In Arabic nothing is put in (hamza, ه/ة, ي/ى): the other spelling is only offered.
        // an apostrophe the user typed is meant: Goldberg's is not Goldbergs, d'Or is not dor
        val marked = lang != "ar" && typed.any { it == '\'' || it == '’' }
        fun keepsMark(w: String) = !marked || w.any { it == '\'' }
        if (marked && lang != "fr" && apart(typed)?.let { known(norm(it.second)) } == true) return apart(typed)!!.let { (h, w, t) -> correctionAny(w, prev)?.takeIf { it.equals(w, true) }?.let { h + it + t } }
        if (lang != "ar") group(p)?.filter { keepsMark(word(it)) }
            ?.maxByOrNull { score(word(it), it, prev) }?.let { return matchCase(typed, word(it)) }
        if (lang == "ar" && !rareArSlip && known(p)) return null
        learned.keys.firstOrNull { (learned[it] ?: 0) >= 2 && ln(it) == p }?.let { return it }
        // l'homme, Cairo's: right when the word itself is; else the word is corrected and the rest kept
        apart(typed)?.let { (head, word, tail) -> return correctionAny(word, null)?.takeIf { w -> w.none { it == '\'' } }?.let { head + it + tail } }
        if (p.length < 3) return null
        // a capital in the middle of a sentence was put in on purpose: it is a name, and only becomes another listed name
        val name = lang != "ar" && lang != "de" && prev != null && typed[0].isUpperCase()
        // repeated-letter slips (عاييز → عايز, مظبوووط → مظبوط, errror → error); protect geminated Arabic roots (اجدده)
        if ('ـ' !in typed && (!rareArSlip || hasVowelOrTripleRepeat(p))) {
            var repW: String? = null; var repS = if (rareArSlip) lex.freq(own!!) + 90 else if (lang == "ar") 100 else 80
            for (r in collapseRepeats(p)) {
                group(r)?.forEach { idx ->
                    val w = word(idx)
                    if (!core(idx) || !keepsMark(w) || (name && w.none { it.isUpperCase() })) return@forEach
                    val s = score(w, idx, prev, prev2)
                    if (s > repS) { repS = s; repW = w }
                }
                for ((w, c) in learned) {
                    if (c < 2 || ln(w) != r || !keepsMark(w) || (name && w.none { it.isUpperCase() })) continue
                    val s = score(w, exactIdx(w) ?: -1, prev, prev2)
                    if (s > repS) { repS = s; repW = w }
                }
            }
            if (repW != null) return matchCase(typed, repW)
        }
        val e1 = edits1(p, true)
        var bestW: String? = null; var bestS = Int.MIN_VALUE
        fun considerEdit(w: String, idx: Int, e: String) {
            if (!keepsMark(w) || (name && w.none { it.isUpperCase() })) return
            val sameLen = e.length == p.length
            val near = sameLen && isNeighborOrSwap(p, e)
            if (rareArSlip && !near) return
            val minScore = when {
                rareArSlip -> lex.freq(own!!) + 90
                near -> if (lang == "ar") 105 else 85
                sameLen -> if (lang == "ar") 145 else 95
                else -> if (lang == "ar") (if (p.length <= 4) 175 else if (p.length == 5) 155 else 120) else 105
            }
            val raw = score(w, idx, prev, prev2)
            if (raw <= minScore) return
            val ranked = raw + when {
                near -> 45
                sameLen -> -35
                else -> -25
            }
            if (ranked > bestS) { bestS = ranked; bestW = w }
        }
        for (e in e1) group(e)?.forEach { idx -> if (core(idx)) considerEdit(word(idx), idx, e) }
        // also correct typos into the user's own frequently typed words (learned >= 2)
        for ((w, c) in learned) {
            if (c < 2) continue
            val nlw = ln(w)
            if (nlw != p && kotlin.math.abs(nlw.length - p.length) <= 1 && nlw in e1) considerEdit(w, exactIdx(w) ?: -1, nlw)
        }
        return bestW?.let { matchCase(typed, it) }
    }

    /**
     * For the spell checker service (its own threads): true when [word] looks right. Only reads what is fixed once loaded
     * (the word list); the learned words are only looked up. Before the list is loaded everything looks right.
     */
    /** True when [word] is a word of this language: in the list (any spelling variant) or one the user typed. Read-only. */
    fun knows(word: String): Boolean {
        if (!ready || word.isEmpty()) return false
        if (exactIdx(word) != null || known(norm(word))) return true
        apart(word)?.let { (_, w, _) -> if (exactIdx(w) != null || known(norm(w))) return true }
        return (learned[word] ?: 0) >= 2
    }

    fun looksRight(word: String): Boolean {
        if (!ready || word.isEmpty() || word.any { it.isDigit() } || word.none { it.isLetter() }) return true
        val p = norm(word)
        // in the list: right. (The lists come from subtitles and hold a few common misspellings too; telling those from rare
        // real words one letter away from common ones put lines under real words, which is worse than missing a typo.)
        if (exactIdx(word) != null) return true
        if (p.length < 2 || known(p)) return true          // spelling variants (ة/ه, ى/ي, hamza) count as right
        apart(word)?.let { (_, w, _) -> if (known(norm(w))) return true }  // l'homme, Cairo's
        if (lang == "ar" && arabicParts(p)) return true                  // known word + prefixes/suffixes: هيجيب, كتيرة
        if (word.length > 1 && word.all { !it.isLetter() || it.isUpperCase() }) return true   // NASA
        return (learned[word] ?: 0) > 0
    }

    /** Up to [n] list words one letter away from [word], most common first (for the spell checker; read-only). */
    fun spellSuggestions(word: String, n: Int): List<String> {
        if (!ready) return emptyList()
        val p = norm(word)
        if (p.length < 2) return emptyList()
        val best = HashMap<String, Int>()
        for (e in edits1(p)) group(e)?.forEach { i -> if (core(i)) { val w = word(i); if ((best[w] ?: -1) < lex.freq(i)) best[w] = lex.freq(i) } }
        return best.entries.filter { shows(it.key) }.sortedByDescending { it.value }.take(n).map { matchCase(word, it.key) }
    }

    /** Before a word: "and"/"so", then one of the particles, tense markers and the article (وهيتصلح = و + هي + تصلح). */
    private val arConj = listOf("", "و", "ف")
    private val arPrefixes = listOf("", "ب", "ل", "ال", "بال", "لل", "ح", "ه", "بي", "هي", "حي", "مي", "ما", "بت", "هت", "حت", "بن", "هن", "ات", "بيت", "هيت")
    /** Egyptian negation م...ش around a verb (متزعلش, مبيردش); only with the ش at the end. */
    private val arNeg = listOf("م", "ما", "مت", "مب", "مبي", "مبت", "ماب", "ماتت")
    /** After a word: attached pronouns, "to me/you/him" and their pairs (هبعتهولك = هبعت + هولك), then an optional negating ش. */
    private val arSuffixes = listOf("", "ك", "ه", "ها", "هم", "كم", "كو", "ني", "نا", "ي", "ين", "ون", "ات", "وا", "ت", "تي", "يه",
        "لك", "له", "لي", "لها", "لهم", "لنا", "لكم", "لكو", "وه", "وها", "وهم", "وني", "ولي", "ولك", "وله", "ولها", "ولهم", "ولنا",
        "تك", "ته", "تها", "تهم", "تني", "تكم", "هولك", "هولي", "هوله", "هالك", "هالي", "هملك")
    /** [arabicParts] answers, kept (they depend only on the word list): every key press of a word asks again. */
    private val partsMemo = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    /** True when the word is a known word plus common Arabic/Egyptian prefixes and suffixes (كيفك = كيف + ك). */
    private fun arabicParts(p: String): Boolean = partsMemo[p] ?: findParts(p).also { if (partsMemo.size > 4000) partsMemo.clear(); partsMemo[p] = it }

    private fun findParts(p: String): Boolean {
        val negEnd = p.endsWith("ش")
        for (c in arConj) {
            if (!p.startsWith(c)) continue
            for (pre in (if (negEnd) arPrefixes + arNeg else arPrefixes)) {
                if (!p.startsWith(pre, c.length)) continue
                val head = c.length + pre.length
                for (sh in (if (negEnd) listOf("ش", "") else listOf(""))) for (suf in arSuffixes) {
                    val tail = suf.length + sh.length
                    if (head == 0 && tail == 0) continue
                    if (sh.isEmpty() && pre in arNeg) continue                     // م... without its ش is not a negation
                    val at = p.length - tail
                    if (at < head || !p.regionMatches(at, suf, 0, suf.length)) continue
                    val parts = (if (c.isEmpty()) 0 else 1) + (if (pre.isEmpty()) 0 else 1) + (if (suf.isEmpty()) 0 else 1) + (if (sh.isEmpty()) 0 else 1)
                    if (p.length - head - tail < (if (parts >= 3) 3 else 2)) continue
                    val u = lex.find(p.substring(head, p.length - tail))
                    // a rare word in the middle proves nothing: most slips (مغلش, بشرعة) hold one
                    if (u >= 0) { val i = lex.groupFirst(u); if (core(i) && lex.freq(i) >= PARTS_FREQ && at - head >= PARTS_LEN) return true }
                }
            }
        }
        return false
    }

    /** Most used words: what the user types most, then the language's most common words. */
    fun topWords(n: Int, exclude: Collection<String> = emptyList()): List<String> {
        sync()
        val out = ArrayList<String>()
        learned.entries.filter { it.value >= 2 }.sortedByDescending { it.value }.forEach { if (out.size < n && it.key !in exclude && shows(it.key)) out += it.key }
        var i = 0
        while (out.size < n && i < lex.size) { val w = word(i++); if (w !in exclude && w !in out && w.length > 1 && shows(w)) out += w }
        return out
    }

    /**
     * The words the user starts with, best first: often counts, and so does lately. By the plain count alone the same three
     * words stayed first forever (and in English the hand-picked starts, with counts in the thousands, were never passed).
     * [ubi] is kept oldest first, also in the file, so it says which starts are recent. Used once is not a habit yet.
     */
    private fun ownStarts(): List<String> {
        val m = bigram[START] ?: return emptyList()
        val head = START + SEP
        var age = 0
        val out = ArrayList<Pair<String, Double>>()
        for (e in ubi.toList().asReversed()) {
            if (!e.startsWith(head)) continue
            val w = e.substring(head.length)
            val c = (m[w] ?: continue) - (seedStarts[w] ?: 0)
            val a = age++
            if (c >= 2) out += w to Math.log(1.0 + c) / Math.log(2.0) + 6 * Math.exp(-a / 2.0)
        }
        return out.sortedByDescending { it.second }.map { it.first }
    }

    /** Likely next words. With two words of context ([prev2] then [prev]) the three-word habits outrank the two-word ones. */
    fun predictions(prev: String?, n: Int = 3, prev2: String? = null): List<String> {
        sync()
        if (!userReady) return emptyList()
        // no previous word = the start of a sentence
        val score = HashMap<String, Int>()
        // smooth log-scale base for seed & shipped n-grams so huge seed counts (e.g. seed_en) never lock out user habits
        val ck = if (prev == null) START else nk(prev)
        bigram[ck]?.forEach { (w, c) -> score[w] = (28.0 * Math.log(1.0 + c)).toInt() + if (prev == null) 60 else 15 }
        if (ready && ck !in forgotten) {
            val u = if (prev == null) -1 else lex.find(ck)
            if (u >= 0 || prev == null) lex.pairs(u) { i, v ->
                val w = word(i)
                if (nk(w) !in forgotten) {
                    val sv = (28.0 * Math.log(1.0 + v)).toInt() + 10
                    if ((score[w] ?: 0) < sv) score[w] = sv
                }
            }
        }
        // user bigrams: 1x gives a gentle nudge without hijacking common words; 2x+ establishes a personal habit with recency
        if (prev != null) {
            userBigram[ck]?.forEach { (w, c) ->
                if (!once(w)) {
                    val rec = pairRecency(ck + SEP + w, if (c == 1) 5.0 else 65.0)
                    val boost = if (c == 1 && (learned[w] ?: 0) < 2) 120 + rec else 240 + (55.0 * Math.log(1.0 + c)).toInt() + rec
                    score[w] = (score[w] ?: 0) + boost
                }
            }
        }
        if (prev != null && prev2 != null) {
            val tk = k3(prev2, prev)
            val t = HashMap<String, Int>()
            trigram[tk]?.forEach { (w, c) -> t[w] = c }
            val a = nk(prev2)
            if (ready && a !in forgotten && ck !in forgotten) {
                val u1 = lex.find(a); val u2 = lex.find(ck)
                if (u1 >= 0 && u2 >= 0) lex.triples(u1, u2) { i, v -> val w = word(i); if (nk(w) !in forgotten && (t[w] ?: 0) < v) t[w] = v }
            }
            t.forEach { (w, c) -> score[w] = (score[w] ?: 0) + (100.0 * Math.log(1.0 + c)).toInt() + 50 }
            userTrigram[tk]?.forEach { (w, c) ->
                if (!once(w)) {
                    val ts = 360 + (90.0 * Math.log(1.0 + c)).toInt() + pairRecency("3" + SEP + tk + SEP + w, 110.0)
                    score[w] = (score[w] ?: 0) + ts
                }
            }
        }
        // mild session-topic lift for words already plausible in this context
        if (prev != null) {
            for (w in score.keys.toList()) {
                if (!once(w)) {
                    val rb = recentBonus(w)
                    if (rb > 0) score[w] = (score[w] ?: 0) + rb / 6
                }
            }
        }
        // "The" and "the" are one word here; on a tie the order is fixed (alphabetical) instead of the map's
        val ranked = score.entries.groupBy { nk(it.key) }.values.map { g -> g.maxByOrNull { it.value }!! }.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).map { it.key }
        return (if (prev == null) ownStarts() + ranked else ranked)
            .filter { !once(it) }.distinctBy { nk(it) }.filter { shows(it) }.take(n)
    }

    /** [words] is how the typed text reads with spaces put in. [auto]: sure enough to apply when the user presses space. */
    class SpaceSplit(val words: List<String>, val gain: Double, val auto: Boolean) { val text get() = words.joinToString(" ") }

    /** How strongly norm [b] follows norm [a]: the hand-picked and learned pairs, else the shipped ones; 0 = not a pair. */
    private fun pairStrength(a: String, b: String): Int {
        bigramN[a]?.get(b)?.let { return it }
        if (a in forgotten || b in forgotten) return 0
        val ua = lex.find(a); val ub = lex.find(b)
        if (ua < 0 || ub < 0) return 0
        var c = 0
        lex.pairs(ua) { i, v -> if (lex.normOf(i) == ub && v > c) c = v }
        return c
    }

    /** Rank of a normalized word: 0 = most common, null = not a word. */
    private fun normRank(n: String): Int? {
        val u = lex.find(n)
        return if (u < 0) null else lex.groupFirst(u)   // a word's index is its rank
    }

    /**
     * Space inference: "howare" -> "how are", "انشاءالله" -> "ان شاء الله". Cuts [typed] into 2 or 3 dictionary words
     * and compares how likely that is with the string being one word. A word's likelihood comes from its rank
     * (Zipf: about 1/rank), two words that really go together (a pair in the seed/learned pairs) get a bonus, and every
     * missing space costs a fixed penalty. A string that is not a word at all is very unlikely as a single word.
     * Very short or rare pieces are refused, so typos don't turn into "words" (youol -> you ol).
     * Common words are left alone ("together" is not "to get her").
     */
    fun spaceSplit(typed: String): SpaceSplit? {
        sync()
        if (!ready || typed.length !in 4..30 || !typed.all { it.isLetter() }) return null
        // asked for while the word is shown and again on space: the answer is kept until anything is learned
        val key = "$pairsGen\u0001$typed"
        splitMemo[key]?.let { return it.orElse(null) }
        return findSplit(typed).also { if (splitMemo.size > 64) splitMemo.clear(); splitMemo[key] = java.util.Optional.ofNullable(it) }
    }
    private val splitMemo = java.util.concurrent.ConcurrentHashMap<String, java.util.Optional<SpaceSplit>>()

    private fun findSplit(typed: String): SpaceSplit? {
        val t = norm(typed); val n = t.length
        if (n < 4 || (learned[typed] ?: 0) >= 2) return null
        val wholeRank = normRank(t)
        if (wholeRank != null && wholeRank <= 3000) return null            // a common word: leave it
        var whole = if (wholeRank != null) -Math.log(wholeRank + 1.0) else -20.0

        val memo = HashMap<String, Int>()      // piece -> rank, or -1 when it can't be a piece
        fun pieceRank(piece: String): Int {
            memo[piece]?.let { return it }
            var r = normRank(piece)
            if (piece in seedWords) r = minOf(r ?: 1000, 1000)          // words of the shipped pairs are common ones
            if ((learned[piece] ?: 0) >= 2) r = minOf(r ?: 1400, 1400)   // so are the ones the user types a lot
            val ok = when {
                lang == "en" && (piece == "a" || piece == "i") -> { r = r ?: 0; true }
                r == null || piece.length < 2 -> false
                piece.length == 2 -> r < 1500
                piece.length == 3 -> r < 2500
                piece.length <= 5 -> r < 10000
                else -> r < (if (lang == "ar") 40000 else 30000)
            }
            return (if (ok) r!! else -1).also { memo[piece] = it }
        }
        fun lp(r: Int) = -Math.log(minOf(r, 8000) + 1.0) - 1.0

        val maxW = 3
        val neg = Double.NEGATIVE_INFINITY
        val score = Array(maxW + 1) { DoubleArray(n + 1) { neg } }
        val aff = Array(maxW + 1) { DoubleArray(n + 1) }
        val from = Array(maxW + 1) { IntArray(n + 1) { -1 } }
        val last = Array(maxW + 1) { arrayOfNulls<String>(n + 1) }
        score[0][0] = 0.0
        for (i in 1..n) for (k in 1..maxW) for (j in 0 until i) {
            val base = score[k - 1][j]
            if (base == neg) continue
            val piece = t.substring(j, i)
            val r = pieceRank(piece)
            if (r < 0) continue
            val c = last[k - 1][j]?.let { pairStrength(it, piece) } ?: 0
            val a = if (c > 0) Math.log(1.0 + 8 * c) else 0.0
            val sc = base + lp(r) + a
            if (sc > score[k][i]) { score[k][i] = sc; from[k][i] = j; last[k][i] = piece; aff[k][i] = aff[k - 1][j] + a }
        }
        var bestK = -1; var best = neg
        for (k in 2..maxW) { val sc = score[k][n] - 2.5 * (k - 1); if (sc > best) { best = sc; bestK = k } }
        if (bestK < 0) return null
        val cuts = ArrayList<Int>(); var pos = n; var k = bestK
        while (k > 0) { cuts += pos; pos = from[k][pos]; k-- }
        cuts.reverse()
        val pieces = ArrayList<String>(); var start = 0
        for (c in cuts) { pieces += t.substring(start, c); start = c }
        // two common words glued together as a rare "word" (word lists contain these, "howare") is not a real word
        // (the other lists mark their rare words, tier B; in the Arabic list: الحمدلله is word 21,620 and real, انشاءالله 40,305)
        val rare = wholeRank != null && !core(lex.groupFirst(lex.find(t)))
        val junkWhole = wholeRank != null && (if (lang == "ar") wholeRank > 30000 else rare) && pieces.all { pieceRank(it) in 0..4999 }
        if (junkWhole) whole -= 4.0
        val gain = best - whole
        if (gain <= 0) return null
        val minLen = pieces.minOf { it.length }
        val affinity = aff[bestK][n]
        // Arabic glues prefixes and suffixes to words: a common word, or a known word with them (وهيتصلح = و+هي+تصلح,
        // يتمملك), is only offered split, unless the pieces are a pair people really type (انتفين: انت فين)
        val glued = lang == "ar" && !junkWhole && ((wholeRank != null && core(lex.groupFirst(lex.find(t)))) || arabicParts(t))
        val auto = if (glued) affinity >= 2.0 && gain >= 1.0
                   else if (wholeRank == null || junkWhole) gain >= 1.0 && (affinity > 0 || (minLen >= 3 && lang != "de"))      // Tanzgruppe is one word
                   else (lang == "ar" || rare) && affinity >= 2.0 && gain >= 2.0      // onion is not "on I on", nor bean "be an"
        // the pieces as they were typed when that is possible, else as the word list spells them
        val shown: List<String> = if (t.length == typed.length) {
            var p0 = 0
            pieces.map { piece -> typed.substring(p0, p0 + piece.length).also { p0 += piece.length } }
        } else pieces.map { p -> lex.find(p).let { if (it >= 0) word(lex.groupFirst(it)) else p } }
        val cased = shown.map { if (lang == "en" && it == "i") "I" else it }.toMutableList()
        if (lang != "ar" && typed[0].isUpperCase()) cased[0] = cased[0].replaceFirstChar { it.uppercase() }
        return SpaceSplit(cased, gain, auto)
    }

    /**
     * A habit that always runs on: after "شاء" you nearly always type "الله", so [first] becomes "شاء الله".
     * Only follows a next word that was typed at least 3 times and makes up over 55% of what follows, up to [maxWords] words.
     */
    fun extend(first: String, maxWords: Int = 3): String {
        sync()
        if (!userReady) return first
        val words = arrayListOf(first)
        while (words.size < maxWords) {
            val m = bigram[nk(words.last())] ?: break
            val best = m.entries.maxByOrNull { it.value } ?: break
            if (best.value < 3 || best.value * 100 < m.values.sum() * 55 || best.key in words || !shows(best.key)) break
            words += best.key
        }
        return words.joinToString(" ")
    }

    fun learn(word: String, prev: String?, weight: Int = 1, prev2: String? = null) {
        sync()
        if (!userReady) return
        if (word.isBlank() || word.length > 40 || word.any { it.isDigit() } || !safe(word)) return
        if ((prev != null && !safe(prev)) || (prev2 != null && !safe(prev2))) return
        learned[word] = (learned[word] ?: 0) + weight
        recentAt[word] = ++recentSeq
        if (recentAt.size > 4000) recentAt.entries.removeIf { recentSeq - it.value > 500 }
        if (learned.size > MAX_LEARNED + 2_000) trimLearned()
        val bk = if (prev == null) START else nk(prev)
        val m = bigram.getOrPut(bk) { HashMap() }
        m[word] = (m[word] ?: 0) + 1
        val um = userBigram.getOrPut(bk) { HashMap() }
        um[word] = (um[word] ?: 0) + 1
        bigramN.getOrPut(bk) { HashMap() }.merge(norm(word), m[word] ?: 1) { a, b -> maxOf(a, b) }
        val bKey = bk + SEP + word
        touch(ubi, bKey, 30000)
        pairAt[bKey] = ++pairSeq
        if (prev != null && prev2 != null) {
            val tk = k3(prev2, prev)
            val t = trigram.getOrPut(tk) { HashMap() }
            t[word] = (t[word] ?: 0) + 1
            val ut = userTrigram.getOrPut(tk) { HashMap() }
            ut[word] = (ut[word] ?: 0) + 1
            val tKey = tk + SEP + word
            touch(uti, tKey, 20000)
            pairAt["3" + SEP + tKey] = ++pairSeq
        }
        if (pairAt.size > 8000) pairAt.entries.removeIf { pairSeq - it.value > 1000 }
        pairsGen++
        if (++dirty >= 25) save()
    }

    /** Drops the least used learned words down to [MAX_LEARNED] (in batches, so this sort runs rarely). */
    private fun trimLearned() {
        val drop = learned.entries.sortedBy { it.value }.take(learned.size - MAX_LEARNED).map { it.key }
        for (w in drop) { learned.remove(w); lnorm.remove(w) }
    }

    /** Tabs and line breaks split the lines of the files, [SEP] splits the pair keys: a word with one of them is never stored. */
    private fun safe(s: String) = s.none { it == '\t' || it == '\n' || it == '\r' || it == SEP }

    /** True once what was learned is loaded (the learned-words screen waits for it). */
    val learnedReady: Boolean get() = userReady

    /** The words learned from your typing, most used first, with how often each was used. */
    fun learnedWords(): List<Pair<String, Int>> {
        sync()
        return learned.entries.map { it.key to it.value }.sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
    }

    /** Forgets a word: its count, and the pairs it is part of (as the next word and as the context). Pairs shipped with the app come back after a restart. */
    fun forget(word: String) {
        sync()
        learned.remove(word); lnorm.remove(word); recentAt.remove(word)
        val n = nk(word)
        bigram.values.forEach { it.remove(word) }; bigram.remove(n)
        userBigram.values.forEach { it.remove(word) }; userBigram.remove(n)
        trigram.values.forEach { it.remove(word) }
        trigram.keys.removeAll { k -> k.split(' ').any { it == n } }   // "see you" -> soon: gone when "you" is forgotten
        userTrigram.values.forEach { it.remove(word) }
        userTrigram.keys.removeAll { k -> k.split(' ').any { it == n } }
        bigramN.values.forEach { it.remove(norm(word)) }; bigramN.remove(n)
        forgotten += n; pairsGen++
        dirty++
        save()   // written now: closing the keyboard before 25 more words must not bring it back
    }

    /**
     * Writes what was learned. The lines are built here (the maps belong to the keyboard's thread), the writing happens on
     * another thread under [fileLock], and is dropped when a clear or import happened in between.
     */
    @Synchronized fun save() {
        val gen = fileGen
        sync()
        if (dirty == 0) return
        dirty = 0
        // copied here (the maps belong to the keyboard's thread); the text is built and written on the save thread
        val l = learned.entries.map { it.key to it.value }
        val b = ubi.mapNotNull { e -> val i = e.indexOf(SEP); userBigram[e.substring(0, i)]?.get(e.substring(i + 1))?.let { c -> Triple(e.substring(0, i), e.substring(i + 1), c) } }
        val t3 = uti.mapNotNull { e -> val i = e.indexOf(SEP); userTrigram[e.substring(0, i)]?.get(e.substring(i + 1))?.let { c -> Triple(e.substring(0, i), e.substring(i + 1), c) } }
        // saves that pile up while the writer is busy merge into the latest one: only one copy waits at a time
        if (pendingSave.getAndSet(SaveSnap(gen, l, b, t3)) != null) return
        Background.run(io) {
            val snap = pendingSave.getAndSet(null) ?: return@run
            synchronized(fileLock) {
                if (snap.gen != fileGen) return@synchronized
                runCatching {
                    writeAtomic(learnedFile, snap.learned.joinToString("\n") { "${it.first}\t${it.second}" })
                    writeAtomic(bigramFile, snap.bigrams.joinToString("\n") { "${it.first}\t${it.second}\t${it.third}" })
                    writeAtomic(trigramFile, snap.trigrams.joinToString("\n") { "${it.first}\t${it.second}\t${it.third}" })
                }
            }
        }
    }

    private class SaveSnap(val gen: Int, val learned: List<Pair<String, Int>>, val bigrams: List<Triple<String, String, Int>>, val trigrams: List<Triple<String, String, Int>>)
    private val pendingSave = java.util.concurrent.atomic.AtomicReference<SaveSnap?>(null)

    /** Written next to the file and renamed over it, so a crash in the middle never leaves a half-written file. */
    private fun writeAtomic(f: File, text: String) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(text)
        moveOver(tmp, f)
    }

    fun clearLearned() {
        synchronized(fileLock) {
            fileGen++
            learnedFile.delete(); bigramFile.delete(); trigramFile.delete(); hiddenFile.delete()
        }
        learned.clear(); lnorm.clear(); bigram.clear(); trigram.clear(); userBigram.clear(); userTrigram.clear(); recentAt.clear(); pairAt.clear(); recentSeq = 0; pairSeq = 0; ubi.clear(); uti.clear(); hidden.clear(); dirty = 0; pairsGen++
        reloadAll()
    }
}
