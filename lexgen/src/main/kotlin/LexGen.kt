import com.glass.keyboard.lex.LexBuilder
import com.glass.keyboard.lex.LexPack
import java.io.File
import java.util.zip.GZIPInputStream

/**
 * lexgen OUT_DIR SOURCE_DIR... — writes OUT_DIR/lex_<lang>.pack (see [LexPack]) for every language that has a word list in a source dir.
 * Word list: dict_<lang>.tsv.gz, .tsv or .txt ("word<TAB>freq[<TAB>A|B]"); shipped word pairs and triples:
 * ngrams_<lang>.tsv.gz or .tsv. A later source dir overrides an earlier one, file by file (an edition's own lists).
 * own_<lang>.txt ("word<TAB>freq"), in any source dir, adds an edition's own words to the list instead of replacing it:
 * each new word goes in where the list's counts fall below its count, and is always suggested (tier A).
 */
fun main(args: Array<String>) {
    val out = File(args[0]).apply { mkdirs() }
    val dirs = args.drop(1).map(::File)
    fun find(name: String): File? = dirs.reversed().flatMap { d -> listOf("$name.tsv.gz", "$name.tsv", "$name.txt").map { File(d, it) } }.firstOrNull { it.isFile }
    fun lines(f: File?): Sequence<String> = f?.let { (if (it.name.endsWith(".gz")) GZIPInputStream(it.inputStream()) else it.inputStream()).bufferedReader().lineSequence() } ?: emptySequence()
    for (lang in listOf("ar", "en", "fr", "es", "de")) {
        val dict = find("dict_$lang") ?: continue
        val t = System.nanoTime()
        val own = dirs.map { File(it, "own_$lang.txt") }.filter { it.isFile }.flatMap { lines(it).toList() }
        val words = if (own.isEmpty()) lines(dict) else withOwn(lines(dict).toList(), own).asSequence()
        val bytes = LexBuilder.fromText(lang, words, lines(find("ngrams_$lang"))).build()
        val packed = LexPack.pack(bytes)
        File(out, "lex_$lang.pack").writeBytes(packed)
        if (own.isNotEmpty()) println("lex_$lang: ${own.size} own words")
        println("lex_$lang: ${bytes.size / 1024} KB, packed ${packed.size / 1024} KB, from ${dict.name} in ${(System.nanoTime() - t) / 1_000_000} ms")
    }
}

/**
 * [list] with the [own] words merged in by count; a listed word that was only known (tier B) is made suggestible.
 * A word that is listed with other capitals (own cairo, listed Cairo) is the same word and keeps the list's spelling.
 */
fun withOwn(list: List<String>, own: List<String>): List<String> {
    val add = LinkedHashMap<String, Int>()
    for (l in own) { val p = l.split('\t'); if (p[0].isNotBlank()) add.putIfAbsent(p[0].trim(), p.getOrNull(1)?.trim()?.toIntOrNull() ?: 150) }
    val low = add.entries.groupBy({ it.key.lowercase() }, { it.value }).mapValues { it.value.max() }
    val known = list.mapTo(HashSet()) { it.substringBefore('\t').lowercase() }
    val out = ArrayList<String>(list.size + add.size)
    val pending = add.entries.filter { it.key.lowercase() !in known }.sortedByDescending { it.value }.toMutableList()
    for (l in list) {
        val p = l.split('\t')
        val f = p.getOrNull(1)?.trim()?.toIntOrNull() ?: 1
        while (pending.isNotEmpty() && pending[0].value > f) { val e = pending.removeAt(0); out += "${e.key}\t${e.value}\tA" }
        val mine = low[p[0].lowercase()]
        out += if (mine != null) "${p[0]}\t${maxOf(f, mine)}\tA" else l
    }
    pending.forEach { out += "${it.key}\t${it.value}\tA" }
    return out
}

