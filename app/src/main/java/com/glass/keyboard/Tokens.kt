package com.glass.keyboard

import java.io.File

/**
 * Remembers what the word list can't: the email addresses you type, and phone numbers written with their country
 * code (+20…, 0020…). Typed once, they are offered again as soon as their start is typed.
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
            // what an older version learned is filtered again by today's rules: card numbers learned before are dropped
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
            for (e in counts.entries) {
                if (e.key == token) continue   // never the one just learned
                if (victim == null) victim = e.key
                if (e.value <= 1) { victim = e.key; break }
            }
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

    /** Email addresses you typed before that start with [prefix] (any, when it is empty), most used first. */
    @Synchronized fun emails(prefix: String, n: Int): List<String> {
        sync()
        val out = ArrayList<Map.Entry<String, Int>>()
        for (e in counts.entries) if (EmailSuggest.isEmail(e.key) && e.key.startsWith(prefix, ignoreCase = true)) out += e
        return out.asReversed().sortedByDescending { it.value }.take(n).map { it.key }
    }

    @Synchronized fun contains(token: String): Boolean { sync(); return counts.containsKey(token) }

    @Synchronized fun save() {
        val gen = fileGen
        sync()   // after an import or a clear the copy in memory is stale: it must not be written over the new file
        if (dirty == 0) return
        dirty = 0
        val text = counts.entries.joinToString("\n") { "${it.key}\t${it.value}" }
        val target = file
        Background.run(io) {
            // under the same lock as clear / import, and dropped when one of them happened since: an old save never brings cleared data back
            synchronized(fileLock) {
                if (gen != fileGen) return@synchronized
                runCatching {
                    val tmp = File(target.parentFile, target.name + ".tmp")
                    tmp.writeText(text)
                    if (!tmp.renameTo(target)) { target.delete(); tmp.renameTo(target) }
                }
            }
        }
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
        @Volatile private var fileGen = 0
        /** One writer: saves land in the order they were made. */
        private val io = Background.serial()

        fun clearAll(dir: File) { synchronized(fileLock) { fileGen++; runCatching { File(dir, FILE).delete() } }; epoch++ }

        /** Arabic-Indic and Persian digits as 0-9, so a number is checked the same whichever digits it was typed in. */
        fun normalizeDigits(s: String): String = buildString(s.length) {
            for (c in s) append(when (c) { in '٠'..'٩' -> '0' + (c - '٠'); in '۰'..'۹' -> '0' + (c - '۰'); else -> c })
        }

        /**
         * Once, on the first start of Build 7: older versions learned any number (PINs, codes, local numbers, card numbers in
         * the oldest ones). Only what is still worth remembering stays: email addresses and international phone numbers.
         */
        fun purgeNumbersOnce(dir: File) {
            synchronized(fileLock) {
                fileGen++
                runCatching {
                    val f = File(dir, FILE)
                    if (!f.exists()) return@runCatching
                    val kept = f.readLines().filter { l -> learnable(l.substringBefore('\t')) }
                    val tmp = File(dir, "$FILE.tmp")
                    tmp.writeText(kept.joinToString("\n"))
                    if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
                }
            }
            epoch++
        }

        /** The tokens file was replaced (import): running keyboards read it again. */
        fun reloadAll() { synchronized(fileLock) { fileGen++ }; epoch++ }

        /** For writing the tokens file from outside (import): saves prepared before it are dropped, none can land in the middle. */
        fun <T> withFiles(block: () -> T): T = synchronized(fileLock) { fileGen++; block() }

        private val OPEN = charArrayOf('(', '[', '{', '"', '\'', '“', '‘', '«', '<')
        private val CLOSE = charArrayOf('.', ',', '!', '?', '؟', '،', ';', '؛', ':', ')', ']', '}', '"', '\'', '”', '’', '»', '>', '…')

        /** Letters, apostrophes, Arabic marks: what a plain word is made of. */
        private fun letterish(c: Char) = c.isLetter() || c == '\'' || c == '’' || c in 'ً'..'ْ' || c in '\u0653'..'\u0655' || c == '\u0670' || c == 'ـ'

        private val PAIR = mapOf(')' to '(', ']' to '[', '}' to '{', '>' to '<', '»' to '«', '”' to '“', '’' to '‘')

        /**
         * A whitespace-free chunk without the quotes, brackets and sentence punctuation around it. A closing bracket whose
         * opening one is inside stays: "f(x)," -> "f(x)", while "(0100)" -> "0100".
         */
        fun clean(raw: String): String {
            var s = raw.trimStart(*OPEN)
            while (s.isNotEmpty()) {
                val c = s.last()
                if (c !in CLOSE) break
                val open = PAIR[c]
                if (open != null && s.dropLast(1).contains(open)) break
                s = s.dropLast(1)
            }
            return s
        }

        /** True for a word the dictionary handles (letters only), false for anything with a digit or symbol in it. */
        fun isPlainWord(t: String) = t.all { letterish(it) }

        /**
         * Worth remembering: an email address, or a phone number written with its country code (+20… or 0020…). Nothing
         * else is kept: other numbers (codes, amounts, local numbers, card numbers) may be private and are never stored.
         * A card number never starts with + or 00, so the phone rule cannot take one in.
         */
        fun learnable(t: String): Boolean =
            t.length in 5..64 && t.none { it.isWhitespace() } && (EmailSuggest.isEmail(t) || isIntlPhone(t))

        /** "+201001234567", "00201001234567", "+20-100-123-4567": a country code, then 8 to 15 digits in all. */
        fun isIntlPhone(t: String): Boolean {
            val s = normalizeDigits(t).filter { it !in "-.()" }
            val digits = when { s.startsWith("+") -> s.drop(1); s.startsWith("00") -> s.drop(2); else -> return false }
            return digits.length in 8..15 && digits.all { it in '0'..'9' } && digits[0] != '0'
        }

        /**
         * 13 to 19 digits (with or without - or . between groups) that pass the Luhn check a card number has: such a number
         * is never stored, whatever field it was typed in.
         */
        fun looksLikeCard(t: String): Boolean {
            val digits = normalizeDigits(t).filter { it != '-' && it != '.' }
            if (digits.length !in 13..19 || !digits.all { it in '0'..'9' }) return false
            var sum = 0
            for ((i, c) in digits.reversed().withIndex()) {
                var d = c - '0'
                if (i % 2 == 1) { d *= 2; if (d > 9) d -= 9 }
                sum += d
            }
            return sum % 10 == 0
        }
    }
}
