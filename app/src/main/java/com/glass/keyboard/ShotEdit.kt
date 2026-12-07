package com.glass.keyboard

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot

/** A crop box on a picture [w]×[h]: dragged by a corner, an edge or from inside, never smaller than [min] or outside the picture. */
class CropBox(val w: Float, val h: Float, private val min: Float = 48f) {
    var l = 0f; var t = 0f; var r = w; var b = h
    /** What a drag started at (x, y) moves: "lt", "rt", "lb", "rb" (corners), "l", "t", "r", "b" (edges), "in" (the whole box) or null. */
    var grab: String? = null; private set
    val full get() = l <= 0f && t <= 0f && r >= w && b >= h

    fun reset() { l = 0f; t = 0f; r = w; b = h }

    /** Starts a drag at (x, y); [reach] is how far from a corner or edge (in picture pixels) still takes it. */
    fun start(x: Float, y: Float, reach: Float): String? {
        val nl = abs(x - l) <= reach; val nr = abs(x - r) <= reach; val nt = abs(y - t) <= reach; val nb = abs(y - b) <= reach
        val inX = x > l - reach && x < r + reach; val inY = y > t - reach && y < b + reach
        grab = when {
            nl && nt -> "lt"; nr && nt -> "rt"; nl && nb -> "lb"; nr && nb -> "rb"
            nl && inY -> "l"; nr && inY -> "r"; nt && inX -> "t"; nb && inX -> "b"
            x in l..r && y in t..b -> "in"
            else -> null
        }
        return grab
    }

    /** Moves what was grabbed by (dx, dy) picture pixels. */
    fun drag(dx: Float, dy: Float) {
        val g = grab ?: return
        if (g == "in") {
            val mx = dx.coerceIn(-l, w - r); val my = dy.coerceIn(-t, h - b)
            l += mx; r += mx; t += my; b += my; return
        }
        if ('l' in g) l = (l + dx).coerceIn(0f, r - min)
        if ('r' in g) r = (r + dx).coerceIn(l + min, w)
        if ('t' in g) t = (t + dy).coerceIn(0f, b - min)
        if ('b' in g) b = (b + dy).coerceIn(t + min, h)
    }

    fun end() { grab = null }
}

/** A text written on the picture: where its centre is, its colour and size (in picture pixels). */
data class ShotText(var text: String, var x: Float, var y: Float, var color: Int, var size: Float)

/**
 * The picture being edited: crop (a box with handles), pixelate (paint over what to hide), text (tap to write, drag to
 * move) and pen. Each change can be undone.
 */
@SuppressLint("ViewConstructor")
class ShotCanvas(ctx: Context, start: Bitmap) : View(ctx) {
    enum class Tool { CROP, PIXEL, TEXT, PEN }

    var bmp: Bitmap = start; private set
    val texts = ArrayList<ShotText>()
    var tool = Tool.PIXEL; set(v) { if (field == Tool.CROP && v != Tool.CROP) applyCrop(); field = v; selected = null; invalidate(); onChange() }
    var color = Color.WHITE; set(v) { field = v; selected?.let { it.color = v }; invalidate() }
    /** Brush (pixelate, pen) and text sizes, as a share of the picture's width. */
    var brush = 0.06f
    var textSize = 0.06f; set(v) { field = v; selected?.let { it.size = v * bmp.width }; invalidate() }
    var selected: ShotText? = null; private set
    var onChange: () -> Unit = {}
    /** Asks for a text to write (new, or to change an existing one), then calls back with it ("" deletes it). */
    var askText: (String, (String) -> Unit) -> Unit = { _, _ -> }
    var crop = CropBox(start.width.toFloat(), start.height.toFloat()); private set

    private class Step(val bmp: Bitmap, val texts: List<ShotText>)
    private val undo = ArrayList<Step>()
    val canUndo get() = undo.isNotEmpty()

    private val m = Matrix(); private val inv = Matrix()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.w(700); textAlign = Paint.Align.CENTER }
    private val dp = resources.displayMetrics.density

    private fun push() {
        undo += Step(bmp.copy(Bitmap.Config.ARGB_8888, true), texts.map { it.copy() })
        // a few steps only: each is a whole screenshot in memory
        while (undo.size > 4) undo.removeAt(0).bmp.recycle()
        onChange()
    }

    fun undo() {
        val s = undo.removeLastOrNull() ?: return
        bmp = s.bmp; texts.clear(); texts += s.texts; selected = null
        crop = CropBox(bmp.width.toFloat(), bmp.height.toFloat())
        invalidate(); onChange()
    }

    /** Cuts the picture to the crop box (texts keep their place on the picture). */
    fun applyCrop() {
        if (crop.full) return
        push()
        val l = crop.l.toInt(); val t = crop.t.toInt()
        val w = (crop.r - crop.l).toInt().coerceAtLeast(1); val h = (crop.b - crop.t).toInt().coerceAtLeast(1)
        bmp = Bitmap.createBitmap(bmp, l, t, w.coerceAtMost(bmp.width - l), h.coerceAtMost(bmp.height - t)).copy(Bitmap.Config.ARGB_8888, true)
        texts.forEach { it.x -= l; it.y -= t }
        crop = CropBox(bmp.width.toFloat(), bmp.height.toFloat())
        invalidate(); onChange()
    }

    /** The finished picture: the edited image with its texts written on it. */
    fun render(): Bitmap {
        if (tool == Tool.CROP) applyCrop()
        val out = bmp.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(out)
        texts.forEach { drawText(c, it) }
        return out
    }

    // ---------------------------------------------------------------- drawing

    private fun fit() {
        val pad = 12 * dp
        val s = minOf((width - pad * 2) / bmp.width, (height - pad * 2) / bmp.height)
        m.reset(); m.postScale(s, s); m.postTranslate((width - bmp.width * s) / 2, (height - bmp.height * s) / 2)
        m.invert(inv)
    }
    private val scale get() = FloatArray(9).also { m.getValues(it) }[0]

    private fun drawText(c: Canvas, t: ShotText) {
        tp.textSize = t.size
        val lines = t.text.split('\n')
        val lh = t.size * 1.2f
        val y0 = t.y - lh * (lines.size - 1) / 2 + t.size * 0.35f
        // a dark or light outline under the letters, so they read on any background
        val dark = Color.luminance(t.color) > 0.5f
        tp.style = Paint.Style.STROKE; tp.strokeWidth = t.size * 0.14f; tp.strokeJoin = Paint.Join.ROUND
        tp.color = if (dark) 0xCC000000.toInt() else 0xCCFFFFFF.toInt()
        lines.forEachIndexed { i, l -> c.drawText(l, t.x, y0 + i * lh, tp) }
        tp.style = Paint.Style.FILL; tp.color = t.color
        lines.forEachIndexed { i, l -> c.drawText(l, t.x, y0 + i * lh, tp) }
    }

    private fun bounds(t: ShotText): RectF {
        tp.textSize = t.size
        val lines = t.text.split('\n')
        val w = lines.maxOf { tp.measureText(it) }; val h = t.size * 1.2f * lines.size
        return RectF(t.x - w / 2, t.y - h / 2, t.x + w / 2, t.y + h / 2)
    }

    override fun onDraw(c: Canvas) {
        fit()
        c.save(); c.concat(m)
        c.drawBitmap(bmp, 0f, 0f, p)
        texts.forEach { drawText(c, it) }
        selected?.let { s ->
            val r = bounds(s); r.inset(-10f / scale, -8f / scale)
            line.color = 0xFF4DA3FF.toInt(); line.strokeWidth = 2f * dp / scale
            c.drawRoundRect(r, 8f / scale, 8f / scale, line)
        }
        if (tool == Tool.CROP) {
            val b = crop
            // the parts cut away go dark, the box gets a white rim and corner handles
            p.color = 0x99000000.toInt()
            c.drawRect(0f, 0f, b.w, b.t, p); c.drawRect(0f, b.b, b.w, b.h, p)
            c.drawRect(0f, b.t, b.l, b.b, p); c.drawRect(b.r, b.t, b.w, b.b, p)
            line.color = Color.WHITE; line.strokeWidth = 2f * dp / scale
            c.drawRect(b.l, b.t, b.r, b.b, line)
            line.strokeWidth = 5f * dp / scale
            val k = 22f * dp / scale
            for ((x, dx) in listOf(b.l to 1f, b.r to -1f)) for ((y, dy) in listOf(b.t to 1f, b.b to -1f)) {
                c.drawLine(x, y, x + dx * k, y, line); c.drawLine(x, y, x, y + dy * k, line)
            }
        }
        c.restore()
    }

    // ---------------------------------------------------------------- touch

    private var lastX = 0f; private var lastY = 0f; private var downX = 0f; private var downY = 0f
    private var moved = false
    private var pix: Bitmap? = null
    private var dragText: ShotText? = null
    private var stroke = false

    private fun toPic(x: Float, y: Float) = floatArrayOf(x, y).also { inv.mapPoints(it) }

    /** The picture pixelated: big blocks of its own colours (one block is about 1/40 of its width). */
    fun pixelated(src: Bitmap): Bitmap {
        val block = maxOf(8, src.width / 40)
        val small = Bitmap.createScaledBitmap(src, maxOf(1, src.width / block), maxOf(1, src.height / block), true)
        return Bitmap.createScaledBitmap(small, src.width, src.height, false).also { if (small != it) small.recycle() }
    }

    /** Paints with the current tool from (x0, y0) to (x1, y1), in picture pixels. */
    fun paint(x0: Float, y0: Float, x1: Float, y1: Float) {
        val c = Canvas(bmp)
        line.strokeWidth = brush * bmp.width
        if (tool == Tool.PIXEL) {
            val src = pix ?: pixelated(bmp).also { pix = it }
            line.shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            line.color = Color.BLACK
        } else { line.shader = null; line.color = color }
        if (x0 == x1 && y0 == y1) {
            line.style = Paint.Style.FILL; c.drawCircle(x0, y0, line.strokeWidth / 2, line); line.style = Paint.Style.STROKE
        } else c.drawLine(x0, y0, x1, y1, line)
        line.shader = null
    }

    /** Starts a stroke of the pixelate or pen tool (one undo step for the whole stroke). */
    fun beginStroke() { push(); pix?.recycle(); pix = null; stroke = true }
    fun endStroke() { stroke = false; pix?.recycle(); pix = null }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val (px, py) = toPic(e.x, e.y).let { it[0] to it[1] }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; lastX = px; lastY = py; moved = false
                parent?.requestDisallowInterceptTouchEvent(true)
                when (tool) {
                    Tool.CROP -> crop.start(px, py, 28f * dp / scale)
                    Tool.PIXEL, Tool.PEN -> { beginStroke(); paint(px, py, px, py); invalidate() }
                    Tool.TEXT -> { dragText = texts.lastOrNull { bounds(it).apply { inset(-16f / scale, -16f / scale) }.contains(px, py) }; if (dragText != null) push() }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (hypot(e.x - downX, e.y - downY) > 6 * dp) moved = true
                when (tool) {
                    Tool.CROP -> { crop.drag(px - lastX, py - lastY); invalidate() }
                    Tool.PIXEL, Tool.PEN -> { paint(lastX, lastY, px, py); invalidate() }
                    Tool.TEXT -> dragText?.let { it.x += px - lastX; it.y += py - lastY; selected = it; invalidate() }
                }
                lastX = px; lastY = py
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                when (tool) {
                    Tool.CROP -> crop.end()
                    Tool.PIXEL, Tool.PEN -> endStroke()
                    Tool.TEXT -> if (!moved && e.actionMasked == MotionEvent.ACTION_UP) {
                        val hit = dragText
                        if (hit != null) {
                            // a tap on a text: select it (its colour and size follow the controls); a second tap changes it
                            if (selected == hit) askText(hit.text) { s -> if (s.isBlank()) texts.remove(hit) else hit.text = s; selected = null; invalidate(); onChange() }
                            else { undo.removeLastOrNull()?.bmp?.recycle(); selected = hit; onChange() }
                        } else if (px in 0f..bmp.width.toFloat() && py in 0f..bmp.height.toFloat()) {
                            selected = null
                            askText("") { s -> if (s.isNotBlank()) { push(); val t = ShotText(s, px, py, color, textSize * bmp.width); texts += t; selected = t }; invalidate(); onChange() }
                        } else selected = null
                    }
                }
                dragText = null
                invalidate()
            }
        }
        return true
    }
}

/**
 * The screenshot editor: a full screen (the keyboard is too small for this) with crop, pixelate, text and pen. Done saves
 * the picture and goes back to the chat, where it waits in the keyboard's strip with Send.
 */
class ShotEditActivity : Activity() {
    companion object { const val EXTRA_ID = "id"; const val EXTRA_URI = "uri" }

    private lateinit var canvas: ShotCanvas
    private var shot: Shot? = null
    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    private val colors = intArrayOf(Color.WHITE, Color.BLACK, 0xFFE5484D.toInt(), 0xFFFFC53D.toInt(), 0xFF30A46C.toInt(), 0xFF3E8BFF.toInt())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getLongExtra(EXTRA_ID, -1)
        val uri = intent.getStringExtra(EXTRA_URI)?.let(Uri::parse)
        if (id < 0 || uri == null) { finish(); return }
        shot = Shot(id, uri, System.currentTimeMillis())
        // continue from the edited picture if this screenshot was edited before
        val start = runCatching { load(Shots.edited(this, id)?.let { Uri.fromFile(it) } ?: uri) }.getOrNull()
        if (start == null) { Toast.makeText(this, R.string.shots_failed, Toast.LENGTH_SHORT).show(); finish(); return }
        build(start)
    }

    /** The picture, halved until its long side is at most 3400 pixels (a phone's screenshot stays sharp; memory stays small). */
    private fun load(u: Uri): Bitmap {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(u)!!.use { BitmapFactory.decodeStream(it, null, o) }
        var s = 1
        while (maxOf(o.outWidth, o.outHeight) / s > 3400) s *= 2
        val b = contentResolver.openInputStream(u)!!.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s }) }!!
        return b.copy(Bitmap.Config.ARGB_8888, true).also { if (it != b) b.recycle() }
    }

    private fun build(start: Bitmap) {
        val fg = Color.WHITE; val dim = 0xFF9A9AA0.toInt(); val acc = 0xFF3E8BFF.toInt(); val panel = 0xFF1C1C1F.toInt()
        val rtl = resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF0E0E10.toInt()) }
        fun label(t: String, size: Float = 15f, color: Int = fg, click: (() -> Unit)? = null) = TextView(this).apply {
            text = t; textSize = size; setTextColor(color); gravity = Gravity.CENTER; typeface = Fonts.w(600)
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
            if (click != null) { setOnClickListener { click() }; isClickable = true }
        }
        fun pillBg(c: Int) = roundBg(c, dp(20f).toFloat())

        // top: ✕ cancel · ↶ undo · Done
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6f), dp(4f), dp(6f), dp(4f)) }
        val undo = label("↶", 22f) { canvas.undo() }
        val done = label(getString(R.string.shots_done)) { finishEditing() }.apply { background = pillBg(acc) }
        top.addView(label("✕", 20f) { finish() })
        top.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        top.addView(undo)
        top.addView(done, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8f) })
        root.addView(top)

        canvas = ShotCanvas(this, start)
        root.addView(canvas, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // the controls of the chosen tool (colours, size), above the tools
        val opts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16f), dp(6f), dp(16f), dp(2f)) }
        val hint = label("", 13f, dim).apply { setPadding(0, dp(4f), 0, dp(4f)) }
        val colorRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        val dots = colors.map { c ->
            View(this).apply { background = roundBg(c, dp(16f).toFloat(), 0xFF555555.toInt(), dp(1f)); setOnClickListener { canvas.color = c; refreshDots() } }
                .also { colorRow.addView(it, LinearLayout.LayoutParams(dp(32f), dp(32f)).apply { marginStart = dp(7f); marginEnd = dp(7f) }) }
        }
        dotViews = dots
        val size = SeekBar(this).apply { max = 100 }
        val applyCrop = label(getString(R.string.shots_crop_apply), 14f) { canvas.applyCrop() }.apply { background = pillBg(0xFF2C2C30.toInt()) }
        opts.addView(hint)
        opts.addView(colorRow)
        opts.addView(size, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6f) })
        opts.addView(applyCrop, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.CENTER_HORIZONTAL })
        root.addView(opts)

        // the tools
        val tools = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setBackgroundColor(panel); setPadding(dp(6f), dp(6f), dp(6f), dp(6f)) }
        val toolViews = HashMap<ShotCanvas.Tool, TextView>()
        fun show() {
            val t = canvas.tool
            toolViews.forEach { (k, v) -> v.background = if (k == t) pillBg(0xFF34343A.toInt()) else null; v.setTextColor(if (k == t) fg else dim) }
            hint.text = getString(when (t) { ShotCanvas.Tool.CROP -> R.string.shots_hint_crop; ShotCanvas.Tool.PIXEL -> R.string.shots_hint_pixel
                ShotCanvas.Tool.TEXT -> R.string.shots_hint_text; ShotCanvas.Tool.PEN -> R.string.shots_hint_pen })
            colorRow.visibility = if (t == ShotCanvas.Tool.TEXT || t == ShotCanvas.Tool.PEN) View.VISIBLE else View.GONE
            size.visibility = if (t == ShotCanvas.Tool.CROP) View.GONE else View.VISIBLE
            applyCrop.visibility = if (t == ShotCanvas.Tool.CROP) View.VISIBLE else View.GONE
            size.progress = (((if (t == ShotCanvas.Tool.TEXT) canvas.textSize else canvas.brush) - 0.02f) / 0.13f * 100).toInt().coerceIn(0, 100)
            undo.alpha = if (canvas.canUndo) 1f else 0.35f
            refreshDots()
        }
        size.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, v: Int, fromUser: Boolean) {
                if (!fromUser) return
                val f = 0.02f + v / 100f * 0.13f
                if (canvas.tool == ShotCanvas.Tool.TEXT) canvas.textSize = f else canvas.brush = f
            }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
        for ((t, name) in listOf(ShotCanvas.Tool.CROP to R.string.shots_crop, ShotCanvas.Tool.PIXEL to R.string.shots_pixel,
            ShotCanvas.Tool.TEXT to R.string.shots_text, ShotCanvas.Tool.PEN to R.string.shots_pen)) {
            val v = label(getString(name), 14f) { canvas.tool = t; show() }
            toolViews[t] = v
            tools.addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(3f); marginEnd = dp(3f) })
        }
        root.addView(tools)
        canvas.onChange = { show() }
        canvas.askText = { old, then -> askText(old, then) }
        root.layoutDirection = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        // the screen runs under the status and navigation bars (Android 15): keep the controls clear of them
        root.setOnApplyWindowInsetsListener { v, insets ->
            val (t, b) = if (Build.VERSION.SDK_INT >= 30) insets.getInsets(WindowInsets.Type.systemBars()).let { it.top to it.bottom }
                else @Suppress("DEPRECATION") (insets.systemWindowInsetTop to insets.systemWindowInsetBottom)
            v.setPadding(0, t, 0, b); insets
        }
        setContentView(root, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        show()
    }

    private var dotViews: List<View> = emptyList()
    private fun refreshDots() = dotViews.forEachIndexed { i, v ->
        val on = colors[i] == canvas.color
        v.background = roundBg(colors[i], dp(16f).toFloat(), if (on) 0xFF3E8BFF.toInt() else 0xFF555555.toInt(), dp(if (on) 3f else 1f))
    }

    private fun askText(old: String, then: (String) -> Unit) {
        val et = EditText(this).apply {
            setText(old); setSelection(old.length); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
        }
        val box = FrameLayout(this).apply { setPadding(dp(20f), dp(8f), dp(20f), 0); addView(et) }
        val d = AlertDialog.Builder(this).setTitle(if (old.isEmpty()) R.string.shots_text_add else R.string.shots_text_change).setView(box)
            .setPositiveButton(android.R.string.ok) { _, _ -> then(et.text.toString().trim()) }
            .setNegativeButton(android.R.string.cancel, null)
        if (old.isNotEmpty()) d.setNeutralButton(R.string.shots_text_delete) { _, _ -> then("") }
        d.show().window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        et.requestFocus()
    }

    /** Saves the edited picture and goes back to the chat, where the keyboard offers it with Send. */
    private fun finishEditing() {
        val s = shot ?: return finish()
        val out = canvas.render()
        val f = Shots.editedFile(this, s.id)
        val ok = runCatching {
            val part = File(f.parentFile, f.name + ".part")
            part.outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
            part.renameTo(f)
        }.getOrDefault(false)
        out.recycle()
        if (!ok) { Toast.makeText(this, R.string.shots_failed, Toast.LENGTH_SHORT).show(); return }
        Shots.offer(this, s)
        Toast.makeText(this, R.string.shots_ready, Toast.LENGTH_LONG).show()
        finish()
    }
}
