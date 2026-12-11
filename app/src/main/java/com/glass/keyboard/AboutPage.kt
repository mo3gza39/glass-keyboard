package com.glass.keyboard

import android.Manifest
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The About page: the app on a card of its own (name, edition, what it is, What's new and Check for updates), then the
 * GitHub and Privacy cards with their shortcuts, the update switches (Build edition only) and the credits.
 */
internal fun SettingsActivity.aboutPage() {
    if (page != SettingsPage.ABOUT) return
    val ver = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "1.0"
    col.addView(View(this), LinearLayout.LayoutParams(1, dp(14)))
    col.addView(heroCard(ver))
    col.addView(linkCard(R.drawable.ic_github, true, getString(R.string.github_repo), "github.com/${Updates.REPO}", { open(Updates.PAGE) },
        listOf(Triple(R.drawable.ic_issue, getString(R.string.issues)) { open(Updates.PAGE + "/issues") },
            Triple(R.drawable.ic_tag, getString(R.string.releases)) { open(Updates.PAGE + "/releases") },
            Triple(R.drawable.ic_code, getString(R.string.source_code)) { open(Updates.PAGE) })), cardLp())
    col.addView(linkCard(R.drawable.ic_shield, false, getString(R.string.privacy), getString(R.string.privacy_card_sub), { page = SettingsPage.PRIVACY; build() },
        listOf(Triple(R.drawable.ic_globe, getString(R.string.network_short)) { page = SettingsPage.NETLOG; build() },
            Triple(R.drawable.ic_doc, getString(R.string.privacy_policy)) { open(Updates.PAGE + "#readme") },
            Triple(R.drawable.ic_settings, getString(R.string.your_data)) { page = SettingsPage.PRIVACY; build() })), cardLp())
    if (Updates.supported) card {
        header(getString(R.string.updates_header))
        switchRowRaw(getString(R.string.auto_update), getString(R.string.auto_update_sub), Updates.auto(this@aboutPage)) {
            prefs.edit().putBoolean(Updates.AUTO, it).commit(); Updates.schedule(this@aboutPage)
        }
        switchRowRaw(getString(R.string.notify_update), getString(R.string.notify_update_sub), Updates.notifyOn(this@aboutPage)) {
            prefs.edit().putBoolean(Updates.NOTIFY, it).apply()
            if (it) askNotifications(force = true)
        }
        val last = prefs.getLong(Updates.LAST, 0)
        lateinit var checkRow: LinearLayout
        checkRow = actionRow(getString(R.string.check_now),
            if (last > 0) getString(R.string.update_last_check, DateUtils.getRelativeTimeSpanString(last, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)) else getString(R.string.update_never_checked), null) {
            checkNow(checkRow.findViewWithTag<TextView>("sub"))
        }
        val skipped = Updates.skipped(this@aboutPage)
        if (skipped > Updates.current()) actionRow(getString(R.string.update_skipped, skipped.toString()), null, getString(R.string.undo)) { Updates.unskip(this@aboutPage); build() }
    }
    card {
        header(getString(R.string.credits))
        infoRow(getString(R.string.translation), getString(R.string.google_ml_kit_on_the_device))
        infoRow(getString(R.string.emoji_data), "Unicode · unicode-emoji-json (MIT)")
    }
}

private fun SettingsActivity.cardLp() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) }

private fun SettingsActivity.open(url: String) { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } }

/** The app's icon: its gradient with the keyboard drawing, rounded like the launcher's. */
private fun SettingsActivity.appIcon(size: Int) = FrameLayout(this).apply {
    background = getDrawable(R.drawable.ic_launcher_bg)
    outlineProvider = object : android.view.ViewOutlineProvider() {
        override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, size * 0.29f) }
    }
    clipToOutline = true
    addView(ImageView(this@appIcon).apply { setImageResource(R.drawable.ic_launcher_fg); scaleType = ImageView.ScaleType.FIT_XY },
        FrameLayout.LayoutParams((size * 1.5f).toInt(), (size * 1.5f).toInt(), Gravity.CENTER))
}

/** A slim button: a drawn icon and a label; [accent] fills it. */
internal fun SettingsActivity.chipButton(icon: Int, label: String, accent: Boolean = false, click: () -> Unit) = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
    val c = if (accent) onAcc else fg
    background = GradientDrawable().apply { setColor(if (accent) glassAcc else chip); cornerRadius = dp(10).toFloat(); if (!accent) setStroke(1, divider) }
    setPadding(dp(12), dp(8), dp(14), dp(8))
    if (icon != 0) addView(ImageView(this@chipButton).apply { setImageDrawable(getDrawable(icon)!!.mutate().apply { setTint(c) }) },
        LinearLayout.LayoutParams(dp(17), dp(17)).apply { marginEnd = dp(7) })
    addView(TextView(this@chipButton).apply { text = label; textSize = 13.5f; typeface = semi; setTextColor(c); maxLines = 1 })
    isClickable = true; setOnClickListener { click() }
    foreground = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(ripple), null, GradientDrawable().apply { setColor(-1); cornerRadius = dp(10).toFloat() })
}

/** The short accent line along the top of a card, as on the reference design. */
private fun SettingsActivity.accentTick() = View(this).apply { background = GradientDrawable().apply { setColor(glassAcc); cornerRadius = dp(2).toFloat() } }

private fun SettingsActivity.heroCard(ver: String): View {
    val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = cardBg(dp(20).toFloat()); setPadding(dp(18), dp(18), dp(18), dp(16)) }
    val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP }
    top.addView(appIcon(dp(58)), LinearLayout.LayoutParams(dp(58), dp(58)).apply { marginEnd = dp(14) })
    val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val edition = if (Updates.supported) getString(R.string.about_stable) else getString(R.string.about_personal)
    // the name, then the edition on its own line ("Build 8 · Stable", "V 2.61 · Personal")
    texts.addView(TextView(this).apply {
        text = getString(R.string.app_name).removeSuffix(" Build").removeSuffix(" V"); textSize = 22f; typeface = Fonts.w(800); setTextColor(fg)
        textDirection = View.TEXT_DIRECTION_LTR; textAlignment = View.TEXT_ALIGNMENT_VIEW_START
    })
    texts.addView(TextView(this).apply {
        text = "${if (Updates.supported) ver else "V $ver"}  ·  $edition"; textSize = 13.5f; typeface = semi; setTextColor(muted)
        textDirection = View.TEXT_DIRECTION_LTR; textAlignment = View.TEXT_ALIGNMENT_VIEW_START
    })
    texts.addView(TextView(this).apply { text = getString(R.string.about_desc); textSize = 15f; setTextColor(fg); setPadding(0, dp(6), 0, 0) })
    texts.addView(TextView(this).apply { text = getString(R.string.about_sub); textSize = 13.5f; setTextColor(muted); setPadding(0, dp(3), 0, 0) })
    texts.addView(TextView(this).apply { text = getString(R.string.about_copy); textSize = 12.5f; setTextColor(faint); setPadding(0, dp(6), 0, 0); textDirection = View.TEXT_DIRECTION_LTR; textAlignment = View.TEXT_ALIGNMENT_VIEW_START })
    top.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    card.addView(top)

    // the update line: a newer Build to fetch, or when it last looked
    val status = TextView(this).apply { textSize = 13f; setTextColor(muted); setPadding(0, dp(12), 0, 0) }
    val newer = if (Updates.supported) Updates.found(this)?.takeIf { it.build > Updates.skipped(this) } else null
    if (newer != null) card.addView(LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        background = GradientDrawable().apply { setColor((glassAcc and 0xFFFFFF) or 0x1F000000); cornerRadius = dp(12).toFloat() }
        setPadding(dp(14), dp(10), dp(10), dp(10))
        addView(TextView(this@heroCard).apply { text = getString(R.string.update_available, newer.build.toString(), Updates.size(this@heroCard, newer.size)); textSize = 14f; typeface = semi; setTextColor(fg); textDirection = View.TEXT_DIRECTION_LOCALE },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(chipButton(R.drawable.ic_download, getString(R.string.update_now), accent = true) { showUpdateSheet(newer) })
    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) })
    else if (Updates.supported) {
        val last = prefs.getLong(Updates.LAST, 0)
        if (last > 0) { status.text = getString(R.string.up_to_date_checked, DateUtils.getRelativeTimeSpanString(last, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)); card.addView(status) }
    }

    val buttons = SegmentFlow(this, dp(8))
    buttons.addView(chipButton(R.drawable.ic_sparkle, getString(R.string.whats_new)) { showWhatsNew() })
    card.addView(buttons, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) })
    return card
}

/** "Check now": looks for a newer Build, showing the answer under the row's title. */
private fun SettingsActivity.checkNow(sub: TextView) {
    if (sub.text == getString(R.string.checking)) return
    sub.text = getString(R.string.checking)
    scope.launch {
        val before = prefs.getLong(Updates.LAST, 0)
        val r = withContext(Dispatchers.IO) { Updates.check(this@checkNow, announce = false) }
        when {
            r != null -> { build(); showUpdateSheet(r) }
            prefs.getLong(Updates.LAST, 0) != before -> { Toast.makeText(this@checkNow, getString(R.string.up_to_date), Toast.LENGTH_SHORT).show(); build() }
            else -> { sub.text = getString(R.string.update_unreachable) }
        }
    }
}

/** A card with an icon, a title and a line (tapping it runs [main]), and a row of shortcuts under a divider. */
private fun SettingsActivity.linkCard(icon: Int, mono: Boolean, title: String, sub: String, main: () -> Unit, actions: List<Triple<Int, String, () -> Unit>>): View {
    val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = cardBg(dp(20).toFloat()); clipToOutline = true }
    card.addView(accentTick(), LinearLayout.LayoutParams(dp(34), dp(3)).apply { marginStart = dp(22) })
    val head = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(13), dp(16), dp(14))
        isClickable = true; setOnClickListener { main() }
        background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(ripple), null, android.graphics.drawable.ColorDrawable(-1))
    }
    // GitHub's mark on a plain tile (white on dark, ink on light); the others in the accent's soft tint
    val tileBg = if (mono) (if (dark) 0xFFF1F5F9.toInt() else 0xFF111827.toInt()) else (glassAcc and 0xFFFFFF) or 0x24000000
    val tileFg = if (mono) (if (dark) 0xFF111827.toInt() else 0xFFFFFFFF.toInt()) else glassAcc
    head.addView(FrameLayout(this).apply {
        background = GradientDrawable().apply { setColor(tileBg); cornerRadius = dp(11).toFloat() }
        addView(ImageView(this@linkCard).apply { setImageDrawable(getDrawable(icon)!!.mutate().apply { setTint(tileFg) }) }, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
    }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(14) })
    val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    texts.addView(TextView(this).apply { text = title; textSize = 16.5f; typeface = semi; setTextColor(fg) })
    texts.addView(TextView(this).apply { text = sub; textSize = 13f; setTextColor(if (mono) link else muted); maxLines = 2 })
    head.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    head.addView(ImageView(this).apply { setImageDrawable(getDrawable(if (mono) R.drawable.ic_external else R.drawable.ic_chevron)!!.mutate().apply { setTint(muted) }); if (!mono) rotation = if (L.dir(this@linkCard) == View.LAYOUT_DIRECTION_RTL) 90f else -90f },
        LinearLayout.LayoutParams(dp(18), dp(18)))
    card.addView(head)
    card.addView(View(this).apply { setBackgroundColor(divider) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))
    val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(6), dp(4), dp(6), dp(4)) }
    actions.forEach { (ic, label, go) ->
        row.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(dp(6), dp(10), dp(6), dp(10))
            isClickable = true; setOnClickListener { go() }
            background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(ripple), null, GradientDrawable().apply { setColor(-1); cornerRadius = dp(10).toFloat() })
            addView(ImageView(this@linkCard).apply { setImageDrawable(getDrawable(ic)!!.mutate().apply { setTint(fg) }) }, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(7) })
            addView(TextView(this@linkCard).apply { text = label; textSize = 14f; setTextColor(fg); maxLines = 1 })
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }
    card.addView(row)
    return card
}

/** The notes of this build (copied in when it was built), drawn as headings and points. */
internal fun SettingsActivity.notesView(md: String): View {
    // the notes' own direction: Arabic notes read right to left whatever the screen's language
    val rtl = md.any { it in '\u0600'..'\u06FF' }
    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutDirection = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR }
    md.lineSequence().map { it.trimEnd() }.forEach { l ->
        when {
            l.isBlank() || l.startsWith("## ") || l == "---" -> {}
            l.startsWith("### ") -> box.addView(TextView(this).apply { text = l.removePrefix("### "); textSize = 14f; typeface = semi; setTextColor(link); setPadding(0, dp(14), 0, dp(4)) })
            l.startsWith("- ") -> box.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(3), 0, dp(3))
                addView(View(this@notesView).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(glassAcc) } },
                    LinearLayout.LayoutParams(dp(5), dp(5)).apply { topMargin = dp(8); marginEnd = dp(10) })
                addView(TextView(this@notesView).apply { text = l.removePrefix("- ").replace("**", "").replace("`", ""); textSize = 14f; setTextColor(fg); setLineSpacing(0f, 1.1f) },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            })
            else -> box.addView(TextView(this).apply { text = l.replace("**", "").replace("`", ""); textSize = 13.5f; setTextColor(muted); setPadding(0, dp(4), 0, dp(2)) })
        }
    }
    return box
}

/** A sheet in the settings' own style: a title, a line, scrolling content and buttons at the bottom. */
private fun SettingsActivity.sheet(title: String, sub: String?, content: View, buttons: LinearLayout): AlertDialog {
    val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutDirection = L.dir(this@sheet); setPadding(dp(22), dp(20), dp(22), dp(16)); background = GradientDrawable().apply { setColor(card); cornerRadius = dp(24).toFloat() } }
    root.addView(TextView(this).apply { text = title; textSize = 20f; typeface = Fonts.w(800); setTextColor(fg) })
    if (sub != null) root.addView(TextView(this).apply { text = sub; textSize = 13.5f; setTextColor(muted); setPadding(0, dp(4), 0, 0) })
    root.addView(ScrollView(this).apply { addView(content); isVerticalScrollBarEnabled = false },
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(8) })
    root.addView(buttons, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) })
    val d = AlertDialog.Builder(this, dialogTheme).setView(root).create()
    d.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0))
    d.show()
    // tall enough for the notes, never taller than most of the screen
    d.window?.setLayout((resources.displayMetrics.widthPixels * 0.92f).toInt(), minOf((resources.displayMetrics.heightPixels * 0.78f).toInt(), dp(620)))
    return d
}

private fun SettingsActivity.sheetButtons() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL or Gravity.END }

/** What's new in the installed build. */
internal fun SettingsActivity.showWhatsNew() {
    val md = Notes.forLang(runCatching { assets.open("whats_new.md").bufferedReader().use { it.readText() } }.getOrDefault(""), L.lang(this))
    val title = md.lineSequence().firstOrNull { it.startsWith("## ") }?.removePrefix("## ")?.removePrefix(getString(R.string.app_name))?.trim()
    lateinit var d: AlertDialog
    val btns = sheetButtons().apply { addView(chipButton(0, getString(R.string.close), accent = true) { d.dismiss() }) }
    d = sheet(getString(R.string.whats_new), title, notesView(md), btns)
}

/** A newer Build: its size and notes, then Download → a progress bar → the Downloads folder opens on the file. */
internal fun SettingsActivity.showUpdateSheet(r: Updates.Release) {
    val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val bar = GlassProgress(this, glassAcc, dark).apply { visibility = View.GONE }
    val line = TextView(this).apply { textSize = 13f; setTextColor(muted); visibility = View.GONE; textDirection = View.TEXT_DIRECTION_LOCALE; setPadding(0, dp(8), 0, 0) }
    content.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
    content.addView(line)
    content.addView(notesView(Notes.forLang(r.notes, L.lang(this))))
    lateinit var d: AlertDialog
    val btns = sheetButtons()
    fun idle() {
        btns.removeAllViews()
        btns.addView(chipButton(0, getString(R.string.update_later)) { d.dismiss() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) })
        btns.addView(chipButton(0, getString(R.string.update_skip_short)) { Updates.skip(this, r.build); d.dismiss(); build() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) })
        lateinit var go: LinearLayout
        go = chipButton(R.drawable.ic_download, getString(R.string.update_download, Updates.size(this, r.size)), accent = true) {
            go.isEnabled = false; go.alpha = 0.5f
            val id = runCatching { Updates.download(this, r) }.getOrNull()
            if (id == null) { Toast.makeText(this, getString(R.string.update_failed), Toast.LENGTH_LONG).show(); go.isEnabled = true; go.alpha = 1f; return@chipButton }
            bar.visibility = View.VISIBLE; line.visibility = View.VISIBLE
            scope.launch {
                while (true) {
                    val p = withContext(Dispatchers.IO) { Updates.progress(this@showUpdateSheet, id) }
                    val total = p?.second?.takeIf { it > 0 } ?: r.size
                    if (p != null) { bar.progress = p.first / total.toFloat(); line.text = getString(R.string.update_downloading, Updates.size(this@showUpdateSheet, p.first), Updates.size(this@showUpdateSheet, total)) }
                    when (p?.third) {
                        DownloadManager.STATUS_SUCCESSFUL -> {
                            bar.progress = 1f; line.text = getString(R.string.update_verifying)
                            when (withContext(Dispatchers.IO) { Updates.verify(this@showUpdateSheet, id, r) }) {
                                Updates.Verdict.BAD -> { Updates.discard(this@showUpdateSheet, id); bar.progress = 0f; line.text = getString(R.string.update_bad); go.isEnabled = true; go.alpha = 1f }
                                else -> ready(id, r, line, btns) { d.dismiss() }
                            }
                            break
                        }
                        DownloadManager.STATUS_FAILED, null -> { line.text = getString(R.string.update_failed); go.isEnabled = true; go.alpha = 1f; break }
                    }
                    if (!d.isShowing) break   // closed: the download goes on, and its notification leads to the installer
                    delay(300)
                }
            }
        }
        btns.addView(go)
    }
    idle()
    SettingsActivity.showingUpdate = true
    d = sheet(getString(R.string.update_sheet_title, r.build.toString()), getString(R.string.update_sheet_sub), content, btns)
    d.setOnDismissListener { SettingsActivity.showingUpdate = false }
}

/** The file is here and its SHA-256 matches the release: Install now opens the phone's installer (it asks to confirm), Later keeps the notification. */
private fun SettingsActivity.ready(id: Long, r: Updates.Release, line: TextView, btns: LinearLayout, close: () -> Unit) {
    line.text = getString(if (r.sha.isEmpty()) R.string.update_ready_unchecked else R.string.update_verified)
    line.setTextColor(good)
    btns.removeAllViews()
    btns.addView(chipButton(0, getString(R.string.update_later)) { Updates.notifyDone(this, r.build, id, r.sha.isNotEmpty()); close() },
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) })
    btns.addView(chipButton(R.drawable.ic_download, getString(R.string.update_install), accent = true) {
        close()
        runCatching { startActivity(Updates.installIntent(this, id) ?: Updates.downloadsIntent()) }.onFailure { runCatching { startActivity(Updates.downloadsIntent()) } }
    })
}

/** Asks for notifications (Android 13+) once, or again when the switch is turned on. */
internal fun SettingsActivity.askNotifications(force: Boolean = false) {
    if (!Updates.supported || Build.VERSION.SDK_INT < 33 || !Updates.notifyOn(this)) return
    if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
    if (!force && prefs.getBoolean(Updates.NOTIF_ASKED, false)) return
    prefs.edit().putBoolean(Updates.NOTIF_ASKED, true).apply()
    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 41)
}

/** Buttons that sit side by side and wrap to a new line when the row is full. */
internal class SegmentFlow(ctx: android.content.Context, private val gap: Int) : ViewGroup(ctx) {
    override fun onMeasure(w: Int, h: Int) {
        val max = MeasureSpec.getSize(w); var x = 0; var y = 0; var rowH = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i); c.measure(MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST), MeasureSpec.UNSPECIFIED)
            if (x > 0 && x + c.measuredWidth > max) { x = 0; y += rowH + gap; rowH = 0 }
            x += c.measuredWidth + gap; rowH = maxOf(rowH, c.measuredHeight)
        }
        setMeasuredDimension(max, y + rowH)
    }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val max = r - l; val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        var x = 0; var y = 0; var rowH = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (x > 0 && x + c.measuredWidth > max) { x = 0; y += rowH + gap; rowH = 0 }
            val left = if (rtl) max - x - c.measuredWidth else x
            c.layout(left, y, left + c.measuredWidth, y + c.measuredHeight)
            x += c.measuredWidth + gap; rowH = maxOf(rowH, c.measuredHeight)
        }
    }
}
