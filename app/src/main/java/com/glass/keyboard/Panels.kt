package com.glass.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.json.JSONArray
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun Context.dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)
private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun roundBg(color: Int, radius: Float, stroke: Int = 0, strokeW: Int = 0) = GradientDrawable().apply {
    setColor(color); cornerRadius = radius; if (strokeW > 0) setStroke(strokeW, stroke)
}

/**
 * Light glass for a button: the colour a bit see-through and brighter at the top, with a light rim. On the glass theme
 * it is the frosted white of the glass keys.
 */
fun glassBg(t: KbTheme, radius: Float, rim: Int): GradientDrawable {
    fun white(a: Float) = ((a.coerceIn(0f, 1f) * 255).toInt() shl 24) or 0xFFFFFF
    fun toWhite(c: Int, k: Float): Int {
        fun ch(s: Int) = ((c shr s and 0xFF) + (255 - (c shr s and 0xFF)) * k).toInt()
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
    val colors = if (t.glass) { val b = t.glassBase * 0.6f; intArrayOf(white(b + 0.14f), white(b + 0.02f), white(b - 0.02f)) }
        else intArrayOf((0xF2 shl 24) or toWhite(t.fn, if (t.dark) 0.12f else 0.55f), (0xDE shl 24) or (t.fn and 0xFFFFFF))
    return GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors).apply {
        cornerRadius = radius
        setStroke(rim, if (t.dark || t.glass) 0x40FFFFFF else 0xCCFFFFFF.toInt())
    }
}

fun Context.pill(text: String, t: KbTheme, on: Boolean = false, click: () -> Unit): TextView = TextView(this).apply {
    this.text = text; textSize = 14f; gravity = Gravity.CENTER
    setTextColor(if (on) t.onAcc else t.fg)
    background = roundBg(if (on) t.acc else t.key, dp(9f), t.line, if (t.glass) 2 else 0)
    setPadding(dp(12f).toInt(), dp(7f).toInt(), dp(12f).toInt(), dp(7f).toInt())
    setOnClickListener { click() }
}

/** Emoji grid with category tabs; uses the imported emoji font when there is one. */
@SuppressLint("ViewConstructor", "NotifyDataSetChanged")
class EmojiPanel(ctx: Context, t: KbTheme, face: Typeface?, recent: List<String>, onEmoji: (String) -> Unit, onAbc: () -> Unit, onBack: () -> Unit, mirrorBack: Boolean = false) : LinearLayout(ctx) {
    private sealed class Item { class H(val title: String) : Item(); class E(val e: String) : Item() }
    init {
        orientation = VERTICAL
        val groups = JSONArray(ctx.assets.open("emoji.json").bufferedReader().readText())
        val titles = mapOf("smileys_emotion" to "😀", "people_body" to "👋", "animals_nature" to "🐻", "food_drink" to "🍔",
            "travel_places" to "🚗", "activities" to "⚽", "objects" to "💡", "symbols" to "🔣", "flags" to "🏳️")
        val names = mapOf("smileys_emotion" to context.getString(R.string.smileys_emotion), "people_body" to context.getString(R.string.people), "animals_nature" to context.getString(R.string.animals_nature), "food_drink" to context.getString(R.string.food_drink),
            "travel_places" to context.getString(R.string.travel_places), "activities" to context.getString(R.string.activities), "objects" to context.getString(R.string.objects), "symbols" to context.getString(R.string.symbols), "flags" to context.getString(R.string.flags))
        val items = ArrayList<Item>(); val starts = ArrayList<Pair<String, Int>>()
        if (recent.isNotEmpty()) { starts += "🕘" to items.size; items += Item.H(context.getString(R.string.frequently_used)); recent.forEach { items += Item.E(it) } }
        for (i in 0 until groups.length()) {
            val g = groups.getJSONObject(i); val n = g.getString("n")
            starts += (titles[n] ?: "•") to items.size
            items += Item.H(names[n] ?: n)
            val a = g.getJSONArray("e")
            for (j in 0 until a.length()) {
                val e = a.getString(j)
                // hearts live inside the smileys family, so ❤️ jumps to where they start, right after 😀
                if (n == "smileys_emotion" && e == "💌") starts += "❤️" to items.size
                items += Item.E(e)
            }
        }
        val cols = 8
        val rv = RecyclerView(ctx)
        val glm = GridLayoutManager(ctx, cols)
        glm.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() { override fun getSpanSize(p: Int) = if (items[p] is Item.H) cols else 1 }
        rv.layoutManager = glm
        rv.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemViewType(p: Int) = if (items[p] is Item.H) 0 else 1
            override fun getItemCount() = items.size
            override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder {
                val tv = TextView(ctx).apply {
                    gravity = if (type == 0) Gravity.CENTER_VERTICAL or Gravity.START else Gravity.CENTER
                    if (type == 0) { textSize = 12f; setTextColor(t.hint); setPadding(ctx.dp(10f).toInt(), ctx.dp(8f).toInt(), ctx.dp(10f).toInt(), ctx.dp(4f).toInt()); textDirection = TEXT_DIRECTION_RTL }
                    else { textSize = 27f; if (face != null) typeface = face; setTextColor(t.fg) }
                    layoutParams = RecyclerView.LayoutParams(MATCH, if (type == 0) WRAP else ctx.dp(46f).toInt())
                }
                return object : RecyclerView.ViewHolder(tv) {}
            }
            override fun onBindViewHolder(h: RecyclerView.ViewHolder, p: Int) {
                val tv = h.itemView as TextView
                when (val it = items[p]) {
                    is Item.H -> { tv.text = it.title; tv.setOnClickListener(null) }
                    is Item.E -> { tv.text = it.e; tv.setOnClickListener { _ -> onEmoji(it.e) } }
                }
            }
        }
        val tabs = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; layoutDirection = LAYOUT_DIRECTION_LTR }
        // the category tabs have the whole width to themselves: ABC and delete float over the grid instead
        starts.forEach { (icon, pos) ->
            tabs.addView(TextView(ctx).apply {
                text = icon; gravity = Gravity.CENTER; textSize = 20f; setTextColor(t.fg)
                if (face != null) typeface = face
                setOnClickListener { glm.scrollToPositionWithOffset(pos, 0) }
            }, LayoutParams(0, ctx.dp(44f).toInt(), 1f))
        }
        addView(tabs, LayoutParams(MATCH, WRAP).apply { setMargins(ctx.dp(6f).toInt(), ctx.dp(6f).toInt(), ctx.dp(6f).toInt(), ctx.dp(2f).toInt()) })

        val area = FrameLayout(ctx)
        val btnH = ctx.dp(46f).toInt()
        // the last row stays reachable above the floating buttons
        rv.clipToPadding = false
        rv.setPadding(0, 0, 0, btnH + ctx.dp(14f).toInt())
        area.addView(rv, FrameLayout.LayoutParams(MATCH, MATCH))
        fun floating(gravity: Int) = TextView(ctx).apply {
            this.gravity = Gravity.CENTER; textSize = 15f; isSingleLine = true; typeface = Fonts.w(700); setTextColor(t.fg)
            background = glassBg(t, ctx.dp(14f), ctx.dp(1f).toInt())
            elevation = ctx.dp(4f)
            layoutParams = FrameLayout.LayoutParams(ctx.dp(76f).toInt(), btnH, gravity or Gravity.BOTTOM).apply {
                val m = ctx.dp(10f).toInt(); setMargins(m, 0, m, m)
            }
        }
        val abc = floating(Gravity.LEFT).apply { text = "ABC"; setOnClickListener { onAbc() } }
        val back = floating(Gravity.RIGHT).apply {
            // the arrow points the way the text is erased: right for Arabic (the drawable mirrors itself in a right-to-left view)
            layoutDirection = if (mirrorBack) LAYOUT_DIRECTION_RTL else LAYOUT_DIRECTION_LTR
            setCompoundDrawablesRelativeWithIntrinsicBounds(null, ctx.getDrawable(R.drawable.ic_backspace)!!.mutate().apply { setTint(t.fg); isAutoMirrored = true }, null, null)
            setPadding(0, ctx.dp(10f).toInt(), 0, 0)
        }
        var repeat: Runnable? = null
        back.setOnTouchListener { v, e ->
            // slipped away while the grid scrolls: it is invisible, so a touch there must reach the emoji under it, not delete
            if (e.action == android.view.MotionEvent.ACTION_DOWN && v.alpha < 0.5f) return@setOnTouchListener false
            when (e.action) {
                android.view.MotionEvent.ACTION_DOWN -> { onBack(); repeat = object : Runnable { override fun run() { onBack(); v.postDelayed(this, 60) } }; v.postDelayed(repeat, 420) }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> repeat?.let { v.removeCallbacks(it) }
            }
            true
        }
        area.addView(abc); area.addView(back)
        // they slip away while the grid scrolls and come back once it stops
        val showBack = Runnable {
            for (b in listOf(abc, back)) { b.isClickable = true; b.animate().alpha(1f).translationY(0f).setDuration(180).start() }
        }
        rv.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(r: RecyclerView, state: Int) {
                area.removeCallbacks(showBack)
                if (state == RecyclerView.SCROLL_STATE_IDLE) area.postDelayed(showBack, 220)
                else for (b in listOf(abc, back)) {
                    repeat?.let { back.removeCallbacks(it) }
                    b.isClickable = false
                    b.animate().alpha(0f).translationY(ctx.dp(16f)).setDuration(140).start()
                }
            }
        })
        addView(area, LayoutParams(MATCH, 0, 1f))
    }
}

/** Clipboard history list: Recent (everything, newest first), Pinned, Screenshots, then the kinds that have something in them. */
@SuppressLint("ViewConstructor")
class ClipPanel(ctx: Context, t: KbTheme, store: ClipStore, onPick: (String) -> Unit,
                onSearch: () -> Unit, shots: ShotRow.Hooks? = null) : ScrollView(ctx) {
    private val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; layoutDirection = L.dir(context) }
    init {
        addView(list, LayoutParams(MATCH, WRAP))
        val pad = ctx.dp(10f).toInt()
        list.setPadding(pad, pad / 2, pad, pad)
        var tab = "all"
        // the screenshots are read once per opening (the pictures themselves load in the background)
        val shotList: List<Shot> by lazy { if (shots != null && shots.on && shots.allowed) shots.list() else emptyList() }
        fun rebuild() {
            list.removeAllViews()
            store.purge()
            val now = System.currentTimeMillis()
            // the newest screenshot sits among the recent items for a couple of minutes after it was taken
            val fresh = shotList.firstOrNull { now - it.added in 0..Shots.RECENT_AGE }
            val tabs = ArrayList<Pair<String, String>>()
            tabs += "all" to context.getString(R.string.clip_recent)
            if (store.filtered("pinned").isNotEmpty()) tabs += "pinned" to "📌 " + context.getString(R.string.pinned_2)
            if (shots != null && shots.on) tabs += "shots" to "📸 " + context.getString(R.string.shots_title)
            for ((k, label) in ClipTabs.kinds(context)) if (store.filtered(k).isNotEmpty()) tabs += k to label
            if (tabs.none { it.first == tab }) tab = "all"
            // 🔍 first: search opens a box over the letters (the keys type the search there)
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; layoutDirection = L.dir(context) }
            if (store.filtered("all").isNotEmpty())
                row.addView(ctx.pill("🔍 " + context.getString(R.string.clip_search), t) { onSearch() }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = pad / 3 })
            tabs.forEach { (id, label) -> row.addView(ctx.pill(label, t, id == tab) { tab = id; rebuild() }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = pad / 3 }) }
            list.addView(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(row) }, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = pad / 2 })
            if (tab == "shots" && shots != null) {
                list.addView(ShotRow.grid(ctx, t, shots, shotList), LinearLayout.LayoutParams(MATCH, WRAP))
                return
            }
            val items = store.filtered(tab)
            if (items.isEmpty() && (tab != "all" || fresh == null)) list.addView(TextView(ctx).apply {
                text = context.getString(R.string.copy_any_text_and_it_shows); textSize = 15f; setTextColor(t.hint); gravity = Gravity.CENTER; setPadding(0, pad * 4, 0, 0)
            })
            var freshShown = tab != "all" || fresh == null
            fun addFresh() {
                if (freshShown || shots == null || fresh == null) return
                freshShown = true
                list.addView(ShotRow.card(ctx, t, shots, fresh), LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = pad / 2 })
            }
            items.forEach { c ->
                if (fresh != null && c.time < fresh.added) addFresh()
                val r = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    background = roundBg(t.key, ctx.dp(10f), t.line, if (t.glass) 2 else 0)
                    setPadding(pad, pad * 3 / 4, pad / 2, pad * 3 / 4)
                }
                r.addView(TextView(ctx).apply {
                    text = (if (c.pinned) "📌 " else "") + c.text.preview(100); textSize = 15f; setTextColor(t.fg); maxLines = 3; ellipsize = TextUtils.TruncateAt.END
                    textDirection = TEXT_DIRECTION_FIRST_STRONG
                }, LinearLayout.LayoutParams(0, WRAP, 1f))
                r.addView(TextView(ctx).apply { text = store.ageLabel(ctx, c); textSize = 11f; setTextColor(t.hint); setPadding(pad / 2, 0, pad / 2, 0) })
                r.addView(TextView(ctx).apply {
                    text = "✕"; textSize = 15f; setTextColor(t.hint); setPadding(pad / 2, 0, pad / 2, 0)
                    setOnClickListener { store.remove(c); rebuild() }
                })
                r.setOnClickListener { onPick(c.text) }
                r.setOnLongClickListener { store.togglePin(c); rebuild(); true }
                list.addView(r, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = pad / 2 })
            }
            addFresh()
            // at the end of the list: clear everything that is not pinned (a second tap confirms)
            if (tab == "all" && items.any { !it.kept }) {
                var armed = false
                val clear = TextView(ctx).apply {
                    text = context.getString(R.string.clear_all_except_pinned); textSize = 14f; gravity = Gravity.CENTER; typeface = Fonts.w(600)
                    setTextColor(t.fg); background = glassBg(t, ctx.dp(12f), ctx.dp(1f).toInt())
                    setPadding(pad, pad, pad, pad)
                }
                clear.setOnClickListener {
                    if (!armed) {
                        armed = true
                        clear.text = context.getString(R.string.tap_again_to_confirm); clear.setTextColor(0xFFE5484D.toInt())
                        clear.postDelayed({ if (clear.isAttachedToWindow && armed) { armed = false; clear.text = context.getString(R.string.clear_all_except_pinned); clear.setTextColor(t.fg) } }, 3000)
                    } else { store.clearUnpinned(); rebuild() }
                }
                list.addView(clear, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = pad / 2; bottomMargin = pad })
            }
        }
        rebuild()
    }
}

/** The clipboard's screenshots: the Screenshots tab (a grid; tap one for Send and Edit) and the newest one among the recent items. */
object ShotRow {
    class Hooks(val on: Boolean, val allowed: Boolean, val list: () -> List<Shot>, val send: (Shot) -> Unit, val edit: (Shot) -> Unit, val ask: () -> Unit)

    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    private fun thumbView(ctx: Context, t: KbTheme, s: Shot, w: Int): android.widget.ImageView = android.widget.ImageView(ctx).apply {
        scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
        background = roundBg(t.key, ctx.dp(8f), t.line, 2); clipToOutline = true
        contentDescription = ctx.getString(R.string.shots_label)
        val px = ctx.dp(2f).toInt(); setPadding(px, px, px, px)
        Background.run(Dispatchers.IO) { val b = Shots.thumb(ctx, s, w * 2); main.post { if (b != null) setImageBitmap(b) } }
    }

    /** The Screenshots tab: asks for the permission first; then the screenshots, four a row; tap one for Send and Edit. */
    fun grid(ctx: Context, t: KbTheme, h: Hooks, shots: List<Shot>): View {
        val pad = ctx.dp(10f).toInt()
        if (!h.allowed) return ctx.pill("📸 " + ctx.getString(R.string.shots_show_here), t) { h.ask() }.apply { gravity = Gravity.CENTER }
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; layoutDirection = L.dir(context) }
        if (shots.isEmpty()) {
            box.addView(TextView(ctx).apply { text = ctx.getString(R.string.shots_none); textSize = 15f; setTextColor(t.hint); gravity = Gravity.CENTER; setPadding(0, pad * 4, 0, 0) })
            return box
        }
        var picked: Shot? = null
        val actions = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; layoutDirection = L.dir(context); visibility = View.GONE; gravity = Gravity.CENTER_VERTICAL }
        actions.addView(ctx.pill(ctx.getString(R.string.shots_send), t, on = true) { picked?.let(h.send) }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = pad / 2 })
        actions.addView(ctx.pill(ctx.getString(R.string.shots_edit), t) { picked?.let(h.edit) }, LinearLayout.LayoutParams(WRAP, WRAP))
        box.addView(actions, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = pad / 2 })
        val cols = 4
        val cellW = (ctx.resources.displayMetrics.widthPixels - pad * 2) / cols
        val views = ArrayList<View>()
        shots.chunked(cols).forEach { chunk ->
            val line = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; layoutDirection = L.dir(context) }
            chunk.forEach { s ->
                val iv = thumbView(ctx, t, s, cellW)
                val i = views.size; views += iv
                iv.setOnClickListener {
                    picked = s
                    views.forEachIndexed { j, v -> v.background = roundBg(t.key, ctx.dp(8f), if (j == i) t.acc else t.line, if (j == i) ctx.dp(2.5f).toInt() else 2) }
                    actions.visibility = View.VISIBLE
                }
                line.addView(iv, LinearLayout.LayoutParams(0, (cellW * 1.6f).toInt(), 1f).apply { val m = pad / 4; setMargins(m, m, m, m) })
            }
            repeat(cols - chunk.size) { line.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f)) }
            box.addView(line, LinearLayout.LayoutParams(MATCH, WRAP))
        }
        return box
    }

    /** The newest screenshot among the recent items: a small picture, "Screenshot", Send and Edit. */
    fun card(ctx: Context, t: KbTheme, h: Hooks, s: Shot): View {
        val pad = ctx.dp(10f).toInt()
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; layoutDirection = L.dir(context)
            background = roundBg(t.key, ctx.dp(10f), t.line, if (t.glass) 2 else 0)
            setPadding(pad / 2, pad / 2, pad, pad / 2)
        }
        val w = ctx.dp(34f).toInt()
        row.addView(thumbView(ctx, t, s, w).apply { setOnClickListener { h.edit(s) } }, LinearLayout.LayoutParams(w, ctx.dp(56f).toInt()).apply { marginEnd = pad })
        row.addView(TextView(ctx).apply { text = "📸 " + ctx.getString(R.string.shots_label); textSize = 15f; setTextColor(t.fg); typeface = Fonts.w(600) }, LinearLayout.LayoutParams(0, WRAP, 1f))
        row.addView(ctx.pill(ctx.getString(R.string.shots_edit), t) { h.edit(s) }.apply { textSize = 13f }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = pad / 2 })
        row.addView(ctx.pill(ctx.getString(R.string.shots_send), t, on = true) { h.send(s) }.apply { textSize = 13f }, LinearLayout.LayoutParams(WRAP, WRAP))
        row.setOnClickListener { h.send(s) }
        return row
    }
}

/** Labels of the clipboard's kind tabs. */
object ClipTabs {
    fun kinds(ctx: Context) = listOf("link" to "🔗 " + ctx.getString(R.string.links), "email" to "✉️ " + ctx.getString(R.string.emails),
        "phone" to "🔢 " + ctx.getString(R.string.numbers), "text" to "📝 " + ctx.getString(R.string.texts))
}

/** The ⚙️ panel: quick settings shown inside the keyboard. */
@SuppressLint("ViewConstructor")
class QuickSettingsPanel(ctx: Context, t: KbTheme, onChanged: () -> Unit, openAll: () -> Unit) : ScrollView(ctx) {
    init {
        val p = Prefs.of(ctx)
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; layoutDirection = L.dir(context) }
        val pad = ctx.dp(12f).toInt(); col.setPadding(pad, pad / 2, pad, pad)
        addView(col, LayoutParams(MATCH, WRAP))
        fun section(title: String, note: String?, opts: List<Pair<String, Boolean>>, pick: (Int) -> Unit) {
            col.addView(TextView(ctx).apply { text = title; textSize = 13f; setTextColor(t.fg); typeface = Fonts.w(600); setPadding(0, pad / 2, 0, pad / 3) })
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            opts.forEachIndexed { i, (label, on) ->
                row.addView(ctx.pill(label, t, on) { pick(i) }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = pad / 3 })
            }
            col.addView(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(row) })
            if (note != null) col.addView(TextView(ctx).apply { text = note; textSize = 11f; setTextColor(t.hint); setPadding(0, pad / 4, 0, 0) })
        }
        val swipe = p.getBoolean(Prefs.SWIPE, true)
        section(context.getString(R.string.swipe_on_the_space_bar_to), context.getString(R.string.when_on_the_key_is_hidden_2),
            listOf(context.getString(R.string.on) to swipe, context.getString(R.string.off) to !swipe)) { p.edit().putBoolean(Prefs.SWIPE, it == 0).apply(); onChanged() }
        val snd = p.getString(Prefs.SOUND, "modern")
        section(context.getString(R.string.key_sound), null, listOf("Modern" to (snd == "modern"), context.getString(R.string.classic) to (snd == "classic"), context.getString(R.string.none) to (snd == "off"))) {
            p.edit().putString(Prefs.SOUND, listOf("modern", "classic", "off")[it]).apply(); onChanged()
        }
        val dg = p.getString(Prefs.DIGITS, "ar")
        section(context.getString(R.string.number_shape), context.getString(R.string.long_press_a_digit_for_the),
            listOf(context.getString(R.string.arabic) to (dg == "ar"), "English 123" to (dg == "en"))) {
            p.edit().putString(Prefs.DIGITS, listOf("ar", "en")[it]).apply(); onChanged()
        }
        val er = p.getBoolean(Prefs.EMOJI_ROW, false)
        section(context.getString(R.string.emoji_row_above_the_letters), context.getString(R.string.your_8_most_used_emoji_one),
            listOf(context.getString(R.string.on) to er, context.getString(R.string.off) to !er)) { p.edit().putBoolean(Prefs.EMOJI_ROW, it == 0).apply(); onChanged() }
        val th = p.getString(Prefs.THEME, "auto")
        section(context.getString(R.string.theme), null, listOf(context.getString(R.string.follow_device) to (th == "auto"), context.getString(R.string.light) to (th == "light"), context.getString(R.string.dark) to (th == "dark"), context.getString(R.string.glass) to (th == "glass"), "Liquid" to (th == "liquid"), context.getString(R.string.theme_material) to (th == "material"))) {
            p.edit().putString(Prefs.THEME, listOf("auto", "light", "dark", "glass", "liquid", "material")[it]).apply(); onChanged()
        }
        col.addView(ctx.pill(context.getString(R.string.all_settings), t) { openAll() }, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = pad })
    }
}

/** The ⋯ panel: every tool as an icon tile. "تخصيص الشريط" picks which tools sit in the top bar, in tap order. */
@SuppressLint("ViewConstructor")
/** Tiles in rows of [cols], all in one parent so a dragged tile can float above the others. Mirrors itself in RTL. */
private class TileGrid(ctx: Context, private val cols: Int, private val cellH: Int, private val inset: Int) : ViewGroup(ctx) {
    init { clipChildren = false; clipToPadding = false }

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w); val cw = width / cols
        for (i in 0 until childCount) getChildAt(i).measure(
            MeasureSpec.makeMeasureSpec(cw - inset * 2, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(cellH - inset * 2, MeasureSpec.EXACTLY))
        setMeasuredDimension(width, ((childCount + cols - 1) / cols) * cellH)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val cw = (r - l) / cols
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        for (i in 0 until childCount) {
            val c = if (rtl) cols - 1 - i % cols else i % cols; val row = i / cols
            getChildAt(i).layout(c * cw + inset, row * cellH + inset, (c + 1) * cw - inset, (row + 1) * cellH - inset)
        }
    }
}

class MorePanel(ctx: Context, private val t: KbTheme, barIds: List<String>, private val onAction: (String) -> Unit,
                private val onBarChange: (List<String>) -> Unit, private val rtlText: Boolean = false,
                moreIds: List<String> = emptyList(), private val onMoreChange: (List<String>) -> Unit = {}) : LinearLayout(ctx) {
    private val bar = barIds.toMutableList()
    /** The order of the tools in this panel (those not on the bar), as you arranged them. */
    private val more = moreIds.toMutableList()
    /** The tools not on the bar, in your order (new ones at the end, in their usual order). */
    private fun rest() = Tools.ALL.filter { it.id !in bar && Tools.usable(context, it.id) }
        .sortedBy { more.indexOf(it.id).let { i -> if (i < 0) 1000 + Tools.ALL.indexOf(it) else i } }
    /** Using the tools; picking which ones sit on the bar; putting the bar's tools in order. */
    private enum class Step { USE, PICK, ORDER }
    private var step = Step.USE
    private val editing get() = step != Step.USE
    private val grid = LinearLayout(ctx).apply { orientation = VERTICAL; layoutDirection = L.dir(context); clipChildren = false; clipToPadding = false }
    private val head = LinearLayout(ctx)
    private val pad = ctx.dp(10f).toInt()

    init {
        orientation = VERTICAL; layoutDirection = L.dir(context)
        // two slim buttons side by side, no title: what they do is shown once, the first time the panel opens
        head.apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; layoutDirection = L.dir(context); setPadding(pad, pad * 2 / 3, pad, pad / 3) }
        addView(head, LayoutParams(MATCH, WRAP))
        addView(ScrollView(ctx).apply { addView(grid) }, LayoutParams(MATCH, 0, 1f))
        render()
    }

    /** A slim pill: an optional drawn icon and its label, centred together. */
    private fun headButton(text: String, on: Boolean, icon: Int = 0, click: () -> Unit) = LinearLayout(context).apply {
        orientation = HORIZONTAL; gravity = Gravity.CENTER; layoutDirection = L.dir(context)
        val fgc = if (on) t.onAcc else t.fg
        background = roundBg(if (on) t.acc else t.key, context.dp(10f), t.line, if (t.glass && !on) 2 else 0)
        val v = context.dp(7f).toInt(); setPadding(pad, v, pad, v)
        if (icon != 0) addView(android.widget.ImageView(context).apply { setImageDrawable(context.getDrawable(icon)!!.mutate().apply { setTint(fgc) }) },
            LayoutParams(context.dp(16f).toInt(), context.dp(16f).toInt()).apply { marginEnd = context.dp(6f).toInt() })
        addView(TextView(context).apply { this.text = text; textSize = 13f; typeface = Fonts.w(600); maxLines = 1; setTextColor(fgc) })
        setOnClickListener { click() }
    }

    private fun render() {
        head.removeAllViews()
        val lp = { LayoutParams(0, WRAP, 1f).apply { val m = pad / 4; setMargins(m, 0, m, 0) } }
        when (step) {
            Step.USE -> {
                head.addView(headButton(context.getString(R.string.more_reorder), false, R.drawable.ic_reorder) { step = Step.ORDER; render() }, lp())
                head.addView(headButton(context.getString(R.string.more_customize), false, R.drawable.ic_edit) { step = Step.PICK; render() }, lp())
            }
            Step.PICK -> {
                head.addView(headButton(context.getString(R.string.default_label), false) { bar.clear(); bar += Tools.DEFAULT; onBarChange(bar.toList()); render() }, lp())
                head.addView(headButton(context.getString(R.string.done), true, R.drawable.ic_done) { step = Step.USE; render() }, lp())
            }
            Step.ORDER -> head.addView(headButton(context.getString(R.string.done), true, R.drawable.ic_done) { step = Step.USE; render() }, lp())
        }
        grid.removeAllViews(); grid.setPadding(pad / 2, 0, pad / 2, pad)
        val chosen = bar.mapNotNull { Tools.get(it) }
        val rest = rest()
        when (step) {
            // what is already on the bar is one tap away there, so it is not repeated here
            Step.USE -> if (rest.isEmpty()) label(context.getString(R.string.all_tools_are_on_the_bar)) else addTiles(rest)
            // the bar's tools on top (tap to take one off), the others below (tap to put it on);
            // a long press on any of them, then a drag, moves it within its own group
            Step.PICK -> {
                label(context.getString(R.string.more_pick_hint))
                label(context.getString(R.string.on_the_bar, chosen.size, Tools.MAX))
                if (chosen.isEmpty()) label(context.getString(R.string.empty_pick_from_below))
                addTiles(chosen, order = bar) { onBarChange(bar.toList()) }
                if (rest.isNotEmpty()) { label(context.getString(R.string.other_tools)); addTiles(rest, order = syncMore(rest)) { onMoreChange(more.toList()) } }
            }
            // the bar's tools and the panel's tools, each dragged within its own group (no long press needed here)
            Step.ORDER -> {
                label(context.getString(R.string.more_drag))
                label(context.getString(R.string.on_the_bar, chosen.size, Tools.MAX))
                addTiles(chosen, order = bar) { onBarChange(bar.toList()) }
                if (rest.isNotEmpty()) {
                    label(context.getString(R.string.more_in_panel))
                    addTiles(rest, order = syncMore(rest)) { onMoreChange(more.toList()) }
                }
            }
        }
    }

    /** [more] holds exactly the panel's tools in their shown order, so a drag moves the right one. */
    private fun syncMore(rest: List<Tool>): MutableList<String> {
        if (more != rest.map { it.id }) { more.clear(); more += rest.map { it.id } }
        return more
    }

    private fun label(s: String) = grid.addView(TextView(context).apply {
        text = s; textSize = 12f; setTextColor(t.hint); typeface = Fonts.w(600); setPadding(pad, pad / 2, pad, 0)
    })

    /** A grid of [list]; with [order], its tiles can be dragged into a new order (saved by [save]). */
    private fun addTiles(list: List<Tool>, order: MutableList<String>? = null, save: () -> Unit = {}) {
        val inset = pad / 3
        val g = TileGrid(context, 4, context.dp(68f).toInt() + inset * 2, inset)
        val views = list.map { tile(it) }
        views.forEach { g.addView(it) }
        grid.addView(g, LayoutParams(MATCH, WRAP))
        if (order != null) views.indices.forEach { enableReorder(views, list, it, order, save) }
    }

    /** Long-press a tile (at once in the order step), then drag: the others slide out of the way; letting go saves the new order. */
    @SuppressLint("ClickableViewAccessibility")
    private fun enableReorder(views: List<View>, list: List<Tool>, i: Int, order: MutableList<String>, save: () -> Unit) {
        val v = views[i]
        val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
        var x0 = 0f; var y0 = 0f; var dragging = false; var slot = i
        fun cx(j: Int) = views[j].left + views[j].width / 2f
        fun cy(j: Int) = views[j].top + views[j].height / 2f
        val start = Runnable {
            dragging = true; slot = i
            v.isPressed = false; v.parent?.requestDisallowInterceptTouchEvent(true)
            v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            v.translationZ = context.dp(12f)
            v.animate().scaleX(1.1f).scaleY(1.1f).setDuration(110).start()
        }
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { x0 = e.rawX; y0 = e.rawY; dragging = false; v.postDelayed(start, if (step == Step.ORDER) 90 else 380); false }
                android.view.MotionEvent.ACTION_MOVE ->
                    if (!dragging) {
                        if (kotlin.math.abs(e.rawX - x0) > slop || kotlin.math.abs(e.rawY - y0) > slop) v.removeCallbacks(start)
                        false
                    } else {
                        v.translationX = e.rawX - x0; v.translationY = e.rawY - y0
                        val px = cx(i) + v.translationX; val py = cy(i) + v.translationY
                        var best = slot; var bd = Float.MAX_VALUE
                        for (j in views.indices) { val d = (px - cx(j)) * (px - cx(j)) + (py - cy(j)) * (py - cy(j)); if (d < bd) { bd = d; best = j } }
                        if (best != slot) {
                            order.remove(list[i].id); order.add(best, list[i].id); slot = best
                            for (j in views.indices) if (j != i) {
                                val sj = order.indexOf(list[j].id)
                                views[j].animate().translationX(cx(sj) - cx(j)).translationY(cy(sj) - cy(j)).setDuration(140).start()
                            }
                        }
                        true
                    }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    v.removeCallbacks(start)
                    if (dragging) { dragging = false; save(); render(); true } else false
                }
                else -> false
            }
        }
    }

    private fun tile(tool: Tool): View {
        val pos = bar.indexOf(tool.id)
        val selected = editing && pos >= 0
        val badge = step == Step.PICK || (step == Step.ORDER && pos >= 0)
        val fgc = if (selected) t.onAcc else t.fg
        val box = FrameLayout(context).apply {
            background = roundBg(if (selected) t.acc else t.key, context.dp(12f), t.line, if (t.glass) 2 else 0)
        }
        val col = LinearLayout(context).apply { orientation = VERTICAL; gravity = Gravity.CENTER }
        col.addView(android.widget.ImageView(context).apply {
            setImageDrawable(context.getDrawable(tool.icon)!!.mutate().apply { setTint(fgc) })
            if (rtlText && tool.id in Tools.DIRECTIONAL) scaleX = -1f
        }, LayoutParams(context.dp(26f).toInt(), context.dp(26f).toInt()))
        col.addView(TextView(context).apply {
            text = context.getString(tool.label); textSize = 11f; setTextColor(fgc); gravity = Gravity.CENTER; maxLines = 1
            ellipsize = TextUtils.TruncateAt.END; setPadding(pad / 3, pad / 3, pad / 3, 0)
        }, LayoutParams(MATCH, WRAP))
        box.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
        if (badge) box.addView(TextView(context).apply {
            text = if (pos >= 0) "${pos + 1}" else "+"
            textSize = 11f; gravity = Gravity.CENTER; typeface = Fonts.w(700)
            setTextColor(if (pos >= 0) t.acc else t.hint)
            background = roundBg(if (pos >= 0) fgc else 0, context.dp(9f), t.hint, if (pos >= 0) 0 else 2)
        }, FrameLayout.LayoutParams(context.dp(18f).toInt(), context.dp(18f).toInt(), Gravity.TOP or Gravity.END).apply { setMargins(0, pad / 2, pad / 2, 0) })
        box.setOnClickListener {
            if (!editing) { onAction(tool.id); return@setOnClickListener }
            if (step == Step.ORDER) return@setOnClickListener
            if (pos >= 0) bar.remove(tool.id)
            else if (bar.size >= Tools.MAX) { android.widget.Toast.makeText(context, context.getString(R.string.the_bar_already_has_tools_remove, Tools.MAX), android.widget.Toast.LENGTH_SHORT).show(); return@setOnClickListener }
            else bar += tool.id
            onBarChange(bar.toList()); render()
        }
        return box
    }
}

/** Translation strip shown above the toolbar while translate mode is on. */
@SuppressLint("ViewConstructor")
class TranslateBar(ctx: Context, val t: KbTheme, onTarget: () -> Unit, onSend: () -> Unit,
                   onSrcTap: (Int) -> Unit, onClose: () -> Unit) : LinearLayout(ctx) {
    /** Source language label (over the src box) and target label (over the dst box, taps to change). */
    val srcLang: TextView; val dstLang: TextView; val status: TextView; val src: CaretText; val dst: TextView
    init {
        orientation = VERTICAL; layoutDirection = L.dir(context)
        background = roundBg(t.bar, 0f)
        val pad = ctx.dp(8f).toInt(); setPadding(pad, pad / 2, pad, pad)
        // the ✕ sits over the ✓ column, so the two language names are free to centre over their own boxes
        val top = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fun label() = TextView(ctx).apply { textSize = 14f; setTextColor(t.fg); typeface = Fonts.w(700); gravity = Gravity.CENTER; maxLines = 1 }
        srcLang = label()
        dstLang = label().apply { setOnClickListener { onTarget() } }   // ▾ : taps to pick the target language
        // the arrow points the way of translation (source → target), the right way round for the writing direction
        val arrow = TextView(ctx).apply { text = if (L.isRtl(context)) "←" else "→"; textSize = 15f; setTextColor(t.hint); gravity = Gravity.CENTER; setPadding(pad / 2, 0, pad / 2, 0) }
        top.addView(srcLang, LayoutParams(0, WRAP, 1f))
        top.addView(arrow)
        top.addView(dstLang, LayoutParams(0, WRAP, 1f))
        top.addView(TextView(ctx).apply {
            text = "✕"; textSize = 15f; setTextColor(t.hint); gravity = Gravity.CENTER; setOnClickListener { onClose() }
        }, LayoutParams(ctx.dp(46f).toInt(), WRAP))
        addView(top)
        // a thin status line ("translating…"), centred, that collapses when there is nothing to say
        status = TextView(ctx).apply { textSize = 11f; setTextColor(t.hint); gravity = Gravity.CENTER; visibility = View.GONE }
        addView(status, LayoutParams(MATCH, WRAP).apply { topMargin = pad / 4 })
        val boxes = LinearLayout(ctx).apply { orientation = HORIZONTAL; setPadding(0, pad / 2, 0, 0) }
        fun TextView.boxStyle() = apply {
            textSize = 15f; setTextColor(t.fg); minHeight = ctx.dp(38f).toInt(); maxLines = 3; gravity = Gravity.CENTER_VERTICAL
            background = roundBg(t.key, ctx.dp(8f), t.line, if (t.glass) 2 else 0); setPadding(pad, pad / 2, pad, pad / 2)
            textDirection = TEXT_DIRECTION_FIRST_STRONG
        }
        src = CaretText(ctx, t.acc).apply { boxStyle(); hint = context.getString(R.string.type_here); setHintTextColor(t.hint) }
        // a tap puts the cursor where you touched, to fix a letter or a word in the middle
        src.setOnTouchListener { v, e ->
            if (e.action == android.view.MotionEvent.ACTION_UP && src.text.isNotEmpty()) onSrcTap(src.getOffsetForPosition(e.x, e.y))
            if (e.action == android.view.MotionEvent.ACTION_UP) v.performClick()
            true
        }
        dst = TextView(ctx).apply { boxStyle() }
        boxes.addView(src, LayoutParams(0, WRAP, 1f).apply { marginEnd = pad / 2 })
        boxes.addView(dst, LayoutParams(0, WRAP, 1f).apply { marginEnd = pad / 2 })
        boxes.addView(TextView(ctx).apply {
            text = "✓"; textSize = 18f; gravity = Gravity.CENTER; setTextColor(t.onAcc)
            background = roundBg(t.acc, ctx.dp(8f)); setOnClickListener { onSend() }
        }, LayoutParams(ctx.dp(46f).toInt(), MATCH))
        addView(boxes)
    }
}

/** A text box with a blinking cursor drawn at [caret]: the keyboard's own field, which no system cursor reaches. */
@SuppressLint("ViewConstructor", "AppCompatCustomView")
class CaretText(ctx: Context, private val color: Int) : TextView(ctx) {
    var caret = 0
        set(v) { field = v; shown = true; invalidate(); post { runCatching { bringPointIntoView(field.coerceIn(0, text.length)) } } }
    private var shown = true
    private val paint = android.graphics.Paint().apply { this.color = this@CaretText.color; strokeWidth = ctx.dp(2f) }
    private val blink = object : Runnable { override fun run() { shown = !shown; invalidate(); postDelayed(this, 530) } }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); postDelayed(blink, 530) }
    override fun onDetachedFromWindow() { removeCallbacks(blink); super.onDetachedFromWindow() }
    override fun onDraw(c: android.graphics.Canvas) {
        super.onDraw(c)
        val l = layout ?: return
        if (!shown) return
        val at = caret.coerceIn(0, text.length)
        val line = l.getLineForOffset(at)
        val x = l.getPrimaryHorizontal(at) + totalPaddingLeft
        val top = l.getLineTop(line) + totalPaddingTop
        val bottom = l.getLineBottom(line) + totalPaddingTop
        c.drawLine(x, top.toFloat(), x, bottom.toFloat(), paint)
    }
}

/** Quick keyboard-size control: a slider, "reset to 105%" and done. The panel keeps its height while you drag. */
@SuppressLint("ViewConstructor")
class SizePanel(ctx: Context, private val t: KbTheme, private val prefs: android.content.SharedPreferences,
                private val onApply: () -> Unit, private val onDone: () -> Unit) : LinearLayout(ctx) {
    init {
        orientation = VERTICAL; layoutDirection = L.dir(context); gravity = Gravity.CENTER
        val pad = ctx.dp(16f).toInt()
        setPadding(pad, pad, pad, pad)
        val cur = prefs.getInt(Prefs.HEIGHT, 100).coerceIn(70, 140)
        val head = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(TextView(ctx).apply { text = context.getString(R.string.keyboard_size); textSize = 17f; setTextColor(t.fg); typeface = Fonts.w(600) }, LayoutParams(0, WRAP, 1f))
        val value = TextView(ctx).apply { text = "$cur%"; textSize = 17f; setTextColor(t.acc); typeface = Fonts.w(700); textDirection = View.TEXT_DIRECTION_LTR }
        head.addView(value)
        addView(head, LayoutParams(MATCH, WRAP))
        val seek = android.widget.SeekBar(ctx).apply {
            max = 70; progress = cur - 70
            progressTintList = android.content.res.ColorStateList.valueOf(t.acc); thumbTintList = android.content.res.ColorStateList.valueOf(t.acc)
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: android.widget.SeekBar?, p: Int, fromUser: Boolean) {
                    prefs.edit().putInt(Prefs.HEIGHT, 70 + p).apply(); value.text = "${70 + p}%"; onApply()
                }
                override fun onStartTrackingTouch(s: android.widget.SeekBar?) {}
                override fun onStopTrackingTouch(s: android.widget.SeekBar?) {}
            })
        }
        addView(seek, LayoutParams(MATCH, WRAP).apply { topMargin = pad; bottomMargin = pad })
        val row = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER }
        row.addView(ctx.pill(context.getString(R.string.reset_to_105), t) { seek.progress = 105 - 70 }, LayoutParams(WRAP, WRAP).apply { marginEnd = pad })
        row.addView(ctx.pill(context.getString(R.string.done), t, on = true) { onDone() })
        addView(row)
    }
}

/**
 * GIF picker. Light on purpose: one request per search, tiny still previews in a 3-column grid (nothing animates),
 * the GIF itself is downloaded only when you tap it. The search word is the word you were typing.
 */
@SuppressLint("ViewConstructor", "NotifyDataSetChanged")
class GifPanel(ctx: Context, private val t: KbTheme, private val key: String, private val lang: String, startQuery: String?,
               private val onPick: (GifItem) -> Unit, private val onBack: () -> Unit) : LinearLayout(ctx) {
    /** Searches run here and stop when the panel closes: an answer never lands in a panel that is gone. */
    private val scope = Background.screen()
    private val items = ArrayList<GifItem>()
    private val grid = RecyclerView(ctx)
    private val status = TextView(ctx)
    private var seq = 0

    private companion object {
        // label shown (a string resource) -> what is searched (English finds the most GIFs)
        val CATS = listOf(R.string.trending to "", R.string.ok to "ok", R.string.thanks to "thank you", R.string.laugh to "laugh", R.string.love to "love", R.string.sad to "sad", R.string.wow to "wow", R.string.angry to "angry", R.string.congrats to "congratulations", R.string.good_morning to "good morning", R.string.tired to "tired")
        val cache = HashMap<String, List<GifItem>>()
    }

    init {
        orientation = VERTICAL; layoutDirection = L.dir(context)
        val pad = ctx.dp(8f).toInt()
        val chips = LinearLayout(ctx).apply { orientation = HORIZONTAL; setPadding(pad, pad, pad, pad / 2) }
        CATS.forEach { (label, q) -> chips.addView(ctx.pill(ctx.getString(label), t) { search(q) }.apply { textSize = 13f }, LayoutParams(WRAP, WRAP).apply { marginEnd = pad / 2 }) }
        addView(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(chips) }, LayoutParams(MATCH, WRAP))

        val body = FrameLayout(ctx)
        grid.layoutManager = GridLayoutManager(ctx, 3)
        grid.adapter = Adapter()
        body.addView(grid, FrameLayout.LayoutParams(MATCH, MATCH))
        status.apply { textSize = 14f; setTextColor(t.hint); gravity = Gravity.CENTER; setPadding(pad * 2, pad, pad * 2, pad) }
        body.addView(status, FrameLayout.LayoutParams(MATCH, MATCH))
        addView(body, LayoutParams(MATCH, 0, 1f))

        val bottom = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(pad, pad / 2, pad, pad / 2) }
        bottom.addView(ctx.pill(context.getString(R.string.abc), t) { onBack() })
        bottom.addView(TextView(ctx).apply { text = "Powered by GIPHY"; textSize = 11f; setTextColor(t.hint); gravity = Gravity.CENTER }, LayoutParams(0, WRAP, 1f))
        addView(bottom, LayoutParams(MATCH, WRAP))

        if (key.isBlank()) status.text = context.getString(R.string.gif_is_not_enabled_in_this)
        else search(startQuery.orEmpty())
    }

    private fun search(q: String) {
        val my = ++seq
        cache[q]?.let { show(it); return }
        status.text = context.getString(R.string.loading); status.visibility = VISIBLE
        scope.launch {
            val res = withContext(Dispatchers.IO) { runCatching { GifApi.fetch(key, q, lang) } }
            run {
                if (my != seq) return@run
                res.onSuccess { if (it.isNotEmpty()) cache[q] = it; show(it) }
                res.onFailure {
                    status.text = when ((it as? GifException)?.reason) {
                        "key" -> context.getString(R.string.the_gif_service_isn_t_working)
                        "limit" -> context.getString(R.string.the_hourly_free_limit_was_reached)
                        else -> context.getString(R.string.no_internet_or_the_service_is)
                    }
                }
            }
        }
    }

    override fun onDetachedFromWindow() { scope.cancel(); super.onDetachedFromWindow() }

    private fun show(list: List<GifItem>) {
        items.clear(); items.addAll(list)
        grid.adapter?.notifyDataSetChanged(); grid.scrollToPosition(0)
        status.visibility = if (list.isEmpty()) VISIBLE else GONE
        if (list.isEmpty()) status.text = context.getString(R.string.no_results)
    }

    private inner class Adapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = items.size
        override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder {
            val m = context.dp(3f).toInt()
            val cell = (parent.measuredWidth / 3).coerceAtLeast(context.dp(80f).toInt())
            val iv = android.widget.ImageView(context).apply {
                scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                background = roundBg(t.key, context.dp(10f))
                clipToOutline = true
                layoutParams = RecyclerView.LayoutParams(cell, cell * 3 / 4 + m * 2).apply { setMargins(m, m, m, m) }
            }
            return object : RecyclerView.ViewHolder(iv) {}
        }
        override fun onBindViewHolder(h: RecyclerView.ViewHolder, i: Int) {
            val item = items[i]
            val iv = h.itemView as android.widget.ImageView
            GifImages.load(item.preview, iv)
            iv.setOnClickListener { onPick(item) }
        }
    }
}

/**
 * Shown once, the first time a panel opens, in its place: what it does and how to make it yours, in a few lines that
 * come in one after the other. "Got it" opens the panel itself; the intro never shows again.
 */
@SuppressLint("ViewConstructor")
class PanelIntro(ctx: Context, t: KbTheme, icon: Int, title: String, lines: List<String>, extra: Pair<String, () -> Unit>?, onDone: () -> Unit) : ScrollView(ctx) {
    init {
        isFillViewport = true
        val pad = ctx.dp(14f).toInt()
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; layoutDirection = L.dir(context); setPadding(pad, pad, pad, pad) }
        addView(col, LayoutParams(MATCH, MATCH))
        val anim = ArrayList<View>()
        // the panel's own icon in a soft accent circle
        col.addView(FrameLayout(ctx).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor((t.acc and 0xFFFFFF) or 0x2E000000) }
            addView(android.widget.ImageView(ctx).apply { setImageDrawable(ctx.getDrawable(icon)!!.mutate().apply { setTint(t.acc) }) },
                FrameLayout.LayoutParams(ctx.dp(26f).toInt(), ctx.dp(26f).toInt(), Gravity.CENTER))
        }.also { anim += it }, LinearLayout.LayoutParams(ctx.dp(44f).toInt(), ctx.dp(44f).toInt()))
        col.addView(TextView(ctx).apply { text = title; textSize = 16f; typeface = Fonts.w(700); setTextColor(t.fg); gravity = Gravity.CENTER; setPadding(0, pad / 3, 0, pad / 2) }.also { anim += it })
        lines.forEach { l ->
            col.addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; layoutDirection = L.dir(context)
                background = roundBg(t.key, ctx.dp(12f), t.line, if (t.glass) 2 else 0)
                setPadding(pad, pad / 2, pad, pad / 2)
                addView(View(ctx).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(t.acc) } },
                    LinearLayout.LayoutParams(ctx.dp(7f).toInt(), ctx.dp(7f).toInt()).apply { marginEnd = pad * 2 / 3 })
                addView(TextView(ctx).apply { text = l; textSize = 13.5f; setTextColor(t.fg); textDirection = TEXT_DIRECTION_LOCALE }, LinearLayout.LayoutParams(0, WRAP, 1f))
            }.also { anim += it }, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = pad / 3 })
        }
        val btns = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; layoutDirection = L.dir(context) }
        extra?.let { (label, go) -> btns.addView(ctx.pill(label, t) { go() }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = pad / 2 }) }
        btns.addView(ctx.pill(ctx.getString(R.string.intro_got_it), t, on = true) { onDone() })
        col.addView(btns.also { anim += it }, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = pad / 2 })
        // the rows rise in one after the other
        anim.forEachIndexed { i, v ->
            v.alpha = 0f; v.translationY = ctx.dp(14f)
            v.animate().alpha(1f).translationY(0f).setStartDelay(60L + i * 70L).setDuration(260).setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        }
    }
}
