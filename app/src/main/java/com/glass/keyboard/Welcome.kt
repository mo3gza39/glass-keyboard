package com.glass.keyboard

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsetsController
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * The welcome screens, shown once, the first time the app opens: the mark and "your typing experience", privacy, the
 * dictionaries (their real word counts), what the keyboard can do, and turning it on. Skip is always there. Everything
 * is drawn in code (no pictures or videos are shipped for it), so it costs the app almost nothing once seen.
 */
class WelcomeActivity : Activity() {
    companion object {
        /** True until the welcome screens were seen or skipped. */
        fun due(c: Context) = !Prefs.of(c).getBoolean(Prefs.WELCOMED, false)
    }

    private val ink = 0xFFF4F6FF.toInt()
    private val soft = 0xB3E3E7FF.toInt()
    private val accent = 0xFF7C83FF.toInt()
    private val teal = 0xFF2DD4BF.toInt()
    private lateinit var pages: FrameLayout
    private lateinit var dots: LinearLayout
    private lateinit var next: TextView
    private val built = ArrayList<() -> View>()
    private var at = 0
    private var shown: View? = null
    private var readyPage: ReadySteps? = null

    private fun dp(v: Float) = v * resources.displayMetrics.density
    private fun dpi(v: Int) = (v * resources.displayMetrics.density).toInt()
    private val rtl get() = L.dir(this) == View.LAYOUT_DIRECTION_RTL

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.layoutDirection = L.dir(this)
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.setSystemBarsAppearance(0, WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
        } else legacyBars()
        legacyColors()

        val root = FrameLayout(this)
        root.addView(Aurora(this), FrameLayout.LayoutParams(MATCH, MATCH))
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutDirection = L.dir(context) }
        root.addView(column, FrameLayout.LayoutParams(MATCH, MATCH))
        root.setOnApplyWindowInsetsListener { _, ins ->
            @Suppress("DEPRECATION") column.setPadding(0, ins.systemWindowInsetTop, 0, ins.systemWindowInsetBottom); ins
        }
        // Skip, always at the top
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END or Gravity.CENTER_VERTICAL; setPadding(dpi(16), dpi(10), dpi(16), 0) }
        top.addView(TextView(this).apply {
            text = getString(R.string.welcome_skip); textSize = 15f; setTextColor(soft); typeface = Fonts.w(600)
            setPadding(dpi(14), dpi(8), dpi(14), dpi(8)); background = pill(0x1FFFFFFF)
            setOnClickListener { finishWelcome() }
        })
        column.addView(top, LinearLayout.LayoutParams(MATCH, WRAP))
        pages = FrameLayout(this)
        column.addView(pages, LinearLayout.LayoutParams(MATCH, 0, 1f))
        // the dots and the big button
        val bottom = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dpi(24), 0, dpi(24), dpi(18)) }
        dots = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        bottom.addView(dots, LinearLayout.LayoutParams(WRAP, WRAP).apply { bottomMargin = dpi(18) })
        next = TextView(this).apply {
            textSize = 17f; typeface = Fonts.w(700); setTextColor(Color.WHITE); gravity = Gravity.CENTER
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xFF4338CA.toInt(), 0xFF5B5FEF.toInt(), 0xFF14B8C8.toInt())).apply { cornerRadius = dp(28f) }
            elevation = dp(6f)
            setOnClickListener { if (at == built.size - 1) finishWelcome() else go(at + 1) }
        }
        bottom.addView(next, LinearLayout.LayoutParams(MATCH, dpi(56)))
        column.addView(bottom, LinearLayout.LayoutParams(MATCH, WRAP))
        setContentView(root)

        built += { logoPage() }
        built += { privacyPage() }
        built += { wordsPage() }
        built += { featuresPage() }
        built += { readyPage() }
        repeat(built.size) { dots.addView(View(this), LinearLayout.LayoutParams(dpi(8), dpi(8)).apply { marginStart = dpi(4); marginEnd = dpi(4) }) }
        swipes()
        go(savedInstanceState?.getInt("at") ?: 0, first = true)
    }

    @Suppress("DEPRECATION")
    private fun legacyBars() { window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN }

    @Suppress("DEPRECATION")
    private fun legacyColors() { window.statusBarColor = Color.TRANSPARENT; window.navigationBarColor = Color.TRANSPARENT }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putInt("at", at) }

    override fun onResume() { super.onResume(); readyPage?.refresh() }

    private fun finishWelcome() {
        Prefs.of(this).edit().putBoolean(Prefs.WELCOMED, true).apply()
        finish()
        @Suppress("DEPRECATION") overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (at > 0) go(at - 1) else finishWelcome() }

    /** Swiping sideways goes to the next or the previous screen (the other way round in right-to-left). */
    @SuppressLint("ClickableViewAccessibility")
    private fun swipes() {
        var x0 = 0f; var y0 = 0f
        pages.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x0 = e.x; y0 = e.y; true }
                MotionEvent.ACTION_UP -> {
                    val dx = e.x - x0
                    if (abs(dx) > dp(60f) && abs(dx) > abs(e.y - y0)) {
                        val forward = if (rtl) dx > 0 else dx < 0
                        if (forward && at < built.size - 1) go(at + 1) else if (!forward && at > 0) go(at - 1)
                    }
                    true
                }
                else -> true
            }
        }
    }

    /** Shows screen [i]: the old one slides out and fades, the new one comes in from the side it is on. */
    private fun go(i: Int, first: Boolean = false) {
        val dir = if (i >= at) 1 else -1
        at = i.coerceIn(0, built.size - 1)
        val old = shown
        val v = built[at]()
        shown = v
        pages.addView(v, FrameLayout.LayoutParams(MATCH, MATCH))
        val shift = dp(48f) * dir * (if (rtl) -1 else 1)
        if (!first) {
            v.alpha = 0f; v.translationX = shift
            v.animate().alpha(1f).translationX(0f).setDuration(340).setInterpolator(DecelerateInterpolator(1.6f)).start()
        }
        old?.animate()?.alpha(0f)?.translationX(-shift)?.setDuration(240)?.withEndAction { pages.removeView(old) }?.start()
        next.text = getString(if (at == built.size - 1) R.string.welcome_start else R.string.welcome_next)
        for (k in 0 until dots.childCount) {
            val d = dots.getChildAt(k)
            val on = k == at
            d.background = pill(if (on) Color.WHITE else 0x55FFFFFF)
            val lp = d.layoutParams as LinearLayout.LayoutParams
            ValueAnimator.ofInt(lp.width, dpi(if (on) 24 else 8)).apply {
                duration = 260; addUpdateListener { lp.width = it.animatedValue as Int; d.layoutParams = lp }
                start()
            }
        }
    }

    // ------------------------------------------------------------------ the screens

    private fun pageColumn(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; layoutDirection = L.dir(context)
        setPadding(dpi(28), dpi(8), dpi(28), dpi(8))
    }

    /** A page that scrolls when the phone is small, its content centred when there is room. */
    private fun page(col: LinearLayout): View = android.widget.ScrollView(this).apply {
        isFillViewport = true; isVerticalScrollBarEnabled = false
        addView(FrameLayout(context).apply { addView(col, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER)) }, ViewGroup.LayoutParams(MATCH, WRAP))
    }

    private fun title(s: String, size: Float = 28f) = TextView(this).apply {
        text = s; textSize = size; setTextColor(ink); typeface = Fonts.w(800); gravity = Gravity.CENTER; setPadding(0, dpi(22), 0, dpi(8))
    }

    private fun body(s: String) = TextView(this).apply {
        text = s; textSize = 15.5f; setTextColor(soft); gravity = Gravity.CENTER; setLineSpacing(0f, 1.25f)
    }

    /** The views come up one after the other. */
    private fun rise(vararg vs: View, from: Long = 120L) = vs.forEachIndexed { i, v ->
        v.alpha = 0f; v.translationY = dp(18f)
        v.animate().alpha(1f).translationY(0f).setStartDelay(from + i * 90L).setDuration(420).setInterpolator(DecelerateInterpolator(1.8f)).start()
    }

    private fun logoPage(): View {
        val col = pageColumn()
        val logo = LogoMark(this)
        col.addView(logo, LinearLayout.LayoutParams(dpi(168), dpi(168)))
        val kicker = TextView(this).apply {
            text = getString(R.string.your_typing_experience); textSize = 12f; setTextColor(soft); typeface = Fonts.w(700); letterSpacing = 0.22f
            gravity = Gravity.CENTER; setPadding(0, dpi(28), 0, dpi(6))
        }
        val name = TextView(this).apply {
            val n = getString(R.string.app_name)
            text = android.text.SpannableString("$n.").apply { setSpan(android.text.style.ForegroundColorSpan(teal), n.length, n.length + 1, 0) }
            textSize = 34f; setTextColor(ink); typeface = Fonts.w(800); gravity = Gravity.CENTER; textDirection = View.TEXT_DIRECTION_LTR
        }
        val tag = TextView(this).apply {
            text = getString(R.string.intelligent_personal_private); textSize = 17f; setTextColor(soft); typeface = Fonts.w(600); gravity = Gravity.CENTER
            setPadding(0, dpi(8), 0, 0)
        }
        col.addView(kicker); col.addView(name); col.addView(tag)
        rise(kicker, name, tag, from = 520L)
        return page(col)
    }

    private fun privacyPage(): View {
        val col = pageColumn()
        val shield = ShieldMark(this)
        col.addView(shield, LinearLayout.LayoutParams(dpi(140), dpi(140)))
        val t = title(getString(R.string.welcome_privacy_title))
        val b = body(getString(R.string.welcome_privacy_body))
        col.addView(t); col.addView(b)
        val rows = listOf(R.drawable.ic_keyboard to R.string.welcome_privacy_1, R.drawable.ic_globe to R.string.welcome_privacy_2,
            R.drawable.ic_incognito to R.string.welcome_privacy_3).map { (ic, s) -> glassRow(ic, getString(s)) }
        rows.forEach { col.addView(it, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dpi(10) }) }
        rise(t, b, *rows.toTypedArray(), from = 300L)
        return page(col)
    }

    private fun wordsPage(): View {
        val col = pageColumn()
        val t = title(getString(R.string.welcome_words_title))
        val b = body(getString(R.string.welcome_words_body))
        val cards = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; layoutDirection = L.dir(context) }
        val ar = counter(getString(R.string.welcome_words_ar), "ض")
        val en = counter(getString(R.string.welcome_words_en), "A")
        cards.addView(ar.first, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = dpi(6) })
        cards.addView(en.first, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dpi(6) })
        col.addView(t); col.addView(b)
        col.addView(cards, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dpi(26) })
        val learn = glassRow(R.drawable.ic_edit, getString(R.string.welcome_words_learn))
        col.addView(learn, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dpi(14) })
        rise(t, b, cards, learn)
        // the real counts, read from the dictionaries shipped with this build, counted up
        Background.run(kotlinx.coroutines.Dispatchers.IO) {
            val na = Words.count(this, "ar"); val ne = Words.count(this, "en")
            runOnUiThread { countUp(ar.second, na); countUp(en.second, ne) }
        }
        return page(col)
    }

    private fun featuresPage(): View {
        val col = pageColumn()
        val t = title(getString(R.string.welcome_features_title))
        col.addView(t)
        val items = listOf(
            Triple(R.drawable.ic_clipboard, R.string.welcome_f_clip, R.string.welcome_f_clip_sub),
            Triple(R.drawable.ic_translate, R.string.welcome_f_translate, R.string.welcome_f_translate_sub),
            Triple(R.drawable.ic_apps, R.string.welcome_f_apps, R.string.welcome_f_apps_sub),
            Triple(R.drawable.ic_mic, R.string.welcome_f_more, R.string.welcome_f_more_sub))
        val cards = ArrayList<View>()
        items.chunked(2).forEach { pair ->
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; layoutDirection = L.dir(context) }
            pair.forEachIndexed { i, (ic, h, s) ->
                val card = featureCard(ic, getString(h), getString(s))
                cards += card
                line.addView(card, LinearLayout.LayoutParams(0, MATCH, 1f).apply { if (i == 0) marginEnd = dpi(6) else marginStart = dpi(6) })
            }
            col.addView(line, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dpi(12) })
        }
        t.alpha = 0f; t.animate().alpha(1f).setDuration(300).start()
        cards.forEachIndexed { i, v ->
            v.alpha = 0f; v.scaleX = 0.86f; v.scaleY = 0.86f
            v.animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(160L + i * 90L).setDuration(380).setInterpolator(OvershootInterpolator(1.4f)).start()
        }
        return page(col)
    }

    private fun readyPage(): View {
        val col = pageColumn()
        val mark = LogoMark(this, small = true)
        col.addView(mark, LinearLayout.LayoutParams(dpi(110), dpi(110)))
        val t = title(getString(R.string.welcome_ready_title))
        val b = body(getString(R.string.welcome_ready_body))
        col.addView(t); col.addView(b)
        val steps = ReadySteps()
        readyPage = steps
        col.addView(steps.box, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dpi(20) })
        rise(t, b, steps.box)
        return page(col)
    }

    /** The two steps that turn the keyboard on, each ticked once done. */
    private inner class ReadySteps {
        val box = LinearLayout(this@WelcomeActivity).apply { orientation = LinearLayout.VERTICAL }
        private val enable = stepRow(1, getString(R.string.welcome_step_enable)) { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
        private val pick = stepRow(2, getString(R.string.welcome_step_pick)) { (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker() }
        init {
            box.addView(enable.first, LinearLayout.LayoutParams(MATCH, WRAP))
            box.addView(pick.first, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dpi(10) })
            refresh()
        }
        fun refresh() {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            val on = imm.enabledInputMethodList.any { it.packageName == packageName }
            val current = SpellSetup.isThisApp(this@WelcomeActivity, Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD))
            enable.second(on); pick.second(current)
        }
    }

    private fun stepRow(n: Int, label: String, go: () -> Unit): Pair<View, (Boolean) -> Unit> {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; layoutDirection = L.dir(context)
            background = glass(18f); setPadding(dpi(14), dpi(14), dpi(16), dpi(14))
            setOnClickListener { go() }
        }
        val badge = TextView(this).apply { text = "$n"; textSize = 15f; typeface = Fonts.w(800); gravity = Gravity.CENTER; setTextColor(Color.WHITE) }
        row.addView(badge, LinearLayout.LayoutParams(dpi(32), dpi(32)).apply { marginEnd = dpi(14) })
        val tv = TextView(this).apply { text = label; textSize = 16f; typeface = Fonts.w(600); setTextColor(ink) }
        row.addView(tv, LinearLayout.LayoutParams(0, WRAP, 1f))
        val state = TextView(this).apply { textSize = 13f; typeface = Fonts.w(700) }
        row.addView(state)
        return row to { done: Boolean ->
            badge.text = if (done) "✓" else "$n"
            badge.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (done) teal else accent) }
            state.text = getString(if (done) R.string.welcome_step_done else R.string.welcome_step_go)
            state.setTextColor(if (done) teal else soft)
            row.isClickable = !done; row.alpha = if (done) 0.75f else 1f
        }
    }

    private fun counter(label: String, glyph: String): Pair<View, TextView> {
        val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; background = glass(22f); setPadding(dpi(12), dpi(18), dpi(12), dpi(18)) }
        card.addView(TextView(this).apply {
            text = glyph; textSize = 22f; typeface = Fonts.w(800); setTextColor(Color.WHITE); gravity = Gravity.CENTER
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF5B5FEF.toInt(), 0xFF14B8C8.toInt())).apply { cornerRadius = dp(14f) }
        }, LinearLayout.LayoutParams(dpi(48), dpi(48)))
        val num = TextView(this).apply { text = "0"; textSize = 30f; typeface = Fonts.w(800); setTextColor(ink); gravity = Gravity.CENTER; setPadding(0, dpi(12), 0, 0) }
        card.addView(num)
        card.addView(TextView(this).apply { text = label; textSize = 14f; setTextColor(soft); gravity = Gravity.CENTER })
        return card to num
    }

    private fun countUp(tv: TextView, n: Int) {
        val f = java.text.NumberFormat.getIntegerInstance(java.util.Locale.US)
        ValueAnimator.ofInt(0, n).apply {
            duration = 1400; interpolator = DecelerateInterpolator(2.2f)
            addUpdateListener { tv.text = f.format(it.animatedValue as Int) }
            start()
        }
    }

    private fun glassRow(icon: Int, text: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; layoutDirection = L.dir(context)
        background = glass(18f); setPadding(dpi(14), dpi(13), dpi(16), dpi(13))
        addView(FrameLayout(context).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x33A5B4FC) }
            addView(ImageView(context).apply { setImageDrawable(getDrawable(icon)!!.mutate().apply { setTint(0xFFC7D2FE.toInt()) }) },
                FrameLayout.LayoutParams(dpi(20), dpi(20), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dpi(38), dpi(38)).apply { marginEnd = dpi(14) })
        addView(TextView(context).apply { this.text = text; textSize = 14.5f; setTextColor(ink); setLineSpacing(0f, 1.15f) }, LinearLayout.LayoutParams(0, WRAP, 1f))
    }

    private fun featureCard(icon: Int, head: String, sub: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; background = glass(22f); setPadding(dpi(16), dpi(16), dpi(14), dpi(16))
        layoutDirection = L.dir(context)
        addView(FrameLayout(context).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF4338CA.toInt(), 0xFF14B8C8.toInt())).apply { cornerRadius = dp(14f) }
            addView(ImageView(context).apply { setImageDrawable(getDrawable(icon)!!.mutate().apply { setTint(Color.WHITE) }) },
                FrameLayout.LayoutParams(dpi(22), dpi(22), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dpi(44), dpi(44)))
        addView(TextView(context).apply { text = head; textSize = 16f; typeface = Fonts.w(700); setTextColor(ink); setPadding(0, dpi(12), 0, dpi(4)) })
        addView(TextView(context).apply { text = sub; textSize = 13f; setTextColor(soft); setLineSpacing(0f, 1.15f) })
    }

    private fun glass(r: Float) = GradientDrawable().apply { cornerRadius = dp(r); setColor(0x1AFFFFFF); setStroke(dpi(1), 0x26FFFFFF) }
    private fun pill(c: Int) = GradientDrawable().apply { cornerRadius = dp(100f); setColor(c) }
}

/** How many words a dictionary of this build holds (its lines). */
object Words {
    fun count(c: Context, lang: String): Int = runCatching {
        c.assets.open("dict_$lang.txt").bufferedReader().useLines { s -> s.count { it.isNotBlank() } }
    }.getOrDefault(0)
}

/** The night sky behind the welcome screens: deep blue, with soft coloured lights drifting slowly. */
private class Aurora(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t0 = SystemClock.uptimeMillis()
    private val blobs = listOf(Triple(0xFF4338CA.toInt(), 0.2f, 0.18f), Triple(0xFF14B8C8.toInt(), 0.85f, 0.42f), Triple(0xFF7C3AED.toInt(), 0.35f, 0.85f))

    override fun onDraw(c: Canvas) {
        c.drawColor(0xFF080A1A.toInt())
        val t = (SystemClock.uptimeMillis() - t0) / 1000f
        val w = width.toFloat(); val h = height.toFloat()
        blobs.forEachIndexed { i, (col, fx, fy) ->
            val x = w * (fx + 0.08f * sin(t * 0.21f + i * 2.1f))
            val y = h * (fy + 0.05f * cos(t * 0.17f + i * 1.3f))
            val r = maxOf(w, h) * 0.55f
            p.shader = RadialGradient(x, y, r, intArrayOf((col and 0xFFFFFF) or 0x66000000, (col and 0xFFFFFF) or 0x1A000000, 0), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(x, y, r, p)
        }
        p.shader = null
        postInvalidateDelayed(32)
    }
}

/** The app's mark: it pops in, a light sweeps across it once, then it floats gently with a soft halo. */
private class LogoMark(ctx: Context, private val small: Boolean = false) : View(ctx) {
    private val bg = ctx.getDrawable(R.drawable.ic_launcher_bg)!!
    private val fg = ctx.getDrawable(R.drawable.ic_launcher_fg)!!
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clip = Path()
    private val box = RectF()
    private val t0 = SystemClock.uptimeMillis()

    override fun onDraw(c: Canvas) {
        val t = (SystemClock.uptimeMillis() - t0) / 1000f
        val s = minOf(width, height).toFloat()
        val cx = width / 2f; val cy = height / 2f
        // pop in (overshoot), then float
        val pop = if (t < 0.7f) OvershootInterpolator(2f).getInterpolation(t / 0.7f) else 1f
        val float = if (small) 0f else sin(t * 1.6f) * s * 0.025f
        val side = s * 0.72f * pop
        // the halo breathes behind it
        val halo = 0.55f + 0.15f * sin(t * 2.2f)
        p.shader = RadialGradient(cx, cy + float, s * 0.5f, intArrayOf(0x995B5FEF.toInt(), 0x3314B8C8, 0), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
        p.alpha = (255 * halo * pop.coerceIn(0f, 1f)).toInt()
        c.drawCircle(cx, cy + float, s * 0.5f, p)
        p.shader = null; p.alpha = 255
        if (side <= 1f) { postInvalidateOnAnimation(); return }
        box.set(cx - side / 2, cy - side / 2 + float, cx + side / 2, cy + side / 2 + float)
        val rad = side * 0.26f
        c.save()
        clip.reset(); clip.addRoundRect(box, rad, rad, Path.Direction.CW); c.clipPath(clip)
        bg.setBounds(box.left.toInt(), box.top.toInt(), box.right.toInt(), box.bottom.toInt()); bg.draw(c)
        // the launcher drawing is made for a 108dp canvas with the mark in its middle 72dp
        val big = side * 1.5f
        fg.setBounds((cx - big / 2).toInt(), (box.centerY() - big / 2).toInt(), (cx + big / 2).toInt(), (box.centerY() + big / 2).toInt()); fg.draw(c)
        // one light sweep after it lands
        val sw = (t - 0.8f) / 0.9f
        if (sw in 0f..1f) {
            val x = box.left - side + sw * side * 3
            p.shader = LinearGradient(x - side * 0.3f, box.top, x + side * 0.3f, box.bottom, intArrayOf(0, 0x66FFFFFF, 0), null, Shader.TileMode.CLAMP)
            c.drawRect(box, p); p.shader = null
        }
        c.restore()
        postInvalidateOnAnimation()
    }
}

/** A shield that draws itself, then a tick inside it, with a ring that pulses out. */
private class ShieldMark(ctx: Context) : View(ctx) {
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shield = Path(); private val tick = Path(); private val part = Path()
    private val t0 = SystemClock.uptimeMillis()

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val s = minOf(w, h) / 24f; val ox = (w - 24 * s) / 2; val oy = (h - 24 * s) / 2
        fun x(v: Float) = ox + v * s
        fun y(v: Float) = oy + v * s
        shield.reset()
        shield.moveTo(x(12f), y(2.5f)); shield.lineTo(x(19.8f), y(5.6f)); shield.lineTo(x(19.8f), y(11.4f))
        shield.cubicTo(x(19.8f), y(16.2f), x(16.4f), y(20.1f), x(12f), y(21.4f))
        shield.cubicTo(x(7.6f), y(20.1f), x(4.2f), y(16.2f), x(4.2f), y(11.4f))
        shield.lineTo(x(4.2f), y(5.6f)); shield.close()
        tick.reset(); tick.moveTo(x(8.6f), y(12.2f)); tick.lineTo(x(11.1f), y(14.7f)); tick.lineTo(x(15.6f), y(9.9f))
        stroke.strokeWidth = 1.5f * s
    }

    override fun onDraw(c: Canvas) {
        val t = (SystemClock.uptimeMillis() - t0) / 1000f
        val cx = width / 2f; val cy = height / 2f; val r = minOf(width, height) / 2f
        // pulse ring
        val k = (t % 2.2f) / 2.2f
        fill.color = (((1f - k) * 70).toInt() shl 24) or 0x2DD4BF
        c.drawCircle(cx, cy, r * (0.55f + 0.45f * k), fill)
        // the shield's inside, then its outline drawing itself
        val a = ((t - 0.1f) / 0.9f).coerceIn(0f, 1f)
        fill.color = ((a * 40).toInt() shl 24) or 0x7C83FF
        c.drawPath(shield, fill)
        stroke.color = 0xFFC7D2FE.toInt(); draw(c, shield, a)
        stroke.color = 0xFF2DD4BF.toInt(); draw(c, tick, ((t - 0.9f) / 0.45f).coerceIn(0f, 1f))
        postInvalidateOnAnimation()
    }

    private fun draw(c: Canvas, path: Path, f: Float) {
        if (f <= 0f) return
        val m = PathMeasure(path, false)
        part.reset(); m.getSegment(0f, m.length * DecelerateInterpolator().getInterpolation(f), part, true)
        c.drawPath(part, stroke)
    }
}

private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
