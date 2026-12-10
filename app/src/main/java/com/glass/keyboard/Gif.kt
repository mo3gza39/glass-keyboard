package com.glass.keyboard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** One GIF: a small still picture for the grid, a small animated file to send, and its web page (used as a link when an app can't take the file). */
class GifItem(val id: String, val preview: String, val send: String, val page: String)

class GifException(val reason: String) : Exception(reason)

/**
 * GIFs come from GIPHY with the user's own free API key (Tenor's API was closed in June 2026).
 * The grid only loads tiny still previews, one request per search, nothing animates until it is sent.
 */
object GifApi {
    private const val BASE = "https://api.giphy.com/v1/gifs"

    fun fetch(key: String, query: String?, lang: String): List<GifItem> {
        val q = query?.trim().orEmpty()
        val url = if (q.isEmpty()) "$BASE/trending?api_key=$key&limit=30&rating=pg-13"
        else "$BASE/search?api_key=$key&q=${URLEncoder.encode(q, "UTF-8")}&limit=30&rating=pg-13&lang=$lang"
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 6000; c.readTimeout = 8000
        var ok = false
        try {
            when (c.responseCode) {
                200 -> {}
                401, 403 -> throw GifException("key")
                429 -> throw GifException("limit")
                else -> throw GifException("net")
            }
            return parse(c.inputStream.bufferedReader().use { it.readText() }).also { ok = true }
        } finally { c.disconnect(); NetLog.log(url, NetLog.Kind.GIF_SEARCH, ok, q.length) }
    }

    fun parse(json: String): List<GifItem> {
        val data = JSONObject(json).optJSONArray("data") ?: return emptyList()
        val out = ArrayList<GifItem>()
        for (i in 0 until data.length()) {
            val o = data.optJSONObject(i) ?: continue
            val img = o.optJSONObject("images") ?: continue
            fun url(vararg names: String): String? { for (n in names) { val u = img.optJSONObject(n)?.optString("url"); if (!u.isNullOrEmpty()) return u }; return null }
            val preview = url("fixed_width_still", "fixed_width_small_still", "fixed_width_small") ?: continue
            val send = url("fixed_width", "downsized", "original") ?: continue
            out += GifItem(o.optString("id"), preview, send, o.optString("url").ifEmpty { send })
        }
        return out
    }

    /** Downloads [item]'s GIF into the cache folder (never more than 4 MB) and drops files older than two hours. */
    fun download(ctx: Context, item: GifItem): File {
        val dir = File(ctx.cacheDir, "gif").apply { mkdirs() }
        dir.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 2 * 3600_000L) it.delete() }
        val f = File(dir, "${item.id.filter { it.isLetterOrDigit() }.ifEmpty { "gif" }}.gif")
        if (f.exists() && f.length() > 0) return f
        // written to a side file and renamed when complete: a download cut in the middle left a broken GIF that was sent from then on
        val part = File(dir, f.name + ".part")
        val c = URL(item.send).openConnection() as HttpURLConnection
        c.connectTimeout = 6000; c.readTimeout = 10000
        try {
            if (c.responseCode != 200) throw GifException("net")
            c.inputStream.use { i -> part.outputStream().use { o ->
                val buf = ByteArray(16 * 1024); var total = 0
                while (true) { val n = i.read(buf); if (n < 0) break; total += n; if (total > 4_000_000) throw GifException("big"); o.write(buf, 0, n) }
            } }
            if (!part.renameTo(f)) throw GifException("net")
            NetLog.log(item.send, NetLog.Kind.GIF_SEND, true)
        } catch (e: Exception) { part.delete(); NetLog.log(item.send, NetLog.Kind.GIF_SEND, false); throw e } finally { c.disconnect() }
        return f
    }
}

/** Tiny image loader for the preview grid: 3 threads, an in-memory cache, nothing on disk. */
object GifImages {
    private val cache = object : LruCache<String, Bitmap>(6 * 1024 * 1024) { override fun sizeOf(k: String, v: Bitmap) = v.byteCount }
    private val pool = Background.parallel(3)
    private val main = Handler(Looper.getMainLooper())

    fun load(url: String, into: ImageView) {
        into.tag = url
        cache.get(url)?.let { into.setImageBitmap(it); return }
        into.setImageDrawable(null)
        Background.run(pool) {
            val bmp = runCatching {
                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = 5000; c.readTimeout = 6000
                try { c.inputStream.use { BitmapFactory.decodeStream(it) } } finally { c.disconnect() }
            }.getOrNull()
            NetLog.log(url, NetLog.Kind.GIF_PREVIEW, bmp != null)
            if (bmp != null) { cache.put(url, bmp); main.post { if (into.tag == url) into.setImageBitmap(bmp) } }
        }
    }
}
