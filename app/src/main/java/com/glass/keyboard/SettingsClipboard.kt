package com.glass.keyboard

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

// The clipboard page of the settings, moved out of SettingsActivity.kt.

/** The clipboard on its own page: search, tabs (kinds and your sections), each item with pin / copy / file / delete. */
internal fun SettingsActivity.clipPage() {
    val store = ClipStore.shared(this)
    store.purge()
    val search = EditText(this).apply {
        hint = "🔍  " + a.getString(R.string.search_the_clipboard); setText(clipQuery); setSingleLine()
        setTextColor(fg); setHintTextColor(muted); textSize = 15f
        background = cardBg(dp(16).toFloat()); setPadding(dp(16), dp(13), dp(16), dp(13))
    }
    col.addView(search, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
    val tabsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; layoutDirection = L.dir(a) }
    col.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(tabsRow) },
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
    val listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    col.addView(listBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })

    lateinit var render: () -> Unit
    fun chip(label: String, on: Boolean, click: () -> Unit) = TextView(this).apply {
        text = label; textSize = 13f; typeface = semi; setTextColor(if (on) onAcc else fg)
        background = round(if (on) acc else card, dp(18).toFloat()); setPadding(dp(14), dp(8), dp(14), dp(8))
        setOnClickListener { click() }
    }
    fun renderTabs() {
        tabsRow.removeAllViews()
        val tabs = ArrayList<Pair<String, String>>()
        tabs += "all" to a.getString(R.string.all)
        tabs += "pinned" to "📌 " + a.getString(R.string.pinned_2)
        tabs += ClipTabs.kinds(this)
        store.cats().forEach { tabs += "cat:$it" to "📁 $it" }
        if (tabs.none { it.first == clipTab }) clipTab = "all"
        tabs.forEach { (id, label) ->
            tabsRow.addView(chip("$label  ${store.filtered(id).size}", id == clipTab) { clipTab = id; render() },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })
        }
        tabsRow.addView(chip("+ " + a.getString(R.string.new_section), false) { askText(a.getString(R.string.section_name), "") { n -> store.addCat(n); clipTab = "cat:${n.trim().take(24)}"; render() } })
    }
    fun renderList() {
        listBox.removeAllViews()
        val items = store.filtered(clipTab, clipQuery)
        if (items.isEmpty()) listBox.addView(TextView(this).apply {
            text = a.getString(if (clipQuery.isBlank()) R.string.nothing_here_yet else R.string.no_results); textSize = 15f; setTextColor(muted); gravity = Gravity.CENTER
            setPadding(0, dp(36), 0, dp(36))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        items.forEach { c -> listBox.addView(clipCard(store, c, render), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }) }
    }
    render = { renderTabs(); renderList() }
    search.addTextChangedListener(object : android.text.TextWatcher {
        override fun afterTextChanged(e: android.text.Editable?) { clipQuery = e?.toString() ?: ""; renderList() }
        override fun beforeTextChanged(x: CharSequence?, st: Int, c: Int, af: Int) {}
        override fun onTextChanged(x: CharSequence?, st: Int, b: Int, c: Int) {}
    })
    render()

    card {
        actionRow(a.getString(R.string.new_text), a.getString(R.string.write_a_text_to_keep_and), "+") {
            askText(a.getString(R.string.new_text), "", multi = true) { txt -> store.addNote(txt, clipTab.removePrefix("cat:").takeIf { clipTab.startsWith("cat:") } ?: ""); render() }
        }
        if (clipTab.startsWith("cat:")) {
            val name = clipTab.substring(4)
            actionRow(a.getString(R.string.rename_section), name, null) {
                askText(a.getString(R.string.section_name), name) { n ->
                    val nn = n.trim().take(24)
                    if (nn.isEmpty() || nn == name || nn in store.cats()) return@askText
                    val moved = store.filtered(clipTab)
                    store.addCat(nn); moved.forEach { store.setCat(it, nn) }; store.removeCat(name); clipTab = "cat:$nn"; render()
                }
            }
            actionRow(a.getString(R.string.delete_section), a.getString(R.string.its_items_go_back_to_the), null) { store.removeCat(name); clipTab = "all"; render(); build() }
        }
    }
    card {
        // screenshots: the new one in the strip, the last week's at the top of the keyboard's clipboard
        switchRowRaw(a.getString(R.string.shots_setting), a.getString(R.string.shots_setting_sub), Shots.enabled(prefs)) { on ->
            prefs.edit().putBoolean(Prefs.SHOTS, on).apply()
            if (on && !Shots.allowed(a)) a.requestPermissions(arrayOf(Shots.permission()), 7)
        }
        if (Shots.enabled(prefs) && !Shots.allowed(a))
            actionRow(a.getString(R.string.shots_show_here), a.getString(R.string.shots_allow), "›") { a.requestPermissions(arrayOf(Shots.permission()), 7) }
    }
    card {
        segmentRow(a.getString(R.string.keep_clipboard_items_for), listOf("1" to a.getString(R.string.n_1_hour), "24" to a.getString(R.string.n_1_day), "168" to a.getString(R.string.n_1_week), "0" to a.getString(R.string.always)),
            prefs.getInt(Prefs.CLIP_KEEP, 168).toString()) { prefs.edit().putInt(Prefs.CLIP_KEEP, it.toInt()).apply() }
        note(a.getString(R.string.pinned_items_and_those_in_your))
        var armed = false
        val clr = actionRow(a.getString(R.string.clear_all_except_pinned), null, null) {}
        clr.setOnClickListener {
            if (!armed) { armed = true; clr.findViewWithTag<TextView>("title").text = a.getString(R.string.tap_again_to_confirm); return@setOnClickListener }
            store.clearUnpinned(); build()
        }
    }
}

/** One clipboard item: its text, what it is and when, and its actions. Tapping it copies it. */
private fun SettingsActivity.clipCard(store: ClipStore, c: ClipStore.Clip, render: () -> Unit) = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL; background = cardBg(dp(18).toFloat()); setPadding(dp(16), dp(14), dp(10), dp(8))
    addView(TextView(this@clipCard).apply {
        text = c.text.preview(400); textSize = 15f; setTextColor(fg); maxLines = 4; ellipsize = android.text.TextUtils.TruncateAt.END
        textDirection = View.TEXT_DIRECTION_FIRST_STRONG; setPadding(0, 0, dp(6), 0)
    })
    val meta = LinearLayout(this@clipCard).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(8), 0, 0) }
    val kind = mapOf("link" to "🔗 " + a.getString(R.string.link), "email" to "✉️ " + a.getString(R.string.email), "phone" to "🔢 " + a.getString(R.string.number), "text" to "📝 " + a.getString(R.string.text))[c.kind]
    val age = ClipStore.shared(a).let { if (c.pinned || c.cat.isNotEmpty()) "" else "  ·  " + it.ageLabel(a, c) }
    meta.addView(TextView(this@clipCard).apply {
        text = kind + age + (if (c.cat.isNotEmpty()) "  ·  📁 ${c.cat}" else "") + (if (c.text.length > 400) "  ·  " + a.resources.getQuantityString(R.plurals.characters_count, c.text.length, c.text.length) else "")
        textSize = 12f; setTextColor(muted)
    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    fun act(sym: String, on: Boolean = true, click: () -> Unit) = meta.addView(TextView(this@clipCard).apply {
        text = sym; textSize = 17f; alpha = if (on) 1f else 0.45f; setPadding(dp(9), dp(6), dp(9), dp(6)); setOnClickListener { click() }
    })
    act("📌", c.pinned) { store.togglePin(c); render() }
    act("📁") {
        val cats = store.cats()
        val names = (listOf(a.getString(R.string.no_section)) + cats + ("+ " + a.getString(R.string.new_section))).toTypedArray()
        android.app.AlertDialog.Builder(a, dialogTheme).setTitle(a.getString(R.string.put_in_a_section)).setItems(names) { _, i ->
            when {
                i == 0 -> { store.setCat(c, ""); render() }
                i <= cats.size -> { store.setCat(c, cats[i - 1]); render() }
                else -> askText(a.getString(R.string.section_name), "") { n -> store.addCat(n); store.setCat(c, n.trim().take(24)); render() }
            }
        }.show()
    }
    act("🗑") { store.remove(c); render() }
    addView(meta)
    setOnClickListener {
        getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(android.content.ClipData.newPlainText("clip", c.text))
        Toast.makeText(a, a.getString(R.string.copied), Toast.LENGTH_SHORT).show()
    }
}
