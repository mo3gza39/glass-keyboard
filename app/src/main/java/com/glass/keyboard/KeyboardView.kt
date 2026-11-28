package com.glass.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

interface KeyListener {
    fun onKeyDown(k: Key)
    fun onKey(k: Key, text: String? = null)
    /** Where a letter tap landed: every nearby letter with its log-probability (closer = likelier). */
    fun onTapOptions(options: List<Pair<String, Float>>)
    fun onBackRepeat(count: Int)
    fun onBackSelect(words: Int)
    fun onBackSelectDone(cancel: Boolean)
    fun onSpaceSwipe(dir: Int)
    fun onCursorMove(dir: Int)
    fun onShiftDouble()
}

@SuppressLint("ViewConstructor")
class KeyboardView(ctx: Context, private val listener: KeyListener) : View(ctx) {
    var theme: KbTheme = KbTheme.LIGHT; set(v) { field = v; invalidate() }
    var rows: List<Row> = emptyList(); set(v) { field = v; requestLayout(); layoutKeys(); invalidate() }
    var shiftState = 0; set(v) { field = v; invalidate() }   // 0 off, 1 once, 2 locked
    var enterIcon = R.drawable.ic_enter; set(v) { field = v; invalidate() }
    var showPreview = true
    var showHints = true; set(v) { field = v; invalidate() }
    /** Incognito: smudge every letter so someone looking over your shoulder can't read the keys. */
    var blurLabels = false
        set(v) { if (field == v) return; field = v
            setLayerType(if (v) LAYER_TYPE_SOFTWARE else LAYER_TYPE_NONE, null); invalidate() }
    private val blurFilter = android.graphics.BlurMaskFilter(1f, android.graphics.BlurMaskFilter.Blur.NORMAL)
    private val regular = Fonts.w(400)

    private val u get() = width / Layouts.U_W
    private val v get() = vScale(context, width)
    private val rect = RectF()
    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val semi = Fonts.w(600)
    private val icons = HashMap<Int, Drawable>()
    private val h = Handler(Looper.getMainLooper())

    private class Touch(val id: Int, val key: Key, val x0: Float, val y0: Float = 0f) {
        var popup: List<String>? = null; var popX = 0f; var popY = 0f; var cellW = 0f; var cellH = 0f; var sel = 0
        var repeating = false; var swipeDir = 0; var long: Runnable? = null
        var cursor = false; var lastX = 0f
        var selecting = false; var selWords = 0; var reps = 0
    }
    private val touches = HashMap<Int, Touch>()
    private var lastShiftTap = 0L

    private fun icon(id: Int): Drawable = icons.getOrPut(id) { context.getDrawable(id)!!.mutate() }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec)
        setMeasuredDimension(w, (vScale(context, w) * Layouts.TOTAL_H).toInt())
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = layoutKeys()

    private fun layoutKeys() {
        if (width == 0) return
        val u = u; val v = v
        var y = Layouts.TOP_PAD * v
        for (r in rows) {
            val total = r.keys.sumOf { it.w.toDouble() }.toFloat() + Layouts.GAP * (r.keys.size - 1)
            var x = (Layouts.U_W - total) / 2 * u
            for (k in r.keys) {
                k.x = x; k.y = y; k.width = k.w * u; k.height = r.h * v
                x += (k.w + Layouts.GAP) * u
            }
            y += (r.h + Layouts.ROW_GAP) * v
        }
    }

    // Language switch: letters fade out of their keys, then the other language fades in. Keys don't move.
    private var labelAlpha = 255
    private var anim: android.animation.ValueAnimator? = null

    fun animateChange(@Suppress("UNUSED_PARAMETER") dir: Int, change: () -> Unit) {
        if (width == 0 || height == 0) { change(); return }
        anim?.cancel()
        var changed = false
        anim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 260
            addUpdateListener {
                val p = it.animatedValue as Float
                if (p >= 0.5f && !changed) { changed = true; change() }
                labelAlpha = ((if (p < 0.5f) 1f - p * 2 else p * 2 - 1f) * 255).toInt().coerceIn(0, 255)
                invalidate()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) { if (!changed) { changed = true; change() }; labelAlpha = 255; invalidate() }
            })
            start()
        }
    }

    override fun onDraw(c: Canvas) {
        val u = v
        // Long-press on space: the letters disappear while the finger moves the cursor.
        val hide = touches.values.any { it.cursor }
        drawKeys(c, hide)
        if (hide) return
        touches.values.forEach { t ->
            val p = t.popup
            if (p != null) drawPopup(c, t, p, u)
            else if (showPreview && !blurLabels && t.key.type == KT.CHAR && !t.key.num && !t.key.fn) drawPreview(c, t.key, u)
        }
    }

    private fun drawKeys(c: Canvas, hideLabels: Boolean) {
        val u = v
        val radius = 15f * u
        linePaint.strokeWidth = max(1f, 1.2f * u * 2)
        linePaint.color = theme.line
        val pressed = touches.values.map { it.key }.toSet()
        for (r in rows) for (k in r.keys) {
            if (k.type == KT.SPACER) continue
            rect.set(k.x, k.y, k.x + k.width, k.y + k.height)
            var col = if (k.fn) theme.fn else theme.key
            if (k in pressed && !hideLabels) col = if (theme.dark) blend(col, 0x33FFFFFF) else blend(col, 0x1A000000)
            if (theme.glass) drawGlassKey(c, k, radius, u, k in pressed && !hideLabels)
            else if (theme.liquid) {
                val rr = 22f * u
                if (!theme.dark) { keyPaint.color = 0x12000000; c.drawRoundRect(RectF(rect.left, rect.top + 2.5f * u, rect.right, rect.bottom + 2.5f * u), rr, rr, keyPaint) }
                keyPaint.color = col; c.drawRoundRect(rect, rr, rr, keyPaint)
            }
            else { keyPaint.color = col; c.drawRoundRect(rect, radius, radius, keyPaint) }
        }
        if (theme.glass && theme.dark) text.setShadowLayer(4f * u, 0f, 1.5f * u, 0x55000000) else text.clearShadowLayer()
        text.maskFilter = if (blurLabels) android.graphics.BlurMaskFilter(maxOf(2f, u * 7f), android.graphics.BlurMaskFilter.Blur.NORMAL) else null
        val layer = labelAlpha < 255
        if (layer) c.saveLayerAlpha(null, labelAlpha)
        for (r in rows) for (k in r.keys) {
            if (k.type == KT.SPACER) continue
            if (!hideLabels || k.type == KT.SPACE) drawKeyFace(c, k, u)
        }
        if (layer) c.restore()
        text.maskFilter = null
    }

    /** Glass key: frosted fill with a soft top sheen, a light rim brighter at the top, and a faint shadow. */
    private val glassFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glassRim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val glassShadow = Paint(Paint.ANTI_ALIAS_FLAG)
    private fun drawGlassKey(c: Canvas, k: Key, radius: Float, u: Float, pressed: Boolean) {
        val top = k.y; val bot = k.y + k.height
        glassShadow.color = if (theme.dark) 0x26000000 else 0x14000000
        c.drawRoundRect(RectF(k.x, top + 3f * u, k.x + k.width, bot + 3f * u), radius, radius, glassShadow)
        val base = if (k.fn) theme.glassBase * 0.6f else theme.glassBase
        val boost = if (pressed) 0.16f else 0f
        fun white(a: Float) = ((a.coerceIn(0f, 1f) * 255).toInt() shl 24) or 0xFFFFFF
        glassFill.shader = android.graphics.LinearGradient(0f, top, 0f, bot,
            intArrayOf(white(base + 0.12f + boost), white(base + boost), white(base - 0.03f + boost)), floatArrayOf(0f, 0.45f, 1f),
            android.graphics.Shader.TileMode.CLAMP)
        rect.set(k.x, top, k.x + k.width, bot)
        c.drawRoundRect(rect, radius, radius, glassFill)
        glassRim.strokeWidth = max(1f, 2.2f * u)
        glassRim.shader = android.graphics.LinearGradient(0f, top, 0f, bot, white(if (theme.dark) 0.45f else 0.85f), white(if (theme.dark) 0.08f else 0.30f), android.graphics.Shader.TileMode.CLAMP)
        val inset = glassRim.strokeWidth / 2
        rect.set(k.x + inset, top + inset, k.x + k.width - inset, bot - inset)
        c.drawRoundRect(rect, radius, radius, glassRim)
    }

    private fun blend(base: Int, over: Int): Int {
        val a = (over ushr 24) / 255f
        fun ch(s: Int) = ((base shr s and 0xFF) * (1 - a) + (over shr s and 0xFF) * a).toInt()
        return (base and 0xFF000000.toInt()) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private fun drawIcon(c: Canvas, id: Int, k: Key, size: Float, color: Int) {
        val d = icon(id)
        d.setTint(color)
        val l = (k.cx - size / 2).toInt(); val t = (k.y + k.height / 2 - size / 2).toInt()
        d.setBounds(l, t, l + size.toInt(), t + size.toInt()); d.draw(c)
    }

    private fun drawKeyFace(c: Canvas, k: Key, u: Float) {
        text.typeface = if (theme.liquid) regular else semi
        text.color = theme.fg
        val iconSize = 56f * u
        when (k.type) {
            KT.BACK -> drawIcon(c, R.drawable.ic_backspace, k, iconSize, theme.fg)
            KT.EMOJI -> drawIcon(c, R.drawable.ic_emoji, k, iconSize, theme.fg)
            KT.GLOBE -> drawIcon(c, R.drawable.ic_globe, k, iconSize, theme.fg)
            KT.ENTER -> drawIcon(c, enterIcon, k, iconSize, theme.fg)
            KT.SHIFT -> {
                val on = shiftState > 0
                drawIcon(c, if (shiftState == 2) R.drawable.ic_shift_lock else R.drawable.ic_shift, k, iconSize, if (on || !theme.glass) theme.acc else theme.fg)
                if (on) { // filled arrow when active
                    keyPaint.color = theme.acc
                    val s = iconSize / 24f; val ox = k.cx - iconSize / 2; val oy = k.y + k.height / 2 - iconSize / 2
                    val path = android.graphics.Path().apply {
                        moveTo(ox + 12 * s, oy + (if (shiftState == 2) 3 else 4) * s); lineTo(ox + 20 * s, oy + (if (shiftState == 2) 11 else 12) * s)
                        lineTo(ox + 16 * s, oy + (if (shiftState == 2) 11 else 12) * s); lineTo(ox + 16 * s, oy + (if (shiftState == 2) 16 else 18) * s)
                        lineTo(ox + 8 * s, oy + (if (shiftState == 2) 16 else 18) * s); lineTo(ox + 8 * s, oy + (if (shiftState == 2) 11 else 12) * s)
                        lineTo(ox + 4 * s, oy + (if (shiftState == 2) 11 else 12) * s); close()
                    }
                    c.drawPath(path, keyPaint)
                }
            }
            KT.SPACE -> {
                val moving = touches.values.any { it.key === k && it.cursor }
                text.textSize = 38f * u
                if (moving) text.color = theme.acc
                c.drawText(if (moving) "◀   ▶" else k.label, k.cx, k.y + k.height / 2 + 13f * u, text)
            }
            KT.SYM, KT.PAGE -> { text.textSize = (if (k.label.length > 3) 32f else 36f) * u; c.drawText(k.label, k.cx, k.y + k.height / 2 + 12f * u, text) }
            KT.CHAR -> {
                if (k.num) { text.textSize = 43f * u; c.drawText(k.label, k.cx, k.y + k.height / 2 + 15f * u, text); return }
                val label = k.label
                if (k.hint != null && showHints) {
                    text.textSize = 26f * u; text.color = theme.hint
                    c.drawText(k.hint, k.cx, k.y + 29f * u, text)
                    text.color = theme.fg
                }
                if (k.fn && k.label == ".") { text.textSize = 52f * u; c.drawText(".", k.cx, k.y + k.height - 18f * u, text); return }
                if (k.big) { text.textSize = 54f * u; c.drawText(label, k.cx, k.y + k.height * 0.87f, text) }
                else if (k.fn && label.length > 1) { text.textSize = 34f * u; c.drawText(label, k.cx, k.y + k.height / 2 + 12f * u, text) }
                else if (k.fn) { text.textSize = 52f * u; c.drawText(label, k.cx, k.y + k.height / 2 + 18f * u, text) }
                else { text.textSize = 56f * u; c.drawText(label, k.cx, k.y + k.height - 12f * u, text) }
            }
            else -> {}
        }
    }

    private fun drawPreview(c: Canvas, k: Key, u: Float) {
        val w = k.width * 1.25f; val hh = k.height * 1.15f
        val l = min(max(2f, k.cx - w / 2), width - w - 2f); val t = k.y - hh - k.height * 0.12f
        rect.set(l, t, l + w, t + hh)
        keyPaint.color = 0x33000000; c.drawRoundRect(RectF(rect.left, rect.top + 3 * u, rect.right, rect.bottom + 3 * u), 18 * u, 18 * u, keyPaint)
        keyPaint.color = theme.pop; c.drawRoundRect(rect, 18 * u, 18 * u, keyPaint)
        text.color = theme.fg; text.textSize = hh * 0.55f
        val label = if (k.big) k.label else k.out.let { if (shiftState > 0) it.uppercase() else it }
        c.drawText(label, rect.centerX(), rect.centerY() + hh * 0.2f, text)
    }

    private fun drawPopup(c: Canvas, t: Touch, p: List<String>, u: Float) {
        rect.set(t.popX, t.popY, t.popX + t.cellW * p.size, t.popY + t.cellH)
        keyPaint.color = 0x40000000; c.drawRoundRect(RectF(rect.left, rect.top + 4 * u, rect.right, rect.bottom + 4 * u), 18 * u, 18 * u, keyPaint)
        keyPaint.color = theme.pop; c.drawRoundRect(rect, 18 * u, 18 * u, keyPaint)
        text.textSize = t.cellH * 0.48f
        p.forEachIndexed { i, s ->
            val x = t.popX + i * t.cellW
            if (i == t.sel) {
                keyPaint.color = theme.acc
                c.drawRoundRect(RectF(x, t.popY, x + t.cellW, t.popY + t.cellH), 18 * u, 18 * u, keyPaint)
                text.color = if (theme.glass) theme.popSelFg else 0xFFFFFFFF.toInt()
            } else text.color = theme.fg
            c.drawText(s, x + t.cellW / 2, t.popY + t.cellH / 2 + t.cellH * 0.17f, text)
        }
    }

    private fun keyAt(x: Float, y: Float): Key? {
        val u = v
        var best: Key? = null
        for ((ri, r) in rows.withIndex()) {
            val k0 = r.keys.firstOrNull() ?: continue
            val top = if (ri == 0) -1e9f else k0.y - Layouts.ROW_GAP * u / 2
            val bot = if (ri == rows.size - 1) 1e9f else k0.y + k0.height + Layouts.ROW_GAP * u / 2
            if (y < top || y >= bot) continue
            var bd = Float.MAX_VALUE
            for (k in r.keys) {
                if (k.type == KT.SPACER) continue
                val d = if (x < k.x) k.x - x else if (x > k.x + k.width) x - k.x - k.width else 0f
                if (d < bd) { bd = d; best = k }
            }
            break
        }
        return best
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex; val id = e.getPointerId(i)
                // A new finger finishes any plain key still held by another finger (fast two-thumb typing).
                touches.values.filter { it.popup == null && !it.repeating && it.key.type == KT.CHAR }.toList().forEach { finish(it, false) }
                val k = keyAt(e.getX(i), e.getY(i)) ?: return true
                val t = Touch(id, k, e.getX(i), e.getY(i))
                touches[id] = t
                listener.onKeyDown(k)
                if (k.type == KT.SHIFT) {
                    val now = System.currentTimeMillis()
                    if (now - lastShiftTap < 300) { listener.onShiftDouble(); lastShiftTap = 0; touches.remove(id); invalidate(); return true }
                    lastShiftTap = now
                }
                if (k.alts.isNotEmpty()) { t.long = Runnable { openPopup(t) }; h.postDelayed(t.long!!, 330) }
                if (k.type == KT.SPACE) {
                    // Long press on space, then slide: move the cursor between letters.
                    t.long = Runnable { if (t.swipeDir == 0) { t.cursor = true; t.lastX = t.x0; performHapticFeedback(HAPTIC_FEEDBACK_ENABLED); invalidate() } }
                    h.postDelayed(t.long!!, 350)
                }
                if (k.type == KT.BACK) {
                    // Hold: delete letters, speeding up to whole words (SwiftKey-style).
                    val rep = object : Runnable { override fun run() {
                        t.repeating = true; t.reps++; listener.onBackRepeat(t.reps)
                        h.postDelayed(this, if (t.reps > 14) 160L else 55L)
                    } }
                    t.long = rep; h.postDelayed(rep, 420)
                }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until e.pointerCount) {
                    val t = touches[e.getPointerId(i)] ?: continue
                    val x = e.getX(i)
                    t.popup?.let { p ->
                        val s = ((x - t.popX) / t.cellW).toInt().coerceIn(0, p.size - 1)
                        if (s != t.sel) { t.sel = s; invalidate() }
                    }
                    // Backspace: slide left to select words (released → deleted).
                    if (t.key.type == KT.BACK && !t.selecting && t.x0 - x > 40f * u) {
                        t.selecting = true; t.long?.let { h.removeCallbacks(it) }
                        performHapticFeedback(HAPTIC_FEEDBACK_ENABLED)
                    }
                    if (t.selecting) {
                        val n = ((t.x0 - x - 20f * u) / (55f * u)).toInt().coerceAtLeast(0) + if (t.x0 - x > 40f * u) 1 else 0
                        if (n != t.selWords) { t.selWords = n; listener.onBackSelect(n) }
                    } else if (t.cursor) {
                        val step = 34f * u
                        while (x - t.lastX > step) { listener.onCursorMove(1); t.lastX += step }
                        while (t.lastX - x > step) { listener.onCursorMove(-1); t.lastX -= step }
                    } else if (t.key.type == KT.SPACE && abs(x - t.x0) > width * 0.12f) {
                        t.swipeDir = if (x > t.x0) 1 else -1
                        t.long?.let { h.removeCallbacks(it) }
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                touches[e.getPointerId(e.actionIndex)]?.let { finish(it, false) }
            }
            MotionEvent.ACTION_CANCEL -> touches.values.toList().forEach { finish(it, true) }
        }
        return true
    }

    private fun finish(t: Touch, cancel: Boolean) {
        touches.remove(t.id)
        t.long?.let { h.removeCallbacks(it) }
        invalidate()
        if (t.selecting) { listener.onBackSelectDone(cancel || t.selWords == 0); return }
        if (cancel || t.repeating || t.cursor) return
        val p = t.popup
        when {
            p != null -> listener.onKey(t.key, p[t.sel])
            t.key.type == KT.SPACE && t.swipeDir != 0 -> listener.onSpaceSwipe(t.swipeDir)
            else -> {
                if (t.key.type == KT.CHAR && !t.key.num && !t.key.fn) listener.onTapOptions(tapOptions(t.x0, t.y0))
                listener.onKey(t.key)
            }
        }
    }

    /** Gaussian touch model: distance measured in key pitches, sigma = 0.5 pitch. */
    private fun tapOptions(x: Float, y: Float): List<Pair<String, Float>> {
        val u = u; val v = v
        val px = (rows.getOrNull(1)?.keys?.firstOrNull()?.width ?: (86f * u)) + Layouts.GAP * u
        val py = (Layouts.ROW_H + Layouts.ROW_GAP) * v
        val out = ArrayList<Pair<String, Float>>()
        var sum = 0.0
        for (r in rows) for (k in r.keys) {
            if (k.type != KT.CHAR || k.num || k.fn || k.out.length != 1 || !k.out[0].isLetter()) continue
            val dx = (x - k.cx) / px; val dy = (y - (k.y + k.height / 2)) / py
            val d2 = dx * dx + dy * dy
            if (d2 > 2.6f) continue
            val w = Math.exp(-d2 / (2 * 0.25))
            out += k.out.lowercase() to w.toFloat(); sum += w
        }
        if (sum <= 0) return emptyList()
        return out.map { it.first to Math.log(it.second / sum).toFloat() }.filter { it.second > -4.5f }.sortedByDescending { it.second }.take(4)
    }

    private fun openPopup(t: Touch) {
        if (!touches.containsValue(t)) return
        val k = t.key
        val list = k.alts.toMutableList()
        t.cellW = max(k.width, 76f * u); t.cellH = k.height
        val total = t.cellW * list.size
        var left = k.x
        if (left + total > width - 2) left = k.x + k.width - total
        t.popX = max(2f, left); t.popY = k.y - t.cellH - k.height * 0.12f
        t.popup = list; t.sel = 0
        performHapticFeedback(HAPTIC_FEEDBACK_ENABLED)
        invalidate()
    }
}
