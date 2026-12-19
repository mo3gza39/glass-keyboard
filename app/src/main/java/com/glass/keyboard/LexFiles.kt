package com.glass.keyboard

import android.content.Context
import com.glass.keyboard.lex.LexPack
import com.glass.keyboard.lex.LexReader
import java.io.File

/**
 * The prebuilt word lists ship packed in the app (assets/lex_<lang>.pack, [LexPack]). Each is unpacked once per app version into
 * the app's own no-backup folder and mapped from there, so its pages are shared with the system's file cache instead of
 * living on the keyboard's heap.
 */
object LexFiles {
    fun open(ctx: Context, lang: String): LexReader {
        val dir = File(ctx.noBackupFilesDir, "lex").apply { mkdirs() }
        val stamp = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime }.getOrDefault(0L)
        val f = File(dir, "lex_${lang}_$stamp.bin")
        synchronized(this) {
            if (!f.exists()) {
                // an older version's file: a keyboard still running from it keeps its mapping after the delete
                dir.listFiles()?.filter { it.name.startsWith("lex_${lang}_") }?.forEach { it.delete() }
                val tmp = File(dir, f.name + ".tmp")
                ctx.assets.open("lex_$lang.pack").use { i -> LexPack.unpack(i.buffered(1 shl 16), tmp) }
                if (!tmp.renameTo(f)) error("could not unpack lex_$lang.bin")
            }
        }
        return runCatching { LexReader.map(f) }.getOrElse { f.delete(); throw it }
    }

    /** Number of words in [lang]'s list, from the file's header, without unpacking it. */
    fun wordCount(ctx: Context, lang: String): Int? = runCatching {
        ctx.assets.open("lex_$lang.pack").use { LexReader.wordCount(it) }
    }.getOrNull()
}
