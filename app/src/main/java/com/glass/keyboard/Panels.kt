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

private fun Context.dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)
private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun roundBg(color: Int, radius: Float, stroke: Int = 0, strokeW: Int = 0) = GradientDrawable().apply {
    setColor(color); cornerRadius = radius; if (strokeW > 0) setStroke(strokeW, stroke)
}

fun Context.pill(text: String, t: KbTheme, on: Boolean = false, click: () -> Unit): TextView = TextView(this).apply {
    this.text = text; textSize = 14f; gravity = Gravity.CENTER
    setTextColor(if (on) (if (t.glass) t.popSelFg else t.bar) else t.fg)
    background = roundBg(if (on) t.acc else t.key, dp(9f), t.line, if (t.glass) 2 else 0)
    setPadding(dp(12f).toInt(), dp(7f).toInt(), dp(12f).toInt(), dp(7f).toInt())
    setOnClickListener { click() }
}

/** Emoji grid with category tabs; uses the imported emoji font when there is one. */
@SuppressLint("ViewConstructor", "NotifyDataSetChanged")
class EmojiPanel(ctx: Context, t: KbTheme, face: Typeface?, recent: List<String>, onEmoji: (String) -> Unit, onAbc: () -> Unit, onBack: () -> Unit) : LinearLayout(ctx) {
    private sealed class Item { class H(val title: String) : Item(); class E(val e: String) : Item() }
    init {
        orientation = VERTICAL
        val groups = JSONArray(ctx.assets.open("emoji.json").bufferedReader().readText())
        val titles = mapOf("smileys_emotion" to "😀", "people_body" to "👋", "animals_nature" to "🐻", "food_drink" to "🍔",
            "travel_places" to "🚗", "activities" to "⚽", "objects" to "💡", "symbols" to "❤️", "flags" to "🏳️")
        val names = mapOf("smileys_emotion" to "وشوش ومشاعر", "people_body" to "ناس", "animals_nature" to "حيوانات وطبيعة", "food_drink" to "أكل وشرب",
            "travel_places" to "سفر وأماكن", "activities" to "أنشطة", "objects" to "حاجات", "symbols" to "رموز", "flags" to "أعلام")
        val items = ArrayList<Item>(); val starts = ArrayList<Pair<String, Int>>()
        if (recent.isNotEmpty()) { starts += "🕘" to items.size; items += Item.H("الأكتر استخدامًا"); recent.forEach { items += Item.E(it) } }
        for (i in 0 until groups.length()) {
            val g = groups.getJSONObject(i); val n = g.getString("n")
            starts += (titles[n] ?: "•") to items.size
            items += Item.H(names[n] ?: n)
            val a = g.getJSONArray("e"); for (j in 0 until a.length()) items += Item.E(a.getString(j))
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
        addView(rv, LayoutParams(MATCH, 0, 1f))
        val tabs = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; layoutDirection = LAYOUT_DIRECTION_LTR }
        fun tab(label: String, w: Float, fn: Boolean, click: () -> Unit) = TextView(ctx).apply {
            text = label; gravity = Gravity.CENTER; textSize = if (fn) 14f else 19f; setTextColor(t.fg)
            if (!fn && face != null) typeface = face
            if (fn) { typeface = Fonts.w(600); background = roundBg(t.fn, ctx.dp(6f)) }
            setOnClickListener { click() }
            layoutParams = LayoutParams(0, ctx.dp(38f).toInt(), w).apply { setMargins(ctx.dp(3f).toInt(), 0, ctx.dp(3f).toInt(), 0) }
        }
        tabs.addView(tab("ABC", 1.3f, true) { onAbc() })
        starts.forEach { (icon, pos) -> tabs.addView(tab(icon, 1f, false) { glm.scrollToPositionWithOffset(pos, 0) }) }
        val back = tab("", 1.3f, true) {}.apply {
            background = roundBg(t.fn, ctx.dp(6f))
            setCompoundDrawablesRelativeWithIntrinsicBounds(null, ctx.getDrawable(R.drawable.ic_backspace)!!.mutate().apply { setTint(t.fg) }, null, null)
            setPadding(0, ctx.dp(6f).toInt(), 0, 0)
        }
        var repeat: Runnable? = null
        back.setOnTouchListener { v, e ->
            when (e.action) {
                android.view.MotionEvent.ACTION_DOWN -> { onBack(); repeat = object : Runnable { override fun run() { onBack(); v.postDelayed(this, 60) } }; v.postDelayed(repeat, 420) }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> repeat?.let { v.removeCallbacks(it) }
            }
            true
        }
        tabs.addView(back)
        addView(tabs, LayoutParams(MATCH, WRAP).apply { setMargins(ctx.dp(4f).toInt(), ctx.dp(4f).toInt(), ctx.dp(4f).toInt(), ctx.dp(8f).toInt()) })
    }
}

/** Clipboard history list. */
@SuppressLint("ViewConstructor")
class ClipPanel(ctx: Context, t: KbTheme, store: ClipStore, onPick: (String) -> Unit) : ScrollView(ctx) {
    private val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; layoutDirection = LAYOUT_DIRECTION_RTL }
    init {
        addView(list, LayoutParams(MATCH, WRAP))
        val pad = ctx.dp(10f).toInt()
        list.setPadding(pad, pad / 2, pad, pad)
        fun rebuild() {
            list.removeAllViews()
            list.addView(TextView(ctx).apply { text = "الحافظة · النص بيفضل أسبوع · اضغط مطوّل علشان تثبّت"; textSize = 12f; setTextColor(t.hint); setPadding(4, 4, 4, pad / 2) })
            store.purge()
            val items = store.sorted()
            if (items.isEmpty()) list.addView(TextView(ctx).apply {
                text = "انسخ أي نص وهيظهر هنا"; textSize = 15f; setTextColor(t.hint); gravity = Gravity.CENTER; setPadding(0, pad * 4, 0, 0)
            })
            items.forEach { c ->
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    background = roundBg(t.key, ctx.dp(10f), t.line, if (t.glass) 2 else 0)
                    setPadding(pad, pad * 3 / 4, pad / 2, pad * 3 / 4)
                }
                row.addView(TextView(ctx).apply {
                    text = (if (c.pinned) "📌 " else "") + c.text; textSize = 15f; setTextColor(t.fg); maxLines = 3; ellipsize = TextUtils.TruncateAt.END
                    textDirection = TEXT_DIRECTION_FIRST_STRONG
                }, LinearLayout.LayoutParams(0, WRAP, 1f))
                row.addView(TextView(ctx).apply { text = store.ageLabel(c); textSize = 11f; setTextColor(t.hint); setPadding(pad / 2, 0, pad / 2, 0) })
                row.addView(TextView(ctx).apply {
                    text = "✕"; textSize = 15f; setTextColor(t.hint); setPadding(pad / 2, 0, pad / 2, 0)
                    setOnClickListener { store.remove(c); rebuild() }
                })
                row.setOnClickListener { onPick(c.text) }
                row.setOnLongClickListener { store.togglePin(c); rebuild(); true }
                list.addView(row, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = pad / 2 })
            }
        }
        rebuild()
    }
}

/** The ⚙️ panel: quick settings shown inside the keyboard. */
@SuppressLint("ViewConstructor")
class QuickSettingsPanel(ctx: Context, t: KbTheme, onChanged: () -> Unit, openAll: () -> Unit) : ScrollView(ctx) {
    init {
        val p = Prefs.of(ctx)
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; layoutDirection = LAYOUT_DIRECTION_RTL }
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
        section("السحب على المسافة لتغيير اللغة", "لو شغال، زرار 🌐 بيختفي. لو مقفول، الزرار بيظهر.",
            listOf("شغال" to swipe, "مقفول" to !swipe)) { p.edit().putBoolean(Prefs.SWIPE, it == 0).apply(); onChanged() }
        val snd = p.getString(Prefs.SOUND, "ios")
        section("صوت الضغط", null, listOf("iOS" to (snd == "ios"), "Modern" to (snd == "modern"), "بدون" to (snd == "off"))) {
            p.edit().putString(Prefs.SOUND, listOf("ios", "modern", "off")[it]).apply(); onChanged()
        }
        val th = p.getString(Prefs.THEME, "auto")
        section("الثيم", null, listOf("حسب الجهاز" to (th == "auto"), "فاتح" to (th == "light"), "غامق" to (th == "dark"), "زجاجي" to (th == "glass"), "Liquid" to (th == "liquid"))) {
            p.edit().putString(Prefs.THEME, listOf("auto", "light", "dark", "glass", "liquid")[it]).apply(); onChanged()
        }
        col.addView(ctx.pill("كل الإعدادات ←", t) { openAll() }, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = pad })
    }
}

/** The ⋯ panel: every tool as an icon tile. "تخصيص الشريط" picks which tools sit in the top bar, in tap order. */
@SuppressLint("ViewConstructor")
class MorePanel(ctx: Context, private val t: KbTheme, barIds: List<String>, private val onAction: (String) -> Unit,
                private val onBarChange: (List<String>) -> Unit) : LinearLayout(ctx) {
    private val bar = barIds.toMutableList()
    private var editing = false
    private val grid = LinearLayout(ctx).apply { orientation = VERTICAL; layoutDirection = LAYOUT_DIRECTION_RTL }
    private val title = TextView(ctx); private val sub = TextView(ctx)
    private val editBtn: TextView; private val resetBtn: TextView
    private val pad = ctx.dp(10f).toInt()

    init {
        orientation = VERTICAL; layoutDirection = LAYOUT_DIRECTION_RTL
        val head = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(pad + pad / 2, pad, pad, pad / 3) }
        val texts = LinearLayout(ctx).apply { orientation = VERTICAL }
        title.apply { textSize = 15f; setTextColor(t.fg); typeface = Fonts.w(600) }
        sub.apply { textSize = 11f; setTextColor(t.hint) }
        texts.addView(title); texts.addView(sub)
        head.addView(texts, LayoutParams(0, WRAP, 1f))
        resetBtn = ctx.pill("الافتراضي", t) { bar.clear(); bar += Tools.DEFAULT; onBarChange(bar.toList()); render() }.apply { textSize = 12f }
        head.addView(resetBtn, LayoutParams(WRAP, WRAP).apply { marginEnd = pad / 2 })
        editBtn = ctx.pill("", t) { editing = !editing; render() }.apply { textSize = 12f }
        head.addView(editBtn)
        addView(head)
        addView(ScrollView(ctx).apply { addView(grid) }, LayoutParams(MATCH, 0, 1f))
        render()
    }

    private fun render() {
        title.text = if (editing) "تخصيص الشريط" else "الأدوات"
        sub.text = if (editing) "اختار لحد ${Tools.MAX} أدوات تظهر فوق الكيبورد، بالترتيب اللي بتدوس بيه" else "اضغط على أي أداة علشان تستخدمها"
        editBtn.text = if (editing) "تم ✓" else "✎ تخصيص الشريط"
        editBtn.background = roundBg(if (editing) t.acc else t.key, context.dp(9f), t.line, if (t.glass) 2 else 0)
        editBtn.setTextColor(if (editing) (if (t.glass) t.popSelFg else t.bar) else t.fg)
        resetBtn.visibility = if (editing) VISIBLE else GONE
        grid.removeAllViews(); grid.setPadding(pad / 2, 0, pad / 2, pad)
        if (!editing) { addTiles(Tools.ALL); return }
        // Editing: the tools already on the bar are listed once, on top (tap to remove); only the rest is offered below.
        val chosen = bar.mapNotNull { Tools.get(it) }
        label("في الشريط (${chosen.size}/${Tools.MAX})")
        if (chosen.isEmpty()) label("فاضي، اختار من اللي تحت")
        addTiles(chosen)
        val rest = Tools.ALL.filter { it.id !in bar }
        if (rest.isNotEmpty()) { label("أدوات تانية"); addTiles(rest) }
    }

    private fun label(s: String) = grid.addView(TextView(context).apply {
        text = s; textSize = 12f; setTextColor(t.hint); typeface = Fonts.w(600); setPadding(pad, pad / 2, pad, 0)
    })

    private fun addTiles(list: List<Tool>) {
        val cols = 4
        list.chunked(cols).forEach { chunk ->
            val row = LinearLayout(context).apply { orientation = HORIZONTAL }
            chunk.forEach { tool -> row.addView(tile(tool), LayoutParams(0, context.dp(68f).toInt(), 1f).apply { setMargins(pad / 3, pad / 3, pad / 3, pad / 3) }) }
            repeat(cols - chunk.size) { row.addView(View(context), LayoutParams(0, 1, 1f)) }
            grid.addView(row)
        }
    }

    private fun tile(tool: Tool): View {
        val pos = bar.indexOf(tool.id)
        val selected = editing && pos >= 0
        val fgc = if (selected) (if (t.glass) t.popSelFg else t.bar) else t.fg
        val box = FrameLayout(context).apply {
            background = roundBg(if (selected) t.acc else t.key, context.dp(12f), t.line, if (t.glass) 2 else 0)
        }
        val col = LinearLayout(context).apply { orientation = VERTICAL; gravity = Gravity.CENTER }
        col.addView(android.widget.ImageView(context).apply {
            setImageDrawable(context.getDrawable(tool.icon)!!.mutate().apply { setTint(fgc) })
        }, LayoutParams(context.dp(26f).toInt(), context.dp(26f).toInt()))
        col.addView(TextView(context).apply {
            text = tool.label; textSize = 11f; setTextColor(fgc); gravity = Gravity.CENTER; maxLines = 1
            ellipsize = TextUtils.TruncateAt.END; setPadding(pad / 3, pad / 3, pad / 3, 0)
        }, LayoutParams(MATCH, WRAP))
        box.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
        if (editing) box.addView(TextView(context).apply {
            text = if (pos >= 0) "${pos + 1}" else "+"
            textSize = 11f; gravity = Gravity.CENTER; typeface = Fonts.w(700)
            setTextColor(if (pos >= 0) t.acc else t.hint)
            background = roundBg(if (pos >= 0) fgc else 0, context.dp(9f), t.hint, if (pos >= 0) 0 else 2)
        }, FrameLayout.LayoutParams(context.dp(18f).toInt(), context.dp(18f).toInt(), Gravity.TOP or Gravity.END).apply { setMargins(0, pad / 2, pad / 2, 0) })
        box.setOnClickListener {
            if (!editing) { onAction(tool.id); return@setOnClickListener }
            if (pos >= 0) bar.remove(tool.id)
            else if (bar.size >= Tools.MAX) { android.widget.Toast.makeText(context, "الشريط فيه ${Tools.MAX} أدوات بالفعل. شيل واحدة الأول.", android.widget.Toast.LENGTH_SHORT).show(); return@setOnClickListener }
            else bar += tool.id
            onBarChange(bar.toList()); render()
        }
        return box
    }
}

/** Translation strip shown under the toolbar while translate mode is on. */
@SuppressLint("ViewConstructor")
class TranslateBar(ctx: Context, val t: KbTheme, onTarget: () -> Unit, onSend: () -> Unit) : LinearLayout(ctx) {
    val langs: TextView; val status: TextView; val src: TextView; val dst: TextView
    init {
        orientation = VERTICAL; layoutDirection = LAYOUT_DIRECTION_RTL
        background = roundBg(t.bar, 0f)
        val pad = ctx.dp(8f).toInt(); setPadding(pad, pad / 2, pad, pad)
        val top = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        langs = ctx.pill("", t) { onTarget() }.apply { textSize = 13f; setPadding(pad * 3 / 2, pad / 3, pad * 3 / 2, pad / 3) }
        top.addView(langs)
        status = TextView(ctx).apply { textSize = 11f; setTextColor(t.hint); setPadding(pad, 0, pad, 0) }
        top.addView(status, LayoutParams(0, WRAP, 1f))
        addView(top)
        val boxes = LinearLayout(ctx).apply { orientation = HORIZONTAL; setPadding(0, pad / 2, 0, 0) }
        fun box() = TextView(ctx).apply {
            textSize = 15f; setTextColor(t.fg); minHeight = ctx.dp(38f).toInt(); maxLines = 3; gravity = Gravity.CENTER_VERTICAL
            background = roundBg(t.key, ctx.dp(8f), t.line, if (t.glass) 2 else 0); setPadding(pad, pad / 2, pad, pad / 2)
            textDirection = TEXT_DIRECTION_FIRST_STRONG
        }
        src = box().apply { hint = "اكتب هنا…"; setHintTextColor(t.hint) }
        dst = box()
        boxes.addView(src, LayoutParams(0, WRAP, 1f).apply { marginEnd = pad / 2 })
        boxes.addView(dst, LayoutParams(0, WRAP, 1f).apply { marginEnd = pad / 2 })
        boxes.addView(TextView(ctx).apply {
            text = "✓"; textSize = 18f; gravity = Gravity.CENTER; setTextColor(if (t.glass) t.popSelFg else t.bar)
            background = roundBg(t.acc, ctx.dp(8f)); setOnClickListener { onSend() }
        }, LayoutParams(ctx.dp(46f).toInt(), MATCH))
        addView(boxes)
    }
}
