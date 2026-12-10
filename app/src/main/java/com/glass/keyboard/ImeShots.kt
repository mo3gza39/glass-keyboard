package com.glass.keyboard

import android.content.Intent
import android.os.Build
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/* Screenshots in the keyboard: the one waiting in the strip, sending it, and opening the editor. */

/** Screenshots can show here: switched on, allowed, not in incognito or a password field, not in our own screens. */
internal fun GlassIME.shotsShown() = Shots.enabled(prefs) && !privateMode() && Shots.allowed(this) &&
    currentInputEditorInfo?.packageName != packageName   // not in the keyboard's own screens (the editor's text box)

/** Looks for a screenshot to offer in the strip (off the main thread), then shows it. */
internal fun GlassIME.refreshShot(opening: Boolean = false) {
    if (!shotsShown()) { if (shotOffer != null) { shotOffer = null; bar.shotThumb = null; updateSuggestions() }; return }
    val px = (resources.displayMetrics.widthPixels * 0.12f).toInt().coerceAtLeast(64)
    scope.launch {
        val found = withContext(Dispatchers.IO) { Shots.offerFor(this@refreshShot, opening)?.let { it to Shots.thumb(this@refreshShot, it, px) } }
        shotOffer = found?.first
        bar.shotThumb = found?.second
        updateSuggestions()
    }
}

/**
 * While the keyboard is open, a screenshot taken now shows up at once: in the strip (it slides in where the suggestions
 * are) and, with the clipboard open, among its recent items. Only the picture list is watched, and only with permission.
 */
internal fun GlassIME.watchShots(on: Boolean) {
    shotWatch?.let { runCatching { contentResolver.unregisterContentObserver(it) } }
    shotWatch = null
    if (!on || !shotsShown()) return
    val h = android.os.Handler(android.os.Looper.getMainLooper())
    val again = Runnable {
        val before = shotOffer?.id
        refreshShot()
        if (mode == Mode.CLIP && root != null) h.postDelayed({ if (mode == Mode.CLIP && shotOffer?.id != before) showMode(Mode.CLIP) }, 400)
    }
    shotWatch = object : android.database.ContentObserver(h) {
        override fun onChange(selfChange: Boolean) { h.removeCallbacks(again); h.postDelayed(again, 700) }   // a screenshot is written in a few steps
    }.also { runCatching { contentResolver.registerContentObserver(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, it) } }
}

/** Sends [s]: straight into the chat when the app takes pictures from the keyboard, else through the share menu. */
internal fun GlassIME.sendShot(s: Shot) {
    sounds.play('k')
    scope.launch {
        val accepted = currentInputEditorInfo?.let { androidx.core.view.inputmethod.EditorInfoCompat.getContentMimeTypes(it) } ?: emptyArray()
        val ready = withContext(Dispatchers.IO) {
            runCatching {
                val (f, type) = Shots.fileToSend(this@sendShot, s)
                val want = if (Build.VERSION.SDK_INT >= 25) Shots.typeFor(type, accepted) else null
                when (want) { null -> Triple(f, type, false); type -> Triple(f, type, true); else -> Triple(Shots.asPng(f), want, true) }
            }.getOrNull()
        }
        if (ready == null) { Toast.makeText(this@sendShot, R.string.shots_failed, Toast.LENGTH_SHORT).show(); return@launch }
        val (f, type, inline) = ready
        val sent = inline && commitImage(f, type)
        if (!sent) runCatching { Shots.share(this@sendShot, f, type) }.onFailure { Toast.makeText(this@sendShot, R.string.shots_failed, Toast.LENGTH_SHORT).show(); return@launch }
        Shots.done(this@sendShot, s)
        if (shotOffer?.id == s.id) { shotOffer = null; bar.shotThumb = null }
        if (mode == Mode.CLIP) showMode(Mode.KEYS)
        updateSuggestions()
        refreshShot()
    }
}

/** Hands the picture [f] to the app being typed in, as a picture (like a GIF). */
internal fun GlassIME.commitImage(f: java.io.File, type: String): Boolean {
    if (Build.VERSION.SDK_INT < 25) return false
    val ic = currentInputConnection ?: return false
    return runCatching {
        val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.gifs", f)
        val content = android.view.inputmethod.InputContentInfo(uri, android.content.ClipDescription("screenshot", arrayOf(type)), null)
        ic.commitContent(content, android.view.inputmethod.InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null)
    }.getOrDefault(false)
}

/** Opens the editor (crop, pixelate, text, pen) on [s]; when you are done it waits in the strip, ready to send. */
internal fun GlassIME.editShot(s: Shot) {
    sounds.play('k')
    startActivity(Intent(this, ShotEditActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        .putExtra(ShotEditActivity.EXTRA_ID, s.id).putExtra(ShotEditActivity.EXTRA_URI, s.uri.toString()))
    requestHideSelf(0)
}

/** ✕ on the screenshot in the strip: it won't be offered again. */
internal fun GlassIME.dismissShot() {
    val s = shotOffer ?: return
    sounds.play('k')
    Shots.done(this, s)
    shotOffer = null; bar.shotThumb = null
    updateSuggestions()
}

/** Asks for the photos permission (from the clipboard's "show screenshots here"). */
internal fun GlassIME.askShotsPermission() {
    startActivity(Intent(this, ShotPermissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
