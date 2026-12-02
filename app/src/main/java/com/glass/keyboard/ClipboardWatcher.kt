package com.glass.keyboard

import android.content.ClipboardManager
import android.os.Build

/**
 * The phone's clipboard: copies go into the history ([ClipStore]), and something copied a moment ago is offered in the
 * suggestion strip until it is pasted, typed over or two minutes pass. Nothing is taken in incognito or from
 * password managers (their copies are marked sensitive).
 */
internal class ClipboardWatcher(private val ime: GlassIME) {
    /** The copied text offered in the strip right now, if any. */
    var offer: String? = null
        private set
    /** The last one pasted or dismissed: it is not offered again. */
    private var done: String? = null

    private val listener = ClipboardManager.OnPrimaryClipChangedListener {
        if (sync()) ime.main.post { refresh(); ime.updateSuggestions() }
    }

    fun start() { ime.getSystemService(ClipboardManager::class.java)?.addPrimaryClipChangedListener(listener) }
    fun stop() { ime.getSystemService(ClipboardManager::class.java)?.removePrimaryClipChangedListener(listener) }

    /** Works out [offer] again: the newest clip, if it is recent, not used yet, and this is not a private field. */
    fun refresh() {
        val c = ime.clips.items.firstOrNull()
        offer = if (c != null && c.text != done && System.currentTimeMillis() - c.time < 120_000 && !ime.password() && !ime.privateMode()) c.text else null
    }

    /** The offer was pasted: returns it, and it is not offered again. */
    fun take(): String? { val t = offer ?: return null; done = t; offer = null; return t }

    /** A key was typed: the offer goes away. */
    fun dismiss() { if (offer != null) { done = offer; offer = null } }

    /**
     * Takes the phone's current clip into the history if it isn't there yet. The change listener alone missed copies:
     * Android doesn't call it while the keyboard's process is asleep or the keyboard isn't the one in use, so the clip
     * is also checked whenever the keyboard opens and when the clipboard panel opens. Each clip is taken once (by its
     * time and text), so one you deleted from the history doesn't come back. Returns true when something was added.
     */
    fun sync(): Boolean {
        if (ime.privateMode()) return false
        val cm = ime.getSystemService(ClipboardManager::class.java) ?: return false
        val clip = runCatching { cm.primaryClip }.getOrNull() ?: return false
        if (clip.itemCount == 0) return false
        // password managers mark what they copy as sensitive with this extra on every Android version, not only 13+
        if (clip.description?.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true) return false
        // a copied link to content can throw when read (no permission): then there is just nothing to keep
        val text = runCatching { clip.getItemAt(0)?.coerceToText(ime)?.toString() }.getOrNull() ?: return false
        val now = System.currentTimeMillis()
        val stamp = if (Build.VERSION.SDK_INT >= 26) clip.description?.timestamp ?: 0L else 0L
        val seen = "$stamp:${text.length}:${text.hashCode()}"
        if (seen == ime.prefs.getString("clip_seen", null)) return false
        ime.prefs.edit().putString("clip_seen", seen).apply()
        if (ime.clips.items.firstOrNull()?.text == text) return false
        // the system's clip time is wall-clock time; anything odd is treated as "now"
        ime.clips.add(text, if (stamp in (now - 30L * 24 * 3600_000)..now) stamp else now)
        return true
    }
}
