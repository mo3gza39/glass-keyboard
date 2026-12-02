package com.glass.keyboard

import android.view.View

/**
 * The translation box above the toolbar: what you type there (with its own cursor), the language it goes to, and the
 * translation under it. While it is open, the keys type into [ed] instead of the app's field.
 */
internal class TranslationController(private val ime: GlassIME) {
    /** True while the box is open. */
    var on = false
        private set
    /** What you type in the box, with its own cursor. */
    val ed = TextEdit()
    /** The language it translates into. */
    var to = "en"
    private var bar: TranslateBar? = null
    /** Each refresh gets a number; an answer that comes back for an older one is dropped. */
    private var seq = 0
    private var last = ""

    /** Opens or closes the box (the toolbar button and the box's ✕). */
    fun toggle() {
        on = !on; ed.clear()
        if (on) { if (to == ime.lang) to = ime.langs.firstOrNull { it != ime.lang } ?: "en"; build(); refresh() }
        else close()
    }

    /** Closes the box without a trace (a new field, or the box was turned off). */
    fun close() { on = false; ed.clear(); ime.trHolder.removeAllViews(); bar = null }

    /** The typing language changed: the target can't be the same one. */
    fun languageChanged() {
        if (to == ime.lang) to = ime.langs.firstOrNull { it != ime.lang } ?: "en"
        if (on) { build(); refresh() }
    }

    fun build() {
        ime.trHolder.removeAllViews()
        val b = TranslateBar(ime, ime.theme, {
            val opts = ime.langs.filter { it != ime.lang }.ifEmpty { Prefs.ALL_LANGS.filter { it != ime.lang } }
            to = opts[(opts.indexOf(to) + 1) % opts.size]
            ime.prefs.edit().putString(Prefs.TR_TO, to).apply()
            build(); refresh()
        }, { send() }, { at -> ed.setCursor(at); refreshCaret() }, { ime.runTool("translate", fromPanel = false) })   // ✕ closes translation, like the toolbar button
        // each language sits over its own box, written in its own language (English, Español…); the target carries the ▾ because tapping it changes the language
        b.srcLang.text = Prefs.LANG_NAMES[ime.lang]
        b.dstLang.text = "${Prefs.LANG_NAMES[to]} ▾"
        bar = b
        ime.trHolder.addView(b)
    }

    /** The cursor moved inside the box: redraw it and refresh the suggestions for the word under it. */
    fun refreshCaret() {
        bar?.src?.caret = ed.cursor
        ime.taps.clear(); ime.updateShiftAuto(); ime.updateSuggestions()
    }

    /** The text changed: show it, and translate it once typing pauses for 300 ms. */
    fun refresh() {
        val b = bar ?: return
        b.src.text = ed.toString(); b.src.caret = ed.cursor
        val text = ed.toString().trim()
        if (text == last && b.dst.text.isNotEmpty()) return   // only the cursor moved: nothing new to translate
        last = text
        val my = ++seq
        if (text.isEmpty()) { b.dst.text = ""; b.status.text = ""; b.status.visibility = View.GONE; return }
        b.status.text = ime.getString(R.string.translating); b.status.visibility = View.VISIBLE
        ime.main.postDelayed({
            if (my != seq) return@postDelayed
            // online only when learning is allowed: incognito never sends what you type anywhere
            val online = ime.prefs.getBoolean(Prefs.TR_ONLINE, true) && !ime.privateMode()
            Translate.translate(ime.lang, to, text, online) { res, needsModel ->
                if (my != seq) return@translate
                b.dst.text = res ?: ""
                b.status.text = when {
                    res != null -> ""
                    needsModel -> ime.getString(R.string.language_not_downloaded_yet_it_downloads)
                    else -> ime.getString(R.string.translation_isn_t_working_right_now)
                }
                b.status.visibility = if (b.status.text.isNullOrEmpty()) View.GONE else View.VISIBLE
            }
        }, 300)
    }

    /** ✓ or enter: the translation goes into the app's field and the box empties. */
    fun send() {
        val out = bar?.dst?.text?.toString().orEmpty()
        if (out.isEmpty()) return
        ime.currentInputConnection?.commitText(out, 1)
        ed.clear(); refresh()
        ime.updateShiftAuto(); ime.updateSuggestions()
    }
}
