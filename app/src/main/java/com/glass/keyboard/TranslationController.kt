package com.glass.keyboard

import android.view.View

/**
 * The translation box above the toolbar: what you type there (with its own cursor), the language it goes to, and the
 * translation under it. While it is open, the keys type into [ed] instead of the app's field.
 */
internal class TranslationController(private val ime: GlassIME) : TypingBox {
    /** True while the box is open. */
    var on = false
        private set
    /** What you type in the box, with its own cursor. */
    override val ed = TextEdit()
    /** The language it translates into. */
    var to = "en"
    private var bar: TranslateBar? = null
    /** Each refresh gets a number; an answer that comes back for an older one is dropped. */
    private var seq = 0
    private var last = ""
    /** The last translation shown, so the box is filled again when it is rebuilt (theme change, keyboard shown again). */
    private var lastOut = ""
    private var lastStatus = ""

    /** Opens or closes the box (the toolbar button and the box's ✕). */
    fun toggle() {
        on = !on; ed.clear()
        if (on && ime.cs.on) ime.cs.close()
        if (on) { if (to == ime.lang) to = ime.langs.firstOrNull { it != ime.lang } ?: "en"; build(); refresh() }
        else close()
    }

    /** Closes the box without a trace (a new field, or the box was turned off). */
    fun close() { on = false; ed.clear(); last = ""; lastOut = ""; lastStatus = ""; ime.trHolder.removeAllViews(); bar = null }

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
        // rebuilt with text already in it (the theme changed, the keyboard came back): it used to show an empty box
        b.src.text = ed.toString(); b.src.caret = ed.cursor
        if (ed.toString().trim() == last) { b.dst.text = lastOut; showStatus(lastStatus) }
    }

    private fun showStatus(s: String) {
        lastStatus = s
        bar?.status?.text = s
        bar?.status?.visibility = if (s.isEmpty()) View.GONE else View.VISIBLE
    }

    /** The cursor moved inside the box: redraw it and refresh the suggestions for the word under it. */
    override fun refreshCaret() {
        bar?.src?.caret = ed.cursor
        ime.taps.clear(); ime.updateShiftAuto(); ime.updateSuggestions()
    }

    /** The text changed: show it, and translate it once typing pauses for 300 ms. */
    override fun refresh() {
        val b = bar ?: return
        b.src.text = ed.toString(); b.src.caret = ed.cursor
        val text = ed.toString().trim()
        if (text == last && b.dst.text.isNotEmpty()) return   // only the cursor moved: nothing new to translate
        last = text
        val my = ++seq
        if (text.isEmpty()) { b.dst.text = ""; lastOut = ""; showStatus(""); return }
        showStatus(ime.getString(R.string.translating))
        ime.main.postDelayed({
            if (my != seq) return@postDelayed
            // online only when learning is allowed: incognito never sends what you type anywhere
            val online = ime.prefs.getBoolean(Prefs.TR_ONLINE, Prefs.TR_ONLINE_DEFAULT) && !ime.privateMode()
            Translate.translate(ime, ime.lang, to, text, online) { res, needsModel ->
                if (my != seq) return@translate
                lastOut = res ?: ""
                bar?.dst?.text = lastOut
                showStatus(when {
                    res != null -> ""
                    needsModel -> ime.getString(if (online) R.string.translation_offline_needs_language else R.string.language_not_downloaded_yet_it_downloads)
                    else -> ime.getString(R.string.translation_isn_t_working_right_now)
                })
                // a failure is tried again on the next key; a success is kept until the text changes
                if (res == null) last = ""
            }
        }, 300)
    }

    /** ✓ or enter: the translation goes into the app's field and the box empties. */
    override fun send() {
        val out = bar?.dst?.text?.toString().orEmpty()
        if (out.isEmpty()) return
        ime.currentInputConnection?.commitText(out, 1)
        if (ime.learning()) Stats.translation()
        ed.clear(); refresh()
        ime.updateShiftAuto(); ime.updateSuggestions()
    }
}
