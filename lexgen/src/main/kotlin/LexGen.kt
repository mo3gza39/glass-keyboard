import com.glass.keyboard.lex.LexBuilder
import com.glass.keyboard.lex.LexPack
import java.io.File
import java.util.zip.GZIPInputStream

/**
 * lexgen OUT_DIR SOURCE_DIR... — writes OUT_DIR/lex_<lang>.pack (see [LexPack]) for every language that has a word list in a source dir.
 * Word list: dict_<lang>.tsv.gz, .tsv or .txt ("word<TAB>freq[<TAB>A|B]"); shipped word pairs and triples:
 * ngrams_<lang>.tsv.gz or .tsv. A later source dir overrides an earlier one, file by file (an edition's own lists).
 */
fun main(args: Array<String>) {
    val out = File(args[0]).apply { mkdirs() }
    val dirs = args.drop(1).map(::File)
    fun find(name: String): File? = dirs.reversed().flatMap { d -> listOf("$name.tsv.gz", "$name.tsv", "$name.txt").map { File(d, it) } }.firstOrNull { it.isFile }
    fun lines(f: File?): Sequence<String> = f?.let { (if (it.name.endsWith(".gz")) GZIPInputStream(it.inputStream()) else it.inputStream()).bufferedReader().lineSequence() } ?: emptySequence()
    for (lang in listOf("ar", "en", "fr", "es", "de")) {
        val dict = find("dict_$lang") ?: continue
        val t = System.nanoTime()
        val bytes = LexBuilder.fromText(lang, lines(dict), lines(find("ngrams_$lang"))).build()
        val packed = LexPack.pack(bytes)
        File(out, "lex_$lang.pack").writeBytes(packed)
        println("lex_$lang: ${bytes.size / 1024} KB, packed ${packed.size / 1024} KB, from ${dict.name} in ${(System.nanoTime() - t) / 1_000_000} ms")
    }
}
