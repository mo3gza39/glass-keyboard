package com.glass.keyboard

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.view.KeyEvent
import android.view.inputmethod.InputMethodManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast

/* The toolbar and ⋯ panel actions, opening the settings, and sending a GIF into the app. */

/** Runs a toolbar / ⋯ panel action. */
internal fun GlassIME.runTool(id: String, fromPanel: Boolean) {
    if (id != "voice") sounds.play('m')   // voice typing has its own start sound
    val ic = currentInputConnection
    fun key(code: Int, meta: Int = 0) {
        val t = SystemClock.uptimeMillis()
        ic?.sendKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0, meta))
        ic?.sendKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0, meta))
    }
    val ctrl = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
    when (id) {
        // a panel button opens its panel, and the same button closes it again
        "settings", "clip", "emoji", "more", "gif", "size", "calc" -> Mode.forTool(id)?.let { showMode(if (mode == it) Mode.KEYS else it) }
        "voice" -> voice.toggle()
        "translate" -> {
            if (cs.on) cs.close()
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
        "home" -> if (boxOn) { bx.ed.setCursor(0); bx.refreshCaret() } else moveToLineEdge(start = true)
        "end" -> if (boxOn) { bx.ed.setCursor(bx.ed.length); bx.refreshCaret() } else moveToLineEdge(start = false)
        "left" -> moveCursorBy(-1)    // "حرف لورا": one character towards the start of the text
        "right" -> moveCursorBy(1)    // "حرف لقدام": one character towards the end
        "undo" -> key(KeyEvent.KEYCODE_Z, ctrl)
        "redo" -> key(KeyEvent.KEYCODE_Y, ctrl)
        "theme" -> {
            // "auto" (follow the phone's day / night) is part of the round: it used to be dropped for good after one tap
            val order = listOf("auto", "light", "dark", "glass", "liquid", "material")
            val cur = prefs.getString(Prefs.THEME, "auto") ?: "auto"
            val next = order[(order.indexOf(cur).coerceAtLeast(0) + 1) % order.size]
            prefs.edit().putString(Prefs.THEME, next).apply()
            applyTheme(); rebuildLayout(); showMode(mode)
            val name = mapOf("auto" to R.string.follow_device, "light" to R.string.light, "dark" to R.string.dark, "glass" to R.string.glass, "material" to R.string.theme_material)[next]
            Toast.makeText(this, name?.let { getString(it) } ?: "Liquid", Toast.LENGTH_SHORT).show()
        }
        "one_hand" -> {
            // off → the side of the hand you used last (right by default) → off
            val cur = prefs.getString(Prefs.ONE_HAND, "off") ?: "off"
            val next = if (cur == "off") prefs.getString("one_hand_side", "right") ?: "right" else "off"
            setOneHand(next)
            if (mode != Mode.KEYS) showMode(Mode.KEYS)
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

/** One-handed mode: "left", "right" or "off". The side is kept for the next time it is turned on. */
internal fun GlassIME.setOneHand(side: String) {
    prefs.edit().putString(Prefs.ONE_HAND, side).apply { if (side != "off") putString("one_hand_side", side) }.apply()
    applyOneHand()
    refreshToolbar()
}

/**
 * Lays out the letters for one-handed mode: 82% of the width on the chosen side, and a narrow strip on the other side
 * with two buttons (move to the other side, back to full width). Off: the letters fill the width as before.
 */
internal fun GlassIME.applyOneHand() {
    if (root == null) return
    val side = prefs.getString(Prefs.ONE_HAND, "off") ?: "off"
    kvHolder.removeAllViews()
    (kv.parent as? android.view.ViewGroup)?.removeView(kv)
    val w = resources.displayMetrics.widthPixels
    // only on a phone held upright: on a wide screen (landscape, tablet) the keys would be far too wide to need it
    if (side == "off" || w > resources.displayMetrics.heightPixels) {
        kv.heightWidth = 0
        kvHolder.addView(kv, LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT))
        return
    }
    kv.heightWidth = w
    val kw = (w * 0.82f).toInt()
    val strip = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; gravity = android.view.Gravity.CENTER
        fun button(icon: Int, label: Int, click: () -> Unit) = addView(ImageView(this@applyOneHand).apply {
            setImageDrawable(getDrawable(icon)!!.mutate().apply { setTint(theme.fg) })
            contentDescription = getString(label)
            val pad = (w * 0.025f).toInt(); setPadding(pad, pad, pad, pad)
            setOnClickListener { sounds.play('m'); click() }
        }, LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, (w * 0.14f).toInt()))
        button(R.drawable.ic_swap_side, R.string.one_hand_other_side) { setOneHand(if (side == "left") "right" else "left") }
        button(R.drawable.ic_expand, R.string.one_hand_full_width) { setOneHand("off") }
    }
    val kvLp = LinearLayout.LayoutParams(kw, android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
    val stripLp = LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.MATCH_PARENT, 1f)
    if (side == "left") { kvHolder.addView(kv, kvLp); kvHolder.addView(strip, stripLp) }
    else { kvHolder.addView(strip, stripLp); kvHolder.addView(kv, kvLp) }
}

/**
 * The cursor to the start or the end of its line, in the order the text is written (the start of an Arabic line is on its
 * right). Done by position: the Home / End keys are not understood by every app, and some move by what is on screen.
 */
internal fun GlassIME.moveToLineEdge(start: Boolean) {
    val ic = currentInputConnection ?: return
    lastCorrection = null
    val at = liveCursor(ic)
    val to = if (start) {
        val before = ic.getTextBeforeCursor(4000, 0)?.toString().orEmpty()
        at - (before.length - (before.lastIndexOf('\n') + 1))
    } else {
        val after = ic.getTextAfterCursor(4000, 0)?.toString().orEmpty()
        at + after.indexOf('\n').let { if (it < 0) after.length else it }
    }
    ic.setSelection(to.coerceAtLeast(0), to.coerceAtLeast(0))
}
