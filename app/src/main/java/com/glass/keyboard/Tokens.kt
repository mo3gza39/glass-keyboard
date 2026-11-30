package com.glass.keyboard

import java.io.File

/**
 * Remembers what the word list can't: numbers and anything with digits or symbols in it
 * (phone numbers, codes, emails, "C++", "5kg", "12:30"…), typed on any page, including the symbols page.
 * The suggestion strip offers them back as soon as the start of one is typed.
 *
 * Plain words (letters only) stay with [Dictionary]. Nothing is stored in incognito or password fields
 * (the caller checks that), and "clear learned words" in the settings wipes this too.
 */
class TokenStore(private val dir: File) {
    /** Insertion order is recency: the last entry is the most recently used. */
    private val counts = LinkedHashMap<String, Int>()
    private var dirty = 0
    private var seenEpoch = epoch

    private val file get() = File(dir, FILE)

    private var loaded = false

    @Synchronized private fun sync() {
        if (seenEpoch != epoch) { counts.clear(); dirty = 0; seenEpoch = epoch; if (loaded) readFile() }
    }

    private fun readFile() {
        runCatching {
            if (file.exists()) file.forEachLine { l ->
                val p = l.split('\t')
                if (p.size == 2 && learnable(p[0])) counts[p[0]] = p[1].toIntOrNull() ?: 1
            }
        }
    }

    @Synchronized fun load() { sync(); readFile(); loaded = true }

    @Synchronized fun learn(token: String, weight: Int = 1) {
        sync()
        if (!learnable(token)) return
        val c = (counts.remove(token) ?: 0) + weight
        counts[token] = c
        while (counts.size > MAX) {
            // drop the oldest token that was only typed once, else simply the oldest
            var victim: String? = null
            for (e in counts.entries) { if (victim == null) victim = e.key; if (e.value <= 1) { victim = e.key; break } }
            if (victim == null) break
            counts.remove(victim)
        }
        if (++dirty >= 10) save()
    }

    /** Stored tokens that start with [prefix] (ignoring case), most used first, then most recent; never [prefix] itself. */
    @Synchronized fun matches(prefix: String, n: Int): List<String> {
        sync()
        if (prefix.isEmpty() || counts.isEmpty()) return emptyList()
        val out = ArrayList<Map.Entry<String, Int>>()
        for (e in counts.entries) if (e.key.length > prefix.length && e.key.startsWith(prefix, ignoreCase = true)) out += e
        // entries are oldest → newest, so reversing first makes the stable sort prefer recent ones on ties
        return out.asReversed().sortedByDescending { it.value }.take(n).map { it.key }
    }

    @Synchronized fun contains(token: String): Boolean { sync(); return counts.containsKey(token) }

    @Synchronized fun save() {
        if (dirty == 0) return
        dirty = 0
        val text = counts.entries.joinToString("\n") { "${it.key}\t${it.value}" }
        val target = file
        val gen = synchronized(fileLock) { fileGen }
        Thread {
            // under the same lock as clear / import, and dropped when one of them happened since: an old save never brings cleared data back
            synchronized(fileLock) {
                if (gen != fileGen) return@synchronized
                runCatching {
                    val tmp = File(target.parentFile, target.name + ".tmp")
                    tmp.writeText(text)
                    if (!tmp.renameTo(target)) { target.delete(); tmp.renameTo(target) }
                }
            }
        }.start()
    }

    @Synchronized fun clear() {
        counts.clear(); dirty = 0
        synchronized(fileLock) { fileGen++; runCatching { file.delete() } }
    }

    companion object {
        const val FILE = "tokens.tsv"
        private const val MAX = 1500
        /** Bumped by [clearAll] so a keyboard that is already running forgets its in-memory copy too. */
        @Volatile private var epoch = 0
        private val fileLock = Any()
        private var fileGen = 0

        fun clearAll(dir: File) { synchronized(fileLock) { fileGen++; runCatching { File(dir, FILE).delete() } }; epoch++ }

        /** The tokens file was replaced (import): running keyboards read it again. */
        fun reloadAll() { synchronized(fileLock) { fileGen++ }; epoch++ }

        private val OPEN = charArrayOf('(', '[', '{', '"', '\'', '“', '‘', '«', '<')
        private val CLOSE = charArrayOf('.', ',', '!', '?', '؟', '،', ';', '؛', ':', ')', ']', '}', '"', '\'', '”', '’', '»', '>', '…')

        /** Letters, apostrophes, Arabic marks: what a plain word is made of. */
        private fun letterish(c: Char) = c.isLetter() || c == '\'' || c == '’' || c in 'ً'..'ْ' || c in '\u0653'..'\u0655' || c == '\u0670' || c == 'ـ'

        /** A whitespace-free chunk without the quotes, brackets and sentence punctuation around it. */
        fun clean(raw: String): String = raw.trimStart(*OPEN).trimEnd(*CLOSE)

        /** True for a word the dictionary handles (letters only), false for anything with a digit or symbol in it. */
        fun isPlainWord(t: String) = t.all { letterish(it) }

        /** Worth remembering: 2–64 characters, has a letter or digit, and is not just a word. */
        fun learnable(t: String): Boolean =
            t.length in 2..64 && t.none { it.isWhitespace() } && t.any { it.isLetterOrDigit() } && !isPlainWord(t)
    }
}
