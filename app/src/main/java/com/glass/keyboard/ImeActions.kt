package com.glass.keyboard

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.view.KeyEvent
import android.view.inputmethod.InputMethodManager
import android.widget.Toast

/* The toolbar and ⋯ panel actions, opening the settings, and sending a GIF into the app. */

/** Runs a toolbar / ⋯ panel action. */
internal fun GlassIME.runTool(id: String, fromPanel: Boolean) {
    sounds.play('k')
    val ic = currentInputConnection
    fun key(code: Int, meta: Int = 0) {
        val t = SystemClock.uptimeMillis()
        ic?.sendKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0, meta))
        ic?.sendKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0, meta))
    }
    val ctrl = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
    when (id) {
        // a panel button opens its panel, and the same button closes it again
        "settings", "clip", "emoji", "more", "gif", "size" -> Mode.forTool(id)?.let { showMode(if (mode == it) Mode.KEYS else it) }
        "translate" -> {
            tr.toggle()
            if (mode != Mode.KEYS) showMode(Mode.KEYS)
            shift = 0; updateShiftAuto(); rebuildLayout(); updateSuggestions()
        }
        "incognito" -> {
            incognito = !incognito
            kv.incognitoTint = incognito || autoIncognito
            bar.incognito = incognito || autoIncognito
            clip.refresh()
            Toast.makeText(this, if (incognito) this.getString(R.string.incognito_is_on_no_learning_nothing) else this.getString(R.string.incognito_is_off), Toast.LENGTH_SHORT).show()
        }
        "toggle_sugg" -> onToggleSuggestions()
        "switch" -> getSystemService(InputMethodManager::class.java)?.showInputMethodPicker()
        "select_all" -> ic?.performContextMenuAction(android.R.id.selectAll)
        "copy" -> { ic?.performContextMenuAction(android.R.id.copy); if (fromPanel) showMode(Mode.KEYS) }
        "cut" -> { ic?.performContextMenuAction(android.R.id.cut); if (fromPanel) showMode(Mode.KEYS) }
        "paste" -> { ic?.performContextMenuAction(android.R.id.paste); if (fromPanel) showMode(Mode.KEYS) }
        // "back a character" / "start of the line" follow the writing direction: right to left in Arabic, so the same tool
        // presses the key on the other side (and its arrow is drawn the other way round)
        "home" -> if (tr.on) { tr.ed.setCursor(0); tr.refreshCaret() } else key(if (isLatin) KeyEvent.KEYCODE_MOVE_HOME else KeyEvent.KEYCODE_MOVE_END)
        "end" -> if (tr.on) { tr.ed.setCursor(tr.ed.length); tr.refreshCaret() } else key(if (isLatin) KeyEvent.KEYCODE_MOVE_END else KeyEvent.KEYCODE_MOVE_HOME)
        "left" -> moveCursorBy(-1)    // "حرف لورا": one character towards the start of the text
        "right" -> moveCursorBy(1)    // "حرف لقدام": one character towards the end
        "undo" -> key(KeyEvent.KEYCODE_Z, ctrl)
        "redo" -> key(KeyEvent.KEYCODE_Y, ctrl)
        "theme" -> {
            // "auto" (follow the phone's day / night) is part of the round: it used to be dropped for good after one tap
            val order = listOf("auto", "light", "dark", "glass", "liquid")
            val cur = prefs.getString(Prefs.THEME, "auto") ?: "auto"
            val next = order[(order.indexOf(cur).coerceAtLeast(0) + 1) % order.size]
            prefs.edit().putString(Prefs.THEME, next).apply()
            applyTheme(); rebuildLayout(); showMode(mode)
            val name = mapOf("auto" to R.string.follow_device, "light" to R.string.light, "dark" to R.string.dark, "glass" to R.string.glass)[next]
            Toast.makeText(this, name?.let { getString(it) } ?: "Liquid", Toast.LENGTH_SHORT).show()
        }
        "app_settings" -> openSettings()
        "hide" -> requestHideSelf(0)
    }
    refreshToolbar()
    updateSuggestions()
}

/** Opens the settings, on [page] if given. */
internal fun GlassIME.openSettings(page: SettingsPage? = null) {
    startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        .apply { if (page != null) putExtra(SettingsActivity.EXTRA_PAGE, page.name) })
    requestHideSelf(0)
}

/** Downloads the GIF, then hands it to the app as an image; apps that can't take one get the link, which chats unfold. */
internal fun GlassIME.sendGif(item: GifItem) {
    Toast.makeText(this, this.getString(R.string.loading_the_gif), Toast.LENGTH_SHORT).show()
    scope.launch {
        val f = withContext(Dispatchers.IO) { runCatching { GifApi.download(this@sendGif, item) }.getOrNull() }
        if (f == null) { Toast.makeText(this@sendGif, this@sendGif.getString(R.string.couldn_t_load_the_gif), Toast.LENGTH_SHORT).show(); return@launch }
        if (!commitGif(f, item)) { commit(item.page + " "); updateSuggestions() }
    }
}

internal fun GlassIME.commitGif(f: java.io.File, item: GifItem): Boolean {
    if (Build.VERSION.SDK_INT < 25) return false
    val ic = currentInputConnection ?: return false
    val info = currentInputEditorInfo ?: return false
    val types = androidx.core.view.inputmethod.EditorInfoCompat.getContentMimeTypes(info)
    if (types.none { it == "image/gif" || it == "image/*" || it == "*/*" }) return false
    return runCatching {
        val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.gifs", f)
        val content = android.view.inputmethod.InputContentInfo(uri, android.content.ClipDescription("gif", arrayOf("image/gif")), android.net.Uri.parse(item.page))
        ic.commitContent(content, android.view.inputmethod.InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null)
    }.getOrDefault(false)
}
