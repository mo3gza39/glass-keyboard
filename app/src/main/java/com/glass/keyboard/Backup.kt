package com.glass.keyboard

import java.io.File

/**
 * Export / import of everything the keyboard learned: words, word pairs, triples and the numbers/symbols it remembers.
 * One plain text file: a header line, then "@@ name" followed by that file's lines. Importing merges (the larger count of
 * an entry wins), so importing the same file twice changes nothing.
 */
object Backup {
    const val HEADER = "#glass-keyboard-backup 1"
    const val FILE_NAME = "glass-keyboard-backup.txt"
    private val NAME = Regex("(learned|bigram|trigram)_(ar|en|fr|es|de)\\.tsv|tokens\\.tsv")

    private fun names(): List<String> =
        Prefs.ALL_LANGS.flatMap { l -> listOf("learned", "bigram", "trigram").map { "${it}_$l.tsv" } } + TokenStore.FILE

    fun export(dir: File): String = buildString {
        append(HEADER).append('\n')
        for (n in names()) {
            val f = File(dir, n)
            if (!f.exists()) continue
            val text = f.readText().trim()
            if (text.isEmpty()) continue
            append("@@ ").append(n).append('\n').append(text).append('\n')
        }
    }

    /** Merges the backup into [dir]; returns how many entries the backup brought, or -1 if it is not one of our backups. */
    fun import(dir: File, text: String): Int {
        val lines = text.lineSequence().toList()
        if (lines.firstOrNull()?.trim() != HEADER) return -1
        val sections = LinkedHashMap<String, ArrayList<String>>()
        var cur: ArrayList<String>? = null
        for (l in lines.drop(1)) {
            if (l.startsWith("@@ ")) {
                val n = l.substring(3).trim()
                cur = if (NAME.matches(n)) sections.getOrPut(n) { ArrayList() } else null
            } else if (cur != null && l.isNotBlank()) cur.add(l)
        }
        var count = 0
        // under the keyboards' file locks: a save that was waiting can't write over what is being merged here
        Dictionary.withFiles { TokenStore.withFiles {
        for ((name, rows) in sections) {
            val merged = LinkedHashMap<String, Int>()
            fun read(l: String): Boolean {
                val i = l.lastIndexOf('\t')
                if (i <= 0) return false
                val c = l.substring(i + 1).trim().toIntOrNull() ?: return false
                val k = l.substring(0, i)
                merged[k] = maxOf(merged[k] ?: 0, c)
                return true
            }
            val f = File(dir, name)
            if (f.exists()) f.forEachLine { read(it) }
            rows.forEach { if (read(it)) count++ }   // only what the backup brought counts, not what was already here
            // next to the file, then renamed over it: an import cut in the middle never leaves half a file
            val tmp = File(dir, "$name.tmp")
            tmp.writeText(merged.entries.joinToString("\n") { "${it.key}\t${it.value}" })
            moveOver(tmp, f)
        }
        } }
        // keyboards that are already running pick the merged files up
        Dictionary.reloadAll(); TokenStore.reloadAll()
        return count
    }
}

/**
 * Puts [tmp] in place of [f]. A rename replaces the file in one step; if it fails, the text is copied over [f] instead.
 * (It used to delete [f] first: a failure in between lost the file.)
 */
internal fun moveOver(tmp: java.io.File, f: java.io.File) {
    if (tmp.renameTo(f)) return
    tmp.copyTo(f, overwrite = true)
    tmp.delete()
}
