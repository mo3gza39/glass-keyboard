package com.glass.keyboard

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import android.widget.Toast
import java.io.File

/** A screenshot on the phone: its MediaStore id and address, and when it was saved (ms). */
class Shot(val id: Long, val uri: Uri, val added: Long)

/**
 * Screenshots in the keyboard: the newest one you haven't sent shows in the suggestion strip (Send / Edit / ✕) and the
 * last ones at the top of the clipboard. Only read with your permission (asked from the clipboard, never by itself),
 * only on the phone: nothing is uploaded, and nothing shows in incognito.
 */
object Shots {
    /** Screenshots older than this never show in the strip on their own. */
    const val STRIP_AGE = 24 * 3600_000L
    /** The strip offers a screenshot while the keyboard opens this many times; after that it's only in the Screenshots tab. */
    const val STRIP_OPENS = 2
    /** The newest screenshot also sits among the clipboard's recent items, this long after it was taken. */
    const val RECENT_AGE = 2 * 60_000L
    /** The clipboard's Screenshots tab: the last month's (at most [PANEL_MAX]). */
    const val PANEL_AGE = 30L * 24 * 3600_000L
    const val PANEL_MAX = 60
    private const val SEEN_ID = "shots_seen_id"   // the screenshot the strip offered last, and how many times the keyboard
    private const val SEEN_N = "shots_seen_n"     // opened with it there
    private const val DONE = "shots_done"      // the newest screenshot sent or dismissed (its id)
    private const val OFFER = "shots_offer"    // a screenshot you just edited: offered first, until sent or dismissed

    fun permission() = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
    fun allowed(c: Context) = c.checkSelfPermission(permission()) == PackageManager.PERMISSION_GRANTED
    fun enabled(p: SharedPreferences) = p.getBoolean(Prefs.SHOTS, true)

    /** A picture in [folder] (its path on the phone) is a screenshot: only the Screenshots folder is read, never other pictures. */
    fun isScreenshot(folder: String?, @Suppress("UNUSED_PARAMETER") name: String? = null): Boolean {
        val f = folder.orEmpty().lowercase().replace('\\', '/')
        return f.split('/').any { it == "screenshots" || it == "screenshot" || it == "screen_shots" || it == "screen shots" }
    }

    /** The newest screenshots of the last [maxAge] ms, newest first (at most [limit]). Empty without the permission. */
    fun recent(c: Context, limit: Int, maxAge: Long, now: Long = System.currentTimeMillis()): List<Shot> {
        if (!allowed(c)) return emptyList()
        val col = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val folderCol = if (Build.VERSION.SDK_INT >= 29) MediaStore.Images.Media.RELATIVE_PATH else @Suppress("DEPRECATION") MediaStore.Images.Media.DATA
        val proj = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATE_ADDED, MediaStore.Images.Media.DISPLAY_NAME, folderCol)
        val out = ArrayList<Shot>()
        runCatching {
            // only the Screenshots folder is asked for (the filter below checks it again)
            c.contentResolver.query(col, proj, "${MediaStore.Images.Media.DATE_ADDED} >= ? AND $folderCol LIKE ?",
                arrayOf(((now - maxAge) / 1000).toString(), "%screen%shot%"),
                "${MediaStore.Images.Media.DATE_ADDED} DESC")?.use { cur ->
                var seen = 0
                while (cur.moveToNext() && out.size < limit && seen++ < 300) {
                    if (!isScreenshot(cur.getString(3), cur.getString(2))) continue
                    val id = cur.getLong(0)
                    out += Shot(id, ContentUris.withAppendedId(col, id), cur.getLong(1) * 1000)
                }
            }
        }
        return out
    }

    /** Which of [shots] (newest first) the strip offers: the one you just edited, else the newest one not sent or dismissed. */
    fun pick(shots: List<Shot>, done: Long, offer: Long, now: Long = System.currentTimeMillis()): Shot? =
        shots.firstOrNull { it.id == offer } ?: shots.firstOrNull { it.id > done && now - it.added <= STRIP_AGE }

    /**
     * The screenshot the strip offers now. [opening]: the keyboard is opening (it counts towards [STRIP_OPENS]); a screenshot
     * that shows up while the keyboard is open counts as one opening.
     */
    fun offerFor(c: Context, opening: Boolean = false): Shot? {
        val p = Prefs.of(c)
        val offer = p.getLong(OFFER, -1)
        val s = pick(recent(c, 12, STRIP_AGE), p.getLong(DONE, 0), offer) ?: return null
        if (s.id == offer) return s   // edited: waits until sent or dismissed
        var n = if (p.getLong(SEEN_ID, -1) == s.id) p.getInt(SEEN_N, 0) else 0
        if (opening || n == 0) { n++; p.edit().putLong(SEEN_ID, s.id).putInt(SEEN_N, n).apply() }
        return s.takeIf { n <= STRIP_OPENS }
    }

    /** [s] was sent or dismissed: it (and every older one) stops showing in the strip. */
    fun done(c: Context, s: Shot) {
        val p = Prefs.of(c)
        p.edit().putLong(DONE, maxOf(p.getLong(DONE, 0), s.id)).apply { if (p.getLong(OFFER, -1) == s.id) remove(OFFER) }.apply()
    }

    /** The edited [s] is waiting to be sent: it shows in the strip even if older ones were sent. */
    fun offer(c: Context, s: Shot) { Prefs.of(c).edit().putLong(OFFER, s.id).apply() }

    private fun dir(c: Context) = File(c.cacheDir, "shots").apply { mkdirs() }
    /** The edited version of screenshot [id] (written by the editor), if there is one. */
    fun edited(c: Context, id: Long) = File(dir(c), "edit-$id.png").takeIf { it.exists() && it.length() > 0 }
    fun editedFile(c: Context, id: Long) = File(dir(c), "edit-$id.png")

    /** Thumbnails for the strip and the clipboard (by screenshot id, edited ones by their file's time). */
    private val thumbs = object : LruCache<String, Bitmap>(4 * 1024 * 1024) { override fun sizeOf(k: String, v: Bitmap) = v.byteCount }

    /** A small picture of [s] (its edited version if any), about [px] wide. Read on a background thread. */
    fun thumb(c: Context, s: Shot, px: Int): Bitmap? {
        val ed = edited(c, s.id)
        val key = "${s.id}:${ed?.lastModified() ?: 0}:$px"
        thumbs.get(key)?.let { return it }
        val bmp = runCatching {
            if (ed != null) decode(px) { ed.inputStream() }
            else if (Build.VERSION.SDK_INT >= 29) c.contentResolver.loadThumbnail(s.uri, Size(px, px * 3), null)
            else decode(px) { c.contentResolver.openInputStream(s.uri)!! }
        }.getOrNull() ?: return null
        thumbs.put(key, bmp)
        return bmp
    }

    private fun decode(px: Int, open: () -> java.io.InputStream): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, o) }
        var s = 1
        while (o.outWidth / (s * 2) >= px) s *= 2
        return open().use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s }) }
    }

    /**
     * The file to send for [s]: the edited one, else a copy of the screenshot in the cache (an app can only be given our
     * own files). Copies older than a day are dropped. Returns the file and its type.
     */
    fun fileToSend(c: Context, s: Shot): Pair<File, String> {
        edited(c, s.id)?.let { return it to "image/png" }
        val d = dir(c)
        d.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 24 * 3600_000L) it.delete() }
        val type = c.contentResolver.getType(s.uri) ?: "image/png"
        val f = File(d, "shot-${s.id}." + if (type == "image/jpeg") "jpg" else type.substringAfter('/'))
        if (!f.exists() || f.length() == 0L) {
            val part = File(d, f.name + ".part")
            c.contentResolver.openInputStream(s.uri)!!.use { i -> part.outputStream().use { o -> i.copyTo(o) } }
            part.renameTo(f)
        }
        return f to type
    }

    /**
     * Which picture type to hand an app that takes [accepted] types, for a picture of [type]: the same one if it takes it,
     * else PNG if it takes that (the picture is converted), else null (it takes no pictures: the share menu opens).
     */
    fun typeFor(type: String, accepted: Array<String>): String? {
        fun takes(t: String) = accepted.any { it == t || it == "image/*" || it == "*/*" }
        return when { takes(type) -> type; takes("image/png") -> "image/png"; else -> null }
    }

    /** [f] converted to PNG (next to it), for an app that takes PNG but not JPEG. */
    fun asPng(f: File): File {
        val out = File(f.parentFile, f.nameWithoutExtension + ".png")
        if (out.exists() && out.length() > 0) return out
        val b = BitmapFactory.decodeFile(f.absolutePath) ?: return f
        out.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        b.recycle()
        return out
    }

    /** The phone's share menu for [f] (for apps that can't take a picture from the keyboard). */
    fun share(c: Context, f: File, type: String) {
        val uri = androidx.core.content.FileProvider.getUriForFile(c, "${c.packageName}.gifs", f)
        val send = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = ClipData.newRawUri("", uri) }
        c.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }
}

/** Only asks for the photos permission (a keyboard can't ask by itself), then closes. Opened from the clipboard. */
class ShotPermissionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Shots.allowed(this)) { finish(); return }
        requestPermissions(arrayOf(Shots.permission()), 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val ok = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
        Toast.makeText(this, if (ok) R.string.shots_allowed else R.string.shots_allow, Toast.LENGTH_LONG).show()
        finish()
    }
}
