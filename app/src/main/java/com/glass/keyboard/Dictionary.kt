package com.glass.keyboard

import android.content.Context
import java.io.File
import java.text.Normalizer

/**
 * Lens, the prediction engine.
 *
 * Word list for one language (frequency 1..250, from public subtitle frequency lists),
 * plus what the keyboard learns while typing: word counts and which word follows which.
 */
class Dictionary(
    val lang: String, private val dir: File,
    /** Common word pairs shipped with the app (prev, next, count per line), so predictions are sensible before anything is learned. */
    private val seed: () -> java.io.InputStream? = { null },
    private val open: () -> java.io.InputStream
) {
    constructor(ctx: Context, lang: String) : this(lang, ctx.filesDir,
        { try { ctx.assets.open("seed_$lang.tsv") } catch (e: java.io.IOException) { null } }, { ctx.assets.open("dict_$lang.txt") })
    private var words: Array<String> = emptyArray()
    private var freq = IntArray(0)
    private var sortedNorm: Array<String> = emptyArray()
    private var sortedIdx = IntArray(0)
    /**
     * Normal form → the indices of the words that have it, by binary search in [sortedNorm]. This and [exact] used to be
     * hash maps with an entry per word: about half of the 27–39 MB a language took in memory.
     */
    private val byNorm = object {
        operator fun get(n: String): IntArray? {
            val lo = lowerBound(n)
            if (lo >= sortedNorm.size || sortedNorm[lo] != n) return null
            var hi = lo + 1
            while (hi < sortedNorm.size && sortedNorm[hi] == n) hi++
            return IntArray(hi - lo) { sortedIdx[lo + it] }
        }
        fun containsKey(n: String): Boolean { val lo = lowerBound(n); return lo < sortedNorm.size && sortedNorm[lo] == n }
    }
    /** Lower-cased word → its most common index in the list, by binary search in [lowSorted]. */
    private val exact = object {
        operator fun get(w: String): Int? {
            var lo = 0; var hi = lowSorted.size
            while (lo < hi) { val m = (lo + hi) ushr 1; if (lowSorted[m] < w) lo = m + 1 else hi = m }
            return if (lo < lowSorted.size && lowSorted[lo] == w) lowIdx[lo] else null
        }
        fun containsKey(w: String) = get(w) != null
    }
    private var lowSorted: Array<String> = emptyArray()
    private var lowIdx = IntArray(0)
    /**
     * Words the user typed, with counts. Read by the spell checker on its own threads while the keyboard writes it, so it
     * is a concurrent map (a plain HashMap there could be read in the middle of a change). Capped at [MAX_LEARNED].
     */
    private val learned = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val bigram = HashMap<String, HashMap<String, Int>>()
    /** Two words of context: "see you" → soon. Key is "first second". */
    private val trigram = HashMap<String, HashMap<String, Int>>()
    /**
     * Pairs the user made or changed, newest last ("context" + SEP + "word"). Only these are written to the files: the
     * shipped pairs live in the same maps, and saving "the biggest contexts" let them push the user's own pairs out.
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
    /** Word list is sorted by frequency, so a word's index is its rank (0 = most common). Otherwise [rankArr] holds the ranks. */
    private var rankArr: IntArray? = null
    /** Words shipped in the seed pairs (curated, common) in normalized form; they count as common even if the word list ranks them low. */
    private val seedWords = HashSet<String>()
    /** Word pairs with both sides normalized: "how" -> {"are": 7}. Used to tell that two words really go together. */
    private val bigramN = HashMap<String, HashMap<String, Int>>()
    /** Top words by frequency for short prefixes, whose matches are too many to scan on every key press. */
    private val prefixTop = java.util.concurrent.ConcurrentHashMap<String, IntArray>()
    /** True while [bigram], [trigram], [learned] are complete (they are filled on a background thread before the word list). */
    @Volatile private var userReady = false
    @Volatile var ready = false; private set
    private var seenEpoch = epoch
    private var dirty = 0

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
        loadUser()   // pairs and learned words first: next-word suggestions work while the big word list is still being built
        val w = ArrayList<String>(60000); val f = ArrayList<Int>(60000)
        open().bufferedReader().useLines { lines ->
            lines.forEach { line ->
                val t = line.indexOf('\t')
                if (t > 0) { w += line.substring(0, t); f += line.substring(t + 1).toIntOrNull() ?: 1 }
            }
        }
        words = w.toTypedArray(); freq = f.toIntArray()
        rankArr = if ((1 until freq.size).none { freq[it] > freq[it - 1] }) null else {
            val r = IntArray(freq.size); words.indices.sortedByDescending { freq[it] }.forEachIndexed { rank, i -> r[i] = rank }; r
        }
        // a word already in its normal form shares the same string instead of a copy (most English words)
        val norms = Array(words.size) { val n = norm(words[it]); if (n == words[it]) words[it] else n }
        // stable sorts: among equal keys the lower (more common) index comes first, as the hash maps kept it
        val order = words.indices.sortedBy { norms[it] }
        sortedIdx = order.toIntArray()
        sortedNorm = Array(order.size) { norms[order[it]] }
        val lows = Array(words.size) { words[it].lowercase() }
        val lowOrder = words.indices.sortedBy { lows[it] }
        // keep only the first (most common) index of each lower-cased form
        val keep = lowOrder.filterIndexed { k, i -> k == 0 || lows[lowOrder[k - 1]] != lows[i] }
        lowSorted = Array(keep.size) { lows[keep[it]] }
        lowIdx = keep.toIntArray()
        ready = true
    }

    /** The part that changes while the keyboard runs: shipped word pairs, then what the user learned. */
    private fun loadUser() {
        userReady = false
        learned.clear(); lnorm.clear(); bigram.clear(); trigram.clear(); seedWords.clear(); bigramN.clear(); ubi.clear(); uti.clear(); dirty = 0
        hidden.clear()
        runCatching { if (hiddenFile.exists()) hiddenFile.forEachLine { l -> l.trim().takeIf { it.isNotEmpty() }?.let { hidden += it } } }
        runCatching {
            seed()?.bufferedReader()?.useLines { lines -> lines.forEach { l ->
                val p = l.split('\t')
                if (p.size == 3) {
                    val c = p[2].toIntOrNull() ?: 1
                    bigram.getOrPut(nk(p[0])) { HashMap() }.merge(p[1], c) { a, b -> maxOf(a, b) }
                    val a0 = norm(p[0]); val b0 = norm(p[1])
                    bigramN.getOrPut(a0) { HashMap() }.merge(b0, c) { a, b -> maxOf(a, b) }
                    if (a0 != "^") seedWords += a0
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
                    ubi += k + SEP + p[1]
                    bigramN.getOrPut(norm(p[0])) { HashMap() }.merge(norm(p[1]), c) { a, b -> maxOf(a, b) }
                }
            }
            if (trigramFile.exists()) trigramFile.forEachLine { l ->
                val p = l.split('\t')
                if (p.size == 3) {
                    val k = p[0].split(' ').joinToString(" ") { nk(it) }
                    trigram.getOrPut(k) { HashMap() }[p[1]] = p[2].toIntOrNull() ?: 1
                    uti += k + SEP + p[1]
                }
            }
        }
        userReady = true
    }

    private fun sync() { if (ready && seenEpoch != epoch) { seenEpoch = epoch; loadUser() } }

    companion object {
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
        fun reloadAll() { synchronized(fileLock) { fileGen++ }; epoch++ }

        /** For writing the learned files from outside (import): saves prepared before it are dropped, none can land in the middle. */
        fun <T> withFiles(block: () -> T): T = synchronized(fileLock) { fileGen++; block() }
    }

    fun norm(s: String): String {
        if (lang != "ar" && s.all { it.code < 128 }) {   // plain ASCII (most typing): no Unicode normalization needed
            val a = StringBuilder(s.length)
            for (c in s) if (c != '\'') a.append(c.lowercaseChar())
            return a.toString()
        }
        val b = StringBuilder(s.length)
        val low = s.lowercase()
        if (lang == "ar") {
            for (c in low) when (c) {
                'أ', 'إ', 'آ', 'ٱ' -> b.append('ا'); 'ة' -> b.append('ه'); 'ى', 'ئ' -> b.append('ي'); 'ؤ' -> b.append('و')
                in 'ً'..'ْ', in '\u0653'..'\u0655', '\u0670', 'ـ' -> {}
                else -> b.append(c)
            }
        } else {
            val d = Normalizer.normalize(low, Normalizer.Form.NFD)
            for (c in d) if (Character.getType(c) != Character.NON_SPACING_MARK.toInt() && c != '\'' && c != '’') b.append(c)
            return b.toString().replace("ß", "ss").replace("œ", "oe").replace("æ", "ae")
        }
        return b.toString()
    }

    private fun score(word: String, idx: Int, prev: String?, prev2: String? = null): Int {
        var s = if (idx >= 0) freq[idx] else 120
        val l = learned[word] ?: 0
        if (l > 0) s += minOf(40 + l * 12, 140)
        if (prev != null) bigram[nk(prev)]?.get(word)?.let { s += 80 + minOf(it * 15, 120) }
        if (prev != null && prev2 != null) trigram[k3(prev2, prev)]?.get(word)?.let { s += 60 + minOf(it * 12, 100) }
        return s
    }

    private fun prefixExists(p: String): Boolean { val i = lowerBound(p); return i < sortedNorm.size && sortedNorm[i].startsWith(p) }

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
        for ((n, s) in cur) byNorm[n]?.let { ids ->
            val best = ids.maxByOrNull { score(words[it], it, prev) }!!
            out[words[best]] = s + lm(words[best], best, prev)
        }
        // learned words not in the word list
        for ((w, c) in learned) {
            if (c < 2 || w.length != taps.size || exact.containsKey(w.lowercase())) continue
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
        if ((learned[typed] ?: 0) >= 2 || taps.size != typed.length) return null
        val res = spatial(taps, prev)
        if (res.isEmpty()) return null
        val idx = exact[typed.lowercase()]
        var own = 0.0
        for (i in typed.indices) own += taps[i].firstOrNull { norm(it.first) == norm(typed[i].toString()) }?.second?.toDouble() ?: -4.5
        own += if (idx != null) maxOf(lm(typed, idx, prev), lm(words[idx], idx, prev)) else if (lang == "ar" && arabicParts(norm(typed))) 2.6 else 1.2
        val (best, bs) = res[0]
        if (norm(best) == norm(typed)) return null
        val margin = if (idx != null || (lang == "ar" && arabicParts(norm(typed)))) 3.0 else 0.4
        return if (bs - own > margin) matchCase(typed, best) else null
    }

    private fun lowerBound(p: String): Int {
        var lo = 0; var hi = sortedNorm.size
        while (lo < hi) { val m = (lo + hi) ushr 1; if (sortedNorm[m] < p) lo = m + 1 else hi = m }
        return lo
    }

    private val normAlphabet by lazy { alphabet.map { norm(it.toString()) }.filter { it.length == 1 }.toSet() }

    /** One-letter edits. Arabic corrections only swap or replace letters: adding or removing one breaks words with attached pronouns (كيفك → يفك). */
    private fun edits1(w: String, correcting: Boolean = false): Set<String> {
        val out = HashSet<String>()
        val a = normAlphabet
        val keepEnd = correcting && lang == "ar"
        for (i in 0..w.length) {
            if (i < w.length && !keepEnd) out += w.removeRange(i, i + 1)
            if (i < w.length - 1) out += w.substring(0, i) + w[i + 1] + w[i] + w.substring(i + 2)
            for (c in a) {
                if (i < w.length && !(keepEnd && i == w.length - 1 && w[i] in "كهي")) out += w.substring(0, i) + c + w.substring(i + 1)
                if (!keepEnd) out += w.substring(0, i) + c + w.substring(i)
            }
        }
        out.remove(w)
        return out
    }

    private fun matchCase(typed: String, w: String): String =
        if (lang != "ar" && typed.isNotEmpty() && typed[0].isUpperCase()) w.replaceFirstChar { it.uppercase() } else w

    /** Positions (in the sorted list) of the most frequent words that start with [p]; cached for the short prefixes that match thousands. */
    private fun topPositions(p: String, lo: Int, hi: Int): IntArray = prefixTop.getOrPut(p) {
        if (prefixTop.size > 4000) prefixTop.clear()
        val heap = java.util.PriorityQueue<Int>(82, compareBy<Int> { freq[sortedIdx[it]] })   // (capacity, comparator): the one-argument form needs Android 8
        for (i in lo until hi) { heap.add(i); if (heap.size > 80) heap.poll() }
        heap.toIntArray()
    }

    /** Up to [n] best candidates for the partially typed word, best first. */
    fun candidates(typed: String, prev: String?, n: Int = 3, prev2: String? = null): List<String> {
        sync()
        if (!ready || typed.isEmpty()) return emptyList()
        val p = norm(typed)
        if (p.isEmpty()) return emptyList()   // only an apostrophe or a tatweel: it would match the whole list
        val best = HashMap<String, Int>()
        fun put(w: String, s: Int) { if ((best[w] ?: Int.MIN_VALUE) < s) best[w] = s }
        val lo = lowerBound(p); val hi = lowerBound(p + Character.MAX_VALUE)
        // every match for a long prefix; for a short one (thousands of matches) the 80 most frequent
        val positions: Iterable<Int> = if (hi - lo <= 3000) lo until hi else topPositions(p, lo, hi).asIterable()
        for (i in positions) {
            val idx = sortedIdx[i]; val w = words[idx]
            var s = score(w, idx, prev, prev2)
            if (sortedNorm[i].length == p.length) s += 60 else s -= (sortedNorm[i].length - p.length) * 2
            put(w, s)
        }
        for ((w, c) in learned) if (c > 0 && ln(w).startsWith(p)) put(w, score(w, exact[w.lowercase()] ?: -1, prev, prev2) + if (ln(w) == p) 60 else 0)
        // words that tend to follow the previous one count even when rare ("شاء" after "ان")
        if (prev != null) {
            val ctx = HashSet<String>()
            bigram[nk(prev)]?.keys?.let { ctx += it }
            if (prev2 != null) trigram[k3(prev2, prev)]?.keys?.let { ctx += it }
            for (w in ctx) if (norm(w).startsWith(p)) put(w, score(w, exact[w.lowercase()] ?: -1, prev, prev2) + if (norm(w) == p) 60 else 0)
        }
        if (p.length >= 3) for (e in edits1(p)) byNorm[e]?.forEach { idx -> put(words[idx], score(words[idx], idx, prev, prev2) - 45) }
        // "the" from the list and "The" learned at a sentence start would both show as the same word
        return best.entries.sortedByDescending { it.value }.asSequence().map { matchCase(typed, it.key) }.distinct().filter { shows(it) }.take(n).toList()
    }

    /** The word to auto-correct [typed] to when the user finishes it, or null to keep it. Never a word that may not be offered. */
    fun correction(typed: String, prev: String?): String? = correctionAny(typed, prev)?.takeIf { shows(it) }

    private fun correctionAny(typed: String, prev: String?): String? {
        sync()
        if (!ready || typed.isEmpty() || typed.any { it.isDigit() }) return null
        if (lang == "en" && typed == "i") return "I"
        if (typed.length > 1 && typed.all { !it.isLetter() || it.isUpperCase() }) return null   // NASA, USB: typed in capitals on purpose
        val p = norm(typed)
        if (p.isEmpty()) return null
        val own = exact[typed.lowercase()]
        if ((learned[typed] ?: 0) >= 2) return null
        // A word that is in the list is left as typed: "rant", "lore", "yelp" are words, and changing a right word is the
        // most hated thing a keyboard does. (It used to become the common word one letter away: rant → can't, lore → more,
        // 326 of the 30,000 most common English words.) The common word still shows as a suggestion, to pick by hand.
        if (own != null) return null
        // Same word up to normalisation. In Arabic only the alef/hamza forms are fixed; ه/ة and ي/ى are left as typed.
        fun alef(x: String) = x.map { if (it in "أإآٱ") 'ا' else it }.joinToString("")
        byNorm[p]?.filter { lang != "ar" || alef(words[it]) == alef(typed) }
            ?.maxByOrNull { score(words[it], it, prev) }?.let { return matchCase(typed, words[it]) }
        if (lang == "ar" && (byNorm.containsKey(p) || arabicParts(p))) return null
        learned.keys.firstOrNull { (learned[it] ?: 0) >= 2 && ln(it) == p }?.let { return it }
        if (p.length < 3) return null
        var bestW: String? = null; var bestS = if (lang == "ar") 165 else 95
        for (e in edits1(p, true)) byNorm[e]?.forEach { idx ->
            val s = score(words[idx], idx, prev)
            if (s > bestS) { bestS = s; bestW = words[idx] }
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
        if (exact.containsKey(word.lowercase()) || byNorm.containsKey(norm(word))) return true
        return (learned[word] ?: 0) >= 2
    }

    fun looksRight(word: String): Boolean {
        if (!ready || word.isEmpty() || word.any { it.isDigit() } || word.none { it.isLetter() }) return true
        val p = norm(word)
        // in the list: right. (The lists come from subtitles and hold a few common misspellings too; telling those from rare
        // real words one letter away from common ones put lines under real words, which is worse than missing a typo.)
        if (exact.containsKey(word.lowercase())) return true
        if (p.length < 2 || byNorm.containsKey(p)) return true          // spelling variants (ة/ه, ى/ي, hamza) count as right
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
        for (e in edits1(p)) byNorm[e]?.forEach { i -> if ((best[words[i]] ?: -1) < freq[i]) best[words[i]] = freq[i] }
        return best.entries.filter { shows(it.key) }.sortedByDescending { it.value }.take(n).map { matchCase(word, it.key) }
    }

    private val arPrefixes = listOf("", "و", "ف", "ب", "ل", "ال", "وال", "بال", "فال", "لل", "ولل", "وب", "ح", "ه", "بي", "هي", "حي", "مي", "ما")
    private val arSuffixes = listOf("", "ك", "ه", "ها", "هم", "كم", "كو", "ني", "نا", "ي", "ين", "ون", "ات", "وا", "ت", "تي", "يه", "ش", "لك", "له", "لي", "لها", "لهم")

    /** True when the word is a known word plus common Arabic/Egyptian prefixes and suffixes (كيفك = كيف + ك). */
    private fun arabicParts(p: String): Boolean {
        for (pre in arPrefixes) {
            if (!p.startsWith(pre)) continue
            for (suf in arSuffixes) {
                if (pre.isEmpty() && suf.isEmpty()) continue
                if (!p.endsWith(suf) || p.length - pre.length - suf.length < 2) continue
                if (byNorm.containsKey(p.substring(pre.length, p.length - suf.length))) return true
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
        while (out.size < n && i < words.size) { val w = words[i++]; if (w !in exclude && w !in out && w.length > 1 && shows(w)) out += w }
        return out
    }

    /** Likely next words. With two words of context ([prev2] then [prev]) the three-word habits outrank the two-word ones. */
    fun predictions(prev: String?, n: Int = 3, prev2: String? = null): List<String> {
        sync()
        if (!userReady) return emptyList()
        // no previous word = the start of a sentence
        val score = HashMap<String, Int>()
        bigram[if (prev == null) START else nk(prev)]?.forEach { (w, c) -> score[w] = c }
        if (prev != null && prev2 != null) trigram[k3(prev2, prev)]?.forEach { (w, c) -> score[w] = (score[w] ?: 0) + c * 4 }
        // "The" and "the" are one word here; on a tie the order is fixed (alphabetical) instead of the map's
        return score.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .distinctBy { nk(it.key) }.filter { shows(it.key) }.take(n).map { it.key }
    }

    /** [words] is how the typed text reads with spaces put in. [auto]: sure enough to apply when the user presses space. */
    class SpaceSplit(val words: List<String>, val gain: Double, val auto: Boolean) { val text get() = words.joinToString(" ") }

    private fun rankOfIdx(i: Int) = rankArr?.get(i) ?: i

    /** Fills the caches of the short prefixes (one and two letters) once, in the background, so the first key press doesn't pay for it. */
    fun warmUp() {
        if (!ready) return
        val letters = normAlphabet.toList()
        for (x in letters) {
            val p1 = x.toString()
            val lo1 = lowerBound(p1); val hi1 = lowerBound(p1 + Character.MAX_VALUE)
            if (hi1 - lo1 > 3000) topPositions(p1, lo1, hi1)
            for (y in letters) {
                val p2 = p1 + y
                val lo2 = lowerBound(p2); val hi2 = lowerBound(p2 + Character.MAX_VALUE)
                if (hi2 - lo2 > 3000) topPositions(p2, lo2, hi2)
            }
        }
    }

    /** Rank of a normalized word: 0 = most common, null = not a word. */
    private fun normRank(n: String): Int? {
        val ids = byNorm[n] ?: return null
        var r = Int.MAX_VALUE
        for (i in ids) r = minOf(r, rankOfIdx(i))
        return r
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
            val c = last[k - 1][j]?.let { bigramN[it]?.get(piece) } ?: 0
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
        val junkWhole = wholeRank != null && wholeRank > 20000 && pieces.all { pieceRank(it) in 0..4999 }
        if (junkWhole) whole -= 4.0
        val gain = best - whole
        if (gain <= 0) return null
        val minLen = pieces.minOf { it.length }
        val affinity = aff[bestK][n]
        val auto = if (wholeRank == null || junkWhole) gain >= 1.0 && (affinity > 0 || minLen >= 3)
                   else affinity >= 2.0 && gain >= 2.0
        // the pieces as they were typed when that is possible, else as the word list spells them
        val shown: List<String> = if (t.length == typed.length) {
            var p0 = 0
            pieces.map { piece -> typed.substring(p0, p0 + piece.length).also { p0 += piece.length } }
        } else pieces.map { p -> byNorm[p]?.minByOrNull { rankOfIdx(it) }?.let { words[it] } ?: p }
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
        if (learned.size > MAX_LEARNED + 2_000) trimLearned()
        val bk = if (prev == null) START else nk(prev)
        val m = bigram.getOrPut(bk) { HashMap() }
        m[word] = (m[word] ?: 0) + 1
        bigramN.getOrPut(bk) { HashMap() }.merge(norm(word), m[word] ?: 1) { a, b -> maxOf(a, b) }
        touch(ubi, bk + SEP + word, 30000)
        if (prev != null && prev2 != null) {
            val tk = k3(prev2, prev)
            val t = trigram.getOrPut(tk) { HashMap() }
            t[word] = (t[word] ?: 0) + 1
            touch(uti, tk + SEP + word, 20000)
        }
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
        learned.remove(word); lnorm.remove(word)
        val n = nk(word)
        bigram.values.forEach { it.remove(word) }; bigram.remove(n)
        trigram.values.forEach { it.remove(word) }
        trigram.keys.removeAll { k -> k.split(' ').any { it == n } }   // "see you" -> soon: gone when "you" is forgotten
        bigramN.values.forEach { it.remove(norm(word)) }; bigramN.remove(n)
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
        val b = ubi.mapNotNull { e -> val i = e.indexOf(SEP); bigram[e.substring(0, i)]?.get(e.substring(i + 1))?.let { c -> Triple(e.substring(0, i), e.substring(i + 1), c) } }
        val t3 = uti.mapNotNull { e -> val i = e.indexOf(SEP); trigram[e.substring(0, i)]?.get(e.substring(i + 1))?.let { c -> Triple(e.substring(0, i), e.substring(i + 1), c) } }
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
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    fun clearLearned() {
        synchronized(fileLock) {
            fileGen++
            learnedFile.delete(); bigramFile.delete(); trigramFile.delete(); hiddenFile.delete()
        }
        learned.clear(); lnorm.clear(); bigram.clear(); trigram.clear(); ubi.clear(); uti.clear(); hidden.clear(); dirty = 0
        reloadAll()
    }
}
