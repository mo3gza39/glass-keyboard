package com.glass.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * A box above the toolbar that the keys type into instead of the app's field: the translation box and the clipboard
 * search. While one is open, typing, deleting, the cursor and enter all work on [ed].
 */
internal interface TypingBox {
    val ed: TextEdit
    /** The text changed. */
    fun refresh()
    /** Only the cursor moved. */
    fun refreshCaret()
    /** Enter. */
    fun send()
}

/**
 * Search in the clipboard: the 🔍 in the clipboard panel opens a box over the letters, the clips that have what you type
 * (in any part of them) show under it, newest first, and a tap pastes one into the app's field. Enter pastes the first.
 */
internal class ClipSearch(private val ime: GlassIME) : TypingBox {
    var on = false
        private set
    override val ed = TextEdit()
    private var bar: ClipSearchBar? = null

    fun open() {
        if (ime.tr.on) ime.tr.toggle()
        on = true; ed.clear(); build(); refresh()
    }

    fun close() { on = false; ed.clear(); ime.trHolder.removeAllViews(); bar = null }

    fun build() {
        ime.trHolder.removeAllViews()
        val b = ClipSearchBar(ime, ime.theme, { at -> ed.setCursor(at); refreshCaret() }) { closeAndRefresh() }
        bar = b
        ime.trHolder.addView(b)
        refresh()
    }

    private fun closeAndRefresh() {
        close()
        ime.updateShiftAuto(); ime.updateSuggestions()
    }

    /** What the search finds for [query]: every clip with it anywhere in its text, newest (and pinned) first. */
    fun results(query: String): List<ClipStore.Clip> = ime.clips.filtered("all", query).take(MAX)

    override fun refresh() {
        val b = bar ?: return
        b.query.text = ed.toString(); b.query.caret = ed.cursor
        val found = results(ed.toString())
        b.show(found.map { it.text }, ed.toString().isNotBlank()) { paste(it) }
    }

    override fun refreshCaret() {
        bar?.query?.caret = ed.cursor
        ime.taps.clear(); ime.updateShiftAuto(); ime.updateSuggestions()
    }

    /** Enter: the first clip found. */
    override fun send() { results(ed.toString()).firstOrNull()?.let { paste(it.text) } }

    private fun paste(text: String) {
        close()
        ime.currentInputConnection?.commitText(text, 1)
        ime.updateShiftAuto(); ime.updateSuggestions()
    }

    companion object { const val MAX = 30 }
}

/** The search box (with its own cursor and a ✕) and, under it, the clips found as cards in a row that scrolls sideways. */
@SuppressLint("ViewConstructor")
internal class ClipSearchBar(ctx: Context, private val t: KbTheme, onQueryTap: (Int) -> Unit, onClose: () -> Unit) : LinearLayout(ctx) {
    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)
    val query: CaretText
    private val row = LinearLayout(ctx).apply { orientation = HORIZONTAL; layoutDirection = L.dir(context) }
    private val scroll = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(row) }
    private val empty = TextView(ctx).apply { textSize = 13f; setTextColor(t.hint); gravity = Gravity.CENTER; visibility = View.GONE }

    init {
        orientation = VERTICAL; layoutDirection = L.dir(context)
        background = roundBg(t.bar, 0f)
        val pad = dp(8f).toInt(); setPadding(pad, pad / 2, pad, pad / 2)
        val top = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(TextView(ctx).apply { text = "🔍"; textSize = 15f; setPadding(0, 0, pad, 0) })
        query = CaretText(ctx, t.acc).apply {
            textSize = 15f; setTextColor(t.fg); minHeight = dp(36f).toInt(); maxLines = 1; gravity = Gravity.CENTER_VERTICAL
            background = roundBg(t.key, dp(8f), t.line, if (t.glass) 2 else 0); setPadding(pad, pad / 2, pad, pad / 2)
            textDirection = TEXT_DIRECTION_FIRST_STRONG
            hint = context.getString(R.string.clip_search_hint); setHintTextColor(t.hint)
        }
        query.setOnTouchListener { v, e ->
            if (e.action == android.view.MotionEvent.ACTION_UP) { if (query.text.isNotEmpty()) onQueryTap(query.getOffsetForPosition(e.x, e.y)); v.performClick() }
            true
        }
        top.addView(query, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        top.addView(TextView(ctx).apply {
            text = "✕"; textSize = 15f; setTextColor(t.hint); gravity = Gravity.CENTER; setOnClickListener { onClose() }
            contentDescription = context.getString(R.string.close)
        }, LayoutParams(dp(46f).toInt(), LayoutParams.WRAP_CONTENT))
        addView(top)
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = pad / 2 })
        addView(empty, LayoutParams(LayoutParams.MATCH_PARENT, dp(44f).toInt()))
    }

    /** Shows [texts] as cards; with nothing found for a query, says so. */
    fun show(texts: List<String>, searching: Boolean, onPick: (String) -> Unit) {
        row.removeAllViews()
        val pad = dp(8f).toInt()
        texts.forEach { s ->
            row.addView(TextView(context).apply {
                text = s.preview(80); textSize = 13f; setTextColor(t.fg); maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                textDirection = TEXT_DIRECTION_FIRST_STRONG; gravity = Gravity.CENTER_VERTICAL
                background = roundBg(t.key, dp(8f), t.line, if (t.glass) 2 else 0); setPadding(pad, pad / 2, pad, pad / 2)
                setOnClickListener { onPick(s) }
            }, LayoutParams(dp(150f).toInt(), dp(44f).toInt()).apply { marginEnd = pad / 2 })
        }
        val none = texts.isEmpty()
        empty.text = context.getString(if (searching) R.string.clip_search_nothing else R.string.copy_any_text_and_it_shows)
        empty.visibility = if (none) View.VISIBLE else View.GONE
        scroll.visibility = if (none) View.GONE else View.VISIBLE
        if (!none) scroll.post { scroll.scrollTo(if (layoutDirection == LAYOUT_DIRECTION_RTL) row.width else 0, 0) }
    }
}
