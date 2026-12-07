package com.glass.keyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/* Four settings pages: per-app modes, typing statistics, the words the keyboard learned, and its network activity. */

private fun fmt(n: Long) = String.format(Locale.US, "%,d", n)

// ------------------------------------------------------------------ per-app modes

internal fun SettingsActivity.appModesPage() = section(SettingsPage.APP_MODES) {
    switchRow(getString(R.string.remember_language_per_app), getString(R.string.remember_language_per_app_sub), AppModes.REMEMBER, false)
    header(getString(R.string.your_apps))
    val configured = AppModes.configured(prefs).keys
    val mine = (configured.toList() + AppModes.recent(prefs)).distinct()
    // the apps you typed in, without the phone's own parts (its system screens) unless you gave one a mode: read in the background
    val mineBox = LinearLayout(this@appModesPage).apply { orientation = LinearLayout.VERTICAL }
    add(mineBox, divider = false)
    scope.launch {
        val rows = withContext(Dispatchers.IO) { mine.filter { it in configured || InstalledApps.userApp(this@appModesPage, it) }.map { it to InstalledApps.name(this@appModesPage, prefs, it) } }
        val sec = Section(mineBox)
        if (rows.isEmpty()) sec.note(getString(R.string.app_modes_empty))
        rows.forEach { (pkg, name) ->
            appRow(sec, pkg, name) { InstalledApps.icon(this@appModesPage, pkg) ?: AppModes.icon(this@appModesPage, pkg)?.let { b -> android.graphics.drawable.BitmapDrawable(resources, b) } }
        }
    }
    // every app on the phone: only once you allow it (the phone's own permission where it has one)
    header(getString(R.string.all_apps))
    if (!InstalledApps.allowed(this@appModesPage, prefs)) {
        actionRow(getString(R.string.all_apps_show), getString(R.string.all_apps_show_sub), "›") { askForApps() }
        note(getString(R.string.app_modes_note))
        return@section
    }
    val search = android.widget.EditText(this@appModesPage).apply {
        hint = getString(R.string.all_apps_search); setSingleLine(); textSize = 15f; textDirection = View.TEXT_DIRECTION_LOCALE
        setTextColor(fg); setHintTextColor(muted); background = null; setPadding(dp(16), dp(12), dp(16), dp(12))
    }
    add(search)
    val listBox = LinearLayout(this@appModesPage).apply { orientation = LinearLayout.VERTICAL }
    add(listBox)
    val loading = TextView(this@appModesPage).apply { text = getString(R.string.all_apps_loading); textSize = 13f; setTextColor(muted); setPadding(dp(16), dp(12), dp(16), dp(12)) }
    listBox.addView(loading)
    actionRow(getString(R.string.all_apps_hide), null, null) { InstalledApps.setAllowed(prefs, false); build() }
    scope.launch {
        // the apps you installed (not the phone's own), minus those already listed above
        val apps = withContext(Dispatchers.IO) { InstalledApps.list(this@appModesPage).filter { it.first !in mine } }
        fun render(q: String) {
            listBox.removeAllViews()
            val sec = Section(listBox)
            val shown = apps.filter { q.isBlank() || it.second.contains(q, ignoreCase = true) }
            if (shown.isEmpty()) sec.note(getString(R.string.no_results))
            shown.forEach { (pkg, name) -> appRow(sec, pkg, name) { InstalledApps.icon(this@appModesPage, pkg) } }
        }
        render("")
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(e: android.text.Editable?) { render(e?.toString() ?: "") }
        })
    }
    note(getString(R.string.all_apps_note))
}

/** One app: its icon (read in the background, so the page opens at once), name and mode; tap to set its mode. */
private fun SettingsActivity.appRow(sec: SettingsActivity.Section, pkg: String, name: String, icon: () -> android.graphics.drawable.Drawable?) {
    val iv = ImageView(this)
    val row = sec.actionRow(name, modeSummary(AppModes.get(prefs, pkg)), "›") { editAppMode(pkg, name, iv.drawable) }
    row.addView(iv, 0, LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginEnd = dp(14) })
    scope.launch { withContext(Dispatchers.IO) { icon() }?.let { iv.setImageDrawable(it) } }
}

/** Asks for the installed apps: the phone's own permission where it has one, else the keyboard asks you first. */
private fun SettingsActivity.askForApps() {
    if (InstalledApps.romAsks(this)) { InstalledApps.setAllowed(prefs, true); requestPermissions(arrayOf(InstalledApps.ROM_PERMISSION), 8); return }
    android.app.AlertDialog.Builder(this, dialogTheme).setTitle(R.string.all_apps_show).setMessage(R.string.all_apps_ask)
        .setPositiveButton(R.string.all_apps_allow) { _, _ -> InstalledApps.setAllowed(prefs, true); build() }
        .setNegativeButton(android.R.string.cancel, null).show()
}

/** "العربية · Incognito · No auto-correct", or "As usual". */
private fun SettingsActivity.modeSummary(m: AppModes.Mode): String {
    val parts = ArrayList<String>()
    if (m.lang.isNotEmpty()) parts += Prefs.LANG_NAMES[m.lang] ?: m.lang
    if (m.incognito) parts += getString(R.string.incognito_2)
    if (m.noCorrect) parts += getString(R.string.app_mode_no_correct)
    return if (parts.isEmpty()) getString(R.string.app_mode_default) else parts.joinToString(" · ")
}

/**
 * One app's mode, in a sheet drawn like the rest of the settings (the phone's own dialog looked out of place): the
 * language as choices, incognito and auto-correct as switches, and Reset / Cancel / Save.
 */
private fun SettingsActivity.editAppMode(pkg: String, name: String = AppModes.label(prefs, pkg), icon: android.graphics.drawable.Drawable? = null) {
    val m = AppModes.get(prefs, pkg)
    val d = android.app.Dialog(this)
    d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
    val box = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; layoutDirection = L.dir(this@editAppMode)
        background = cardBg(dp(26).toFloat()); setPadding(dp(20), dp(20), dp(20), dp(14))
    }
    // the app: its icon and name
    val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    if (icon != null) head.addView(ImageView(this).apply { setImageDrawable(icon) }, LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(12) })
    head.addView(TextView(this).apply { text = name; textSize = 19f; setTextColor(fg); typeface = bold; maxLines = 2 })
    box.addView(head)
    fun label(t: String) = box.addView(TextView(this).apply { text = t; textSize = 13f; setTextColor(muted); typeface = semi; setPadding(dp(2), dp(18), dp(2), dp(8)) })
    // the language: one choice per line, the chosen one filled with the accent
    label(getString(R.string.app_mode_language))
    val opts = listOf("" to getString(R.string.app_mode_keyboard_language)) + Prefs.enabledLangs(prefs).map { it to (Prefs.LANG_NAMES[it] ?: it) }
    var lang = m.lang.takeIf { l -> opts.any { it.first == l } } ?: ""
    val choices = ArrayList<TextView>()
    fun paint() = choices.forEachIndexed { i, v ->
        val on = opts[i].first == lang
        v.background = android.graphics.drawable.GradientDrawable().apply { setColor(if (on) acc else chip); cornerRadius = dp(14).toFloat() }
        v.setTextColor(if (on) onAcc else fg)
    }
    opts.forEach { (id, t) ->
        val v = TextView(this).apply {
            text = t; textSize = 15f; typeface = semi; gravity = Gravity.CENTER_VERTICAL or Gravity.START
            textDirection = View.TEXT_DIRECTION_LOCALE; textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            setPadding(dp(16), dp(12), dp(16), dp(12)); setOnClickListener { lang = id; paint() }
        }
        choices += v
        box.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) })
    }
    paint()
    // incognito and auto-correct: switches, like every other on / off in the settings
    label(getString(R.string.app_mode_more))
    fun toggle(t: String, on: Boolean): android.widget.Switch {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(6), 0, dp(6)) }
        row.addView(TextView(this).apply { text = t; textSize = 15f; setTextColor(fg) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val sw = themedSwitch(on)
        row.addView(sw); row.setOnClickListener { sw.toggle() }
        box.addView(row)
        return sw
    }
    val inc = toggle(getString(R.string.app_mode_incognito), m.incognito)
    val noc = toggle(getString(R.string.app_mode_no_correct_long), m.noCorrect)
    // Reset on the start side, Cancel and Save on the end side
    val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(18), 0, 0) }
    fun button(t: String, fill: Int?, color: Int, click: () -> Unit) = TextView(this).apply {
        text = t; textSize = 15f; typeface = bold; setTextColor(color); gravity = Gravity.CENTER
        setPadding(dp(18), dp(11), dp(18), dp(11))
        if (fill != null) background = android.graphics.drawable.GradientDrawable().apply { setColor(fill); cornerRadius = dp(22).toFloat() }
        setOnClickListener { click() }
    }
    buttons.addView(button(getString(R.string.app_mode_reset), null, link) { AppModes.set(prefs, pkg, AppModes.Mode()); d.dismiss(); build() })
    buttons.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
    buttons.addView(button(getString(R.string.cancel), chip, fg) { d.dismiss() })
    buttons.addView(button(getString(R.string.save), acc, onAcc) { AppModes.set(prefs, pkg, AppModes.Mode(lang, inc.isChecked, noc.isChecked)); d.dismiss(); build() },
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
    box.addView(buttons)
    d.setContentView(android.widget.ScrollView(this).apply { addView(box) })
    d.window?.apply {
        setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        val w = minOf(resources.displayMetrics.widthPixels - dp(32), dp(440))
        setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT)
    }
    d.show()
}

// ------------------------------------------------------------------ typing statistics

internal fun SettingsActivity.statsPage() {
    if (page != SettingsPage.STATS) return
    val s = Stats.snapshot()
    // the numbers as tiles, two per row
    val tiles = listOf(
        fmt(s.today.toLong()) to getString(R.string.stats_words_today),
        fmt(s.words) to getString(R.string.stats_words_total),
        (s.wpm?.toString() ?: "–") to getString(R.string.stats_wpm),
        fmt(s.saved) to getString(R.string.stats_letters_saved),
        (s.keptPercent?.let { "$it%" } ?: "–") to getString(R.string.stats_corrections_kept),
        fmt(s.picked) to getString(R.string.stats_suggestions_picked),
        fmt(s.emoji) to getString(R.string.stats_emoji),
        fmt(s.translations) to getString(R.string.stats_translations),
    )
    for (i in tiles.indices step 2) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (k in 0..1) {
            val (n, label) = tiles.getOrNull(i + k) ?: continue
            row.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; background = cardBg(dp(18).toFloat()); setPadding(dp(16), dp(14), dp(16), dp(14))
                addView(TextView(this@statsPage).apply { text = n; textSize = 24f; setTextColor(fg); typeface = bold; textDirection = View.TEXT_DIRECTION_LTR; textAlignment = View.TEXT_ALIGNMENT_VIEW_START })
                addView(TextView(this@statsPage).apply { text = label; textSize = 12f; setTextColor(muted) })
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(5), dp(5), dp(5), dp(5)) })
        }
        col.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(-dp(5), if (i == 0) dp(10) else 0, -dp(5), 0) })
    }
    // words per day, the last two weeks
    col.addView(LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; background = cardBg(dp(20).toFloat()); setPadding(dp(16), dp(14), dp(16), dp(12))
        addView(TextView(this@statsPage).apply { text = getString(R.string.stats_last_two_weeks); textSize = 14f; setTextColor(fg); typeface = semi })
        addView(DayBars(this@statsPage, s.perDay, acc, divider, muted), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(120)).apply { topMargin = dp(10) })
    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
    section(SettingsPage.STATS) {
        switchRowRaw(getString(R.string.stats_count), getString(R.string.stats_count_sub), prefs.getBoolean(Prefs.STATS, true)) {
            prefs.edit().putBoolean(Prefs.STATS, it).apply(); Stats.enabled = it
        }
        var armed = false
        val reset = actionRow(getString(R.string.stats_reset), null, null) {}
        reset.setOnClickListener {
            if (!armed) { armed = true; (reset.findViewWithTag<TextView>("sub")).apply { visibility = View.VISIBLE; text = getString(R.string.tap_again_to_confirm) }; return@setOnClickListener }
            Stats.clear(); Toast.makeText(this@statsPage, getString(R.string.cleared), Toast.LENGTH_SHORT).show(); build()
        }
        note(getString(R.string.stats_note))
    }
}

/** Words per day as bars, oldest on the left, today on the right (and marked). */
private class DayBars(ctx: Context, private val values: List<Int>, private val bar: Int, private val track: Int, private val label: Int) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 11f * ctx.resources.displayMetrics.density; color = label }
    private val r = RectF()

    init { layoutDirection = LAYOUT_DIRECTION_LTR }

    override fun onDraw(c: Canvas) {
        if (values.isEmpty()) return
        val max = (values.maxOrNull() ?: 0).coerceAtLeast(1)
        val n = values.size
        val gap = width * 0.02f
        val bw = (width - gap * (n - 1)) / n
        val textH = tp.textSize * 1.6f
        val top = textH; val bottom = height - textH
        for (i in 0 until n) {
            val x = i * (bw + gap)
            // the track, then the bar for the day
            p.color = track; r.set(x, top, x + bw, bottom); c.drawRoundRect(r, bw / 3, bw / 3, p)
            val h = (bottom - top) * values[i] / max
            if (values[i] > 0) { p.color = bar; p.alpha = if (i == n - 1) 255 else 170; r.set(x, bottom - h.coerceAtLeast(bw / 2), x + bw, bottom); c.drawRoundRect(r, bw / 3, bw / 3, p); p.alpha = 255 }
        }
        // today's number over its bar, and the highest day's number over its bar
        val today = values.last(); val best = values.indices.maxByOrNull { values[it] } ?: n - 1
        if (today > 0) c.drawText(today.toString(), (n - 1) * (bw + gap) + bw / 2, top - tp.textSize * 0.4f, tp)
        if (best != n - 1 && values[best] > 0) c.drawText(values[best].toString(), best * (bw + gap) + bw / 2, top - tp.textSize * 0.4f, tp)
        c.drawText("−${n - 1}", bw / 2, height - tp.textSize * 0.2f, tp)
        c.drawText("●", (n - 1) * (bw + gap) + bw / 2, height - tp.textSize * 0.2f, tp)
    }
}

// ------------------------------------------------------------------ learned words

private object LearnedState { var lang: String? = null; var query = "" }

internal fun SettingsActivity.learnedPage() = section(SettingsPage.LEARNED) {
    val langs = Prefs.enabledLangs(prefs).let { l -> if (Prefs.second(prefs).isNotEmpty()) l + Prefs.second(prefs) else l }
    val lang = LearnedState.lang?.takeIf { it in langs } ?: langs.first()
    LearnedState.lang = lang
    segmentRow(getString(R.string.languages), langs.map { it to (Prefs.LANG_NAMES[it] ?: it) }, lang) { LearnedState.lang = it; LearnedState.query = ""; build() }
    note(getString(R.string.learned_words_note))
    val list = LinearLayout(this@learnedPage).apply { orientation = LinearLayout.VERTICAL }
    val count = TextView(this@learnedPage).apply { textSize = 13f; setTextColor(muted); setPadding(dp(16), dp(4), dp(16), dp(4)); text = getString(R.string.loading) }
    val search = EditText(this@learnedPage).apply {
        hint = getString(R.string.learned_words_search); setText(LearnedState.query); setTextColor(fg); setHintTextColor(muted); textSize = 15f
        // what is typed here is a search, nothing to learn from
        inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        background = round(chip, dp(10).toFloat()); setPadding(dp(14), dp(12), dp(14), dp(12))
    }
    add(search, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(14), dp(4), dp(14), dp(6)) }, divider = false)
    add(count, divider = false)
    add(list, divider = false)
    // words removed from the suggestions with a long press, each with ↺ to let it be suggested again
    val hiddenBox = LinearLayout(this@learnedPage).apply { orientation = LinearLayout.VERTICAL }
    add(hiddenBox, divider = false)

    val d = Lexicon.get(this@learnedPage, lang)
    fun renderHidden(hw: List<String>) {
        hiddenBox.removeAllViews()
        hiddenBox.addView(TextView(this@learnedPage).apply {
            text = getString(R.string.hidden_suggestions); textSize = 14f; typeface = semi; setTextColor(fg); setPadding(dp(16), dp(16), dp(16), dp(2))
        })
        hiddenBox.addView(TextView(this@learnedPage).apply {
            text = getString(if (hw.isEmpty()) R.string.hidden_suggestions_none else R.string.hidden_suggestions_note); textSize = 13f; setTextColor(muted)
            setPadding(dp(16), dp(2), dp(16), dp(6))
        })
        hw.forEach { w ->
            hiddenBox.addView(LinearLayout(this@learnedPage).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(6), dp(8), dp(6))
                addView(TextView(this@learnedPage).apply { text = w; textSize = 16f; setTextColor(muted) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(TextView(this@learnedPage).apply {
                    text = "↺"; textSize = 18f; setTextColor(link); setPadding(dp(12), dp(6), dp(12), dp(6))
                    contentDescription = getString(R.string.hidden_suggestions_restore, w)
                    setOnClickListener { d.unhide(w); renderHidden(d.hiddenWords()) }
                })
            })
        }
    }
    var words: MutableList<Pair<String, Int>> = ArrayList()
    fun render() {
        list.removeAllViews()
        val q = LearnedState.query.trim().lowercase()
        val shown = words.filter { q.isEmpty() || it.first.lowercase().contains(q) }
        count.text = if (q.isEmpty()) getString(R.string.learned_words_count, words.size) else getString(R.string.learned_words_found, shown.size)
        if (words.isEmpty()) { count.text = getString(R.string.learned_words_none); return }
        shown.take(300).forEach { (w, n) ->
            list.addView(LinearLayout(this@learnedPage).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(6), dp(8), dp(6))
                addView(TextView(this@learnedPage).apply { text = w; textSize = 16f; setTextColor(fg) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(TextView(this@learnedPage).apply { text = "×$n"; textSize = 13f; setTextColor(muted); textDirection = View.TEXT_DIRECTION_LTR; setPadding(dp(8), 0, dp(8), 0) })
                addView(TextView(this@learnedPage).apply {
                    text = "✕"; textSize = 16f; setTextColor(muted); setPadding(dp(12), dp(8), dp(12), dp(8))
                    contentDescription = getString(R.string.learned_words_forget, w)
                    setOnClickListener { d.forget(w); words.removeAll { it.first == w }; render() }
                })
            })
        }
        if (shown.size > 300) list.addView(TextView(this@learnedPage).apply { text = getString(R.string.learned_words_more); textSize = 13f; setTextColor(muted); setPadding(dp(16), dp(8), dp(16), dp(12)) })
    }
    search.addTextChangedListener(object : android.text.TextWatcher {
        override fun afterTextChanged(e: android.text.Editable?) { LearnedState.query = e?.toString() ?: ""; render() }
        override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {}
        override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
    })
    // the dictionary loads in the background the first time; its learned words come first, within a moment
    scope.launch(Dispatchers.IO) {
        var waited = 0
        while (!d.learnedReady && waited < 8000) { delay(100); waited += 100 }
        val l = d.learnedWords().toMutableList()
        val hw = d.hiddenWords()
        withContext(Dispatchers.Main) { if (!isDestroyed && page == SettingsPage.LEARNED && LearnedState.lang == lang) { words = l; render(); renderHidden(hw) } }
    }
}

// ------------------------------------------------------------------ network activity

internal fun SettingsActivity.netLogPage() = section(SettingsPage.NETLOG) {
    note(getString(R.string.network_activity_note))
    val all = NetLog.all()
    if (all.isEmpty()) { infoRowRaw(getString(R.string.network_activity_none), null); return@section }
    actionRow(getString(R.string.network_activity_clear), null, null) { NetLog.clear(); build() }
    val flags = DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH
    all.forEach { e ->
        val parts = arrayListOf(e.host, DateUtils.formatDateTime(this@netLogPage, e.time, flags))
        if (e.count > 1) parts += "×${e.count}"
        if (e.sentChars > 0) parts += getString(R.string.network_activity_sent, e.sentChars)
        val (r, _) = rowBase(getString(NetLog.label(e.kind)), parts.joinToString(" · "))
        r.addView(TextView(this@netLogPage).apply {
            text = if (e.ok) "✓" else "✕"; textSize = 16f; typeface = semi; setTextColor(if (e.ok) good else muted); setPadding(dp(12), 0, 0, 0)
            contentDescription = getString(if (e.ok) R.string.network_activity_ok else R.string.network_activity_failed)
        })
        add(r)
    }
}
