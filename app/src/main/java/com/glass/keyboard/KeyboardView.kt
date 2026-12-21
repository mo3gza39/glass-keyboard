package com.glass.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
    /** The language a swipe on space to that side switches to (null: there is only one). */
    fun swipeLabel(dir: Int): String? = null
    fun onCursorMove(dir: Int)
    /** Up (-1) or down (1) one line, from the space-bar trackpad. */
    fun onCursorMoveV(dir: Int)
    /** The space-bar trackpad turned on (long press) or off (finger lifted). */
    fun onCursorMode(on: Boolean)
    fun onShiftDouble()
}

@SuppressLint("ViewConstructor")
/** The tallest and deepest letters of each script: a row's letters are fitted against these, so they share one baseline. */
private const val AR_REF = "آأإلكطظجعحخقيضغ"
private const val LAT_REF = "AQbdfghjklpqtyÉ"
private val BRACKETS = mapOf('(' to ')', ')' to '(', '[' to ']', ']' to '[', '{' to '}', '}' to '{', '<' to '>', '>' to '<', '«' to '»', '»' to '«')

class KeyboardView(ctx: Context, private val listener: KeyListener) : View(ctx) {
    var theme: KbTheme = KbTheme.LIGHT; set(v) { field = v; keysDirty = true; invalidate() }
    // the height never depends on the rows (onMeasure), so a new layout (shift, page, language) needs no relayout of the window
    var rows: List<Row> = emptyList(); set(v) { field = v; layoutKeys(); invalidate() }
    var shiftState = 0; set(v) { field = v; keysDirty = true; invalidate() }   // 0 off, 1 once, 2 locked
    var enterIcon = R.drawable.ic_enter; set(v) { field = v; keysDirty = true; invalidate() }
    var showPreview = true
    var showHints = true; set(v) { field = v; keysDirty = true; invalidate() }
    /** Arabic is written right to left: the delete key's arrow points the way the text is erased (to the right). */
    var mirrorBack = false; set(v) { if (v != field) { field = v; keysDirty = true; invalidate() } }
    /** Incognito: a gentle purple tint on the keys, letters stay fully readable. */
    var incognitoTint = false; set(v) { field = v; keysDirty = true; invalidate() }

    // The keys (shapes, letters, icons) change only with the layout, theme, shift state or size, so they are drawn once
    // into a bitmap; a key press then costs one bitmap blit plus a small highlight, not a redraw of every key.
    private var keysBmp: android.graphics.Bitmap? = null
    private var keysDirty = true

    /**
     * One-handed mode: the width the rows take their height from (the whole screen), so the narrower keyboard keeps the
     * height you chose instead of shrinking with its width. 0 = its own width.
     */
    var heightWidth = 0; set(x) { if (x != field) { field = x; keysDirty = true; requestLayout() } }
    private val u get() = width / Layouts.U_W
    private val v get() = vScale(context, if (heightWidth > 0) heightWidth else width)
    private val rect = RectF()
    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val icons = HashMap<Int, Drawable>()
    private val h = Handler(Looper.getMainLooper())

    private class Touch(val id: Int, val key: Key, val x0: Float, val y0: Float = 0f) {
        val t0 = SystemClock.uptimeMillis(); var popT0 = 0L
        var popup: List<String>? = null; var popX = 0f; var popY = 0f; var cellW = 0f; var cellH = 0f; var sel = 0
        var popCols = 1; var popRows = 1
        var repeating = false; var swipeDir = 0; var swipe: List<String>? = null; var swiped = false; var long: Runnable? = null
        var cursor = false; var lastX = 0f; var lastY = 0f
        var selecting = false; var selWords = 0; var reps = 0
    }
    private val touches = HashMap<Int, Touch>()
    private var lastShiftTap = 0L
    /** How long a long-press pop-up takes to open and settle (ms). */
    private val POP_MS = 360f

    /**
     * The little buzz of a long press (pop-up, trackpad, word selection), when vibration is on in the settings, at the
     * strength set there.
     */
    private fun longPressBuzz() = Haptics.key(context, long = true)

    private fun icon(id: Int): Drawable = icons.getOrPut(id) { context.getDrawable(id)!!.mutate() }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec)
        setMeasuredDimension(w, (vScale(context, if (heightWidth > 0) heightWidth else w) * Layouts.TOTAL_H).toInt())
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = layoutKeys()

    override fun onDetachedFromWindow() {
        fade?.cancel(); ghost = null; ghostBuf?.recycle(); ghostBuf = null
        keysBmp?.recycle(); keysBmp = null; keysDirty = true
        super.onDetachedFromWindow()
    }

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
        // A tall key (number pad operators) reaches down to the bottom of the last row it covers.
        for ((ri, r) in rows.withIndex()) for (k in r.keys) if (k.span > 1) {
            val last = rows.getOrNull(ri + k.span - 1)?.keys?.firstOrNull() ?: continue
            k.height = last.y + last.height - k.y
        }
        keysDirty = true
    }

    // Crossfade: a language or page change (letters, symbols, number pad) dissolves from a snapshot of the old
    // keyboard into the new one, instead of cutting. The keys themselves never jump.
    private var ghost: Bitmap? = null
    /** The snapshot bitmap, kept and reused: a full-keyboard bitmap was allocated on every switch between pages. */
    private var ghostBuf: Bitmap? = null
    private var ghostAlpha = 0
    private val ghostPaint = Paint()
    private var fade: android.animation.ValueAnimator? = null

    fun transition(change: () -> Unit) {
        if (width == 0 || height == 0 || !isAttachedToWindow) { change(); return }
        fade?.cancel(); endGhost()
        val snap = ghostBuf?.takeIf { it.width == width && it.height == height && !it.isRecycled }
            ?: runCatching { Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888) }.getOrNull()?.also { ghostBuf?.recycle(); ghostBuf = it }
        if (snap == null) { change(); return }
        snap.eraseColor(0)
        draw(Canvas(snap))
        ghost = snap; ghostAlpha = 255
        change()
        fade = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 190; interpolator = android.view.animation.DecelerateInterpolator(1.5f)
            addUpdateListener { ghostAlpha = ((1f - it.animatedValue as Float) * 255).toInt().coerceIn(0, 255); invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) { endGhost(); invalidate() }
                override fun onAnimationCancel(a: android.animation.Animator) { endGhost() }
            })
            start()
        }
    }

    private fun endGhost() { ghost = null }

    fun animateChange(change: () -> Unit) = transition(change)

    // Key press glow: a key lights up fast and fades out slowly, instead of snapping between two colours.
    private val glow = HashMap<Key, Float>()
    private var glowT = 0L

    /** Moves every key's glow towards pressed (1) or released (0). Returns true while something is still moving. */
    private fun stepGlow(pressed: Set<Key>): Boolean {
        val now = SystemClock.uptimeMillis()
        val dt = if (glowT == 0L) 16L else (now - glowT).coerceIn(1L, 50L)
        glowT = now
        for (k in pressed) glow[k] = minOf(1f, (glow[k] ?: 0f) + dt / 30f)
        val it = glow.entries.iterator()
        var moving = false
        while (it.hasNext()) {
            val e = it.next()
            if (e.key in pressed) { if (e.value < 1f) moving = true; continue }
            val v = e.value - dt / 140f
            if (v <= 0f) it.remove() else { e.setValue(v); moving = true }
        }
        if (glow.isEmpty()) glowT = 0L
        return moving
    }

    private fun fadeAlpha(argb: Int, f: Float) = (((argb ushr 24) * f.coerceIn(0f, 1f)).toInt() shl 24) or (argb and 0xFFFFFF)

    override fun onDraw(c: Canvas) {
        drawAll(c)
        ghost?.let { g -> ghostPaint.alpha = ghostAlpha; c.drawBitmap(g, 0f, 0f, ghostPaint) }
    }

    private fun drawAll(c: Canvas) {
        // Long-press on space: the letters disappear while the finger moves the cursor.
        val hide = touches.values.any { it.cursor }
        var moving = false
        if (hide) { drawKeys(c, true, live = true); return }
        val bmp = ensureKeys()
        if (bmp != null) { c.drawBitmap(bmp, 0f, 0f, null); moving = drawGlowOverlays(c) } else drawKeys(c, false, live = true)
        touches.values.forEach { t ->
            val p = t.popup
            val s = t.swipe
            if (p != null) moving = drawPopup(c, t, p) || moving
            else if (s != null) moving = drawPopup(c, t, s) || moving
            else if (showPreview && t.key.type == KT.CHAR && !t.key.num && !t.key.fn) moving = drawPreview(c, t) || moving
        }
        if (moving) postInvalidateOnAnimation()
    }

    // Sizes (text, icons, radii, strokes) use the horizontal unit so they never outgrow a key's fixed
    // width; only row height/spacing follows the user's keyboard-height setting (vScale/`v`).
    /** The key layer, redrawn only when [keysDirty]. */
    private fun ensureKeys(): android.graphics.Bitmap? {
        if (width == 0 || height == 0) return null
        var b = keysBmp
        if (b == null || b.width != width || b.height != height) {
            b?.recycle()
            b = runCatching { android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888) }.getOrNull() ?: return null
            keysBmp = b; keysDirty = true
        }
        if (keysDirty) { b.eraseColor(0); drawKeys(Canvas(b), false, live = false); keysDirty = false }
        return b
    }

    /** The press highlight of the keys being touched (and the ones still fading out), drawn over the key layer. Returns true while moving. */
    private fun drawGlowOverlays(c: Canvas): Boolean {
        val moving = stepGlow(touches.values.map { it.key }.toSet())
        if (glow.isEmpty()) return moving
        val u = u
        for (r in rows) for (k in r.keys) {
            val g = glow[k] ?: continue
            if (g <= 0f || k.type == KT.SPACER) continue
            val kr = if (k.pill) min(k.width, k.height) / 2 else if (theme.liquid) 22f * u else 15f * u
            rect.set(k.x, k.y, k.x + k.width, k.y + k.height)
            keyPaint.color = if (theme.glass) (((0.16f * g).coerceIn(0f, 1f) * 255).toInt() shl 24) or 0xFFFFFF
                else fadeAlpha(if (theme.dark) 0x33FFFFFF else 0x1A000000, g)
            c.drawRoundRect(rect, kr, kr, keyPaint)
        }
        return moving
    }

    private fun drawKeys(c: Canvas, hideLabels: Boolean, live: Boolean) {
        val u = u
        val radius = 15f * u
        linePaint.strokeWidth = max(1f, 1.2f * u * 2)
        linePaint.color = theme.line
        val pressed = touches.values.map { it.key }.toSet()
        val glowing = if (live) stepGlow(if (hideLabels) emptySet() else pressed) else false
        for (r in rows) for (k in r.keys) {
            if (k.type == KT.SPACER) continue
            rect.set(k.x, k.y, k.x + k.width, k.y + k.height)
            var col = if (k.fn) theme.fn else theme.key
            val g = if (!live || hideLabels) 0f else (glow[k] ?: 0f)
            if (g > 0f) col = blend(col, fadeAlpha(if (theme.dark) 0x33FFFFFF else 0x1A000000, g))
            if (incognitoTint) col = blend(col, if (theme.dark) 0x1A9B7BFF else 0x149B7BFF)
            // trackpad: the space bar under the finger is a shade darker than the blank keys
            val pad = hideLabels && k.type == KT.SPACE
            if (pad) col = blend(col, if (theme.dark) 0x38FFFFFF else 0x38000000)
            val kr = if (k.pill) min(k.width, k.height) / 2 else radius
            if (theme.glass) drawGlassKey(c, k, kr, u, if (pad) 1f else g)
            else if (theme.liquid) {
                val rr = if (k.pill) kr else 22f * u
                if (!theme.dark) { keyPaint.color = 0x12000000; c.drawRoundRect(RectF(rect.left, rect.top + 2.5f * u, rect.right, rect.bottom + 2.5f * u), rr, rr, keyPaint) }
                keyPaint.color = col; c.drawRoundRect(rect, rr, rr, keyPaint)
            }
            else { keyPaint.color = col; c.drawRoundRect(rect, kr, kr, keyPaint) }
        }
        if (theme.glass && theme.dark) text.setShadowLayer(4f * u, 0f, 1.5f * u, 0x55000000) else text.clearShadowLayer()
        for (r in rows) for (k in r.keys) {
            if (k.type == KT.SPACER) continue
            if (!hideLabels) drawKeyFace(c, k, u * faceScale)
        }
        if (glowing) postInvalidateOnAnimation()
    }

    /** Glass key: frosted fill with a soft top sheen, a light rim brighter at the top, and a faint shadow. */
    private val glassFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glassRim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val glassShadow = Paint(Paint.ANTI_ALIAS_FLAG)
    private fun drawGlassKey(c: Canvas, k: Key, radius: Float, u: Float, press: Float) {
        val top = k.y; val bot = k.y + k.height
        glassShadow.color = if (theme.dark) 0x26000000 else 0x14000000
        c.drawRoundRect(RectF(k.x, top + 3f * u, k.x + k.width, bot + 3f * u), radius, radius, glassShadow)
        val base = if (k.fn) theme.glassBase * 0.6f else theme.glassBase
        val boost = 0.16f * press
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

    /** Letters, icons and labels follow the key height: taller keys (height setting) get bigger faces, kept inside the key's width. */
    private val faceScale get() = (v / u).coerceIn(0.7f, 1.4f)

    /**
     * Writing right to left, a bracket shows the other way round in the text: "(" opens on the right and looks like ")".
     * The keys show it as it will appear, like the phone's own keyboard does.
     */
    var mirrorBrackets = false; set(v) { if (v != field) { field = v; keysDirty = true; invalidate() } }
    private fun face(s: String) = if (mirrorBrackets && s.length == 1) BRACKETS[s[0]]?.toString() ?: s else s

    private fun drawFit(c: Canvas, k: Key, s0: String, x: Float, y: Float, top: Float = k.y + k.height * 0.05f) {
        // letters of one row are measured against the tallest and deepest letters of their script, so they all move
        // together and keep one baseline; anything else (digits, labels) against itself
        val ref = when {
            k.big -> AR_REF
            k.type == KT.CHAR && !k.fn && !k.num && s0.length == 1 && s0[0].isLetter() -> LAT_REF
            else -> null
        }
        drawInside(c, face(s0), x, y, k.width * 0.88f, top, k.y + k.height * 0.95f, ref)
    }

    private val ink = android.graphics.Rect()
    /**
     * Draws [s] centred on [x] with its baseline at [y], kept inside [maxW] and between [top] and [bottom]. The places
     * are tuned to the phone's usual font; another phone's font (or a picked one) can be wider, taller or sit lower,
     * and its letters were cut at the key's edge. So the real ink is measured: too big, it shrinks; out of the box,
     * it moves back in.
     */
    private fun drawInside(c: Canvas, s: String, x: Float, y: Float, maxW: Float, top: Float, bottom: Float, ref: String? = null) {
        if (s.isEmpty()) return
        var w = text.measureText(s)
        if (w > maxW) { text.textSize *= maxW / w; w = maxW }
        // the ink can reach past the letter's advance (ض and ش lean out on the left in heavy fonts): it is fitted too
        text.getTextBounds(s, 0, s.length, ink)
        if (ink.width() > maxW && ink.width() > 0) {
            val f = maxW / ink.width(); text.textSize *= f; w *= f
            ink.set((ink.left * f).toInt(), (ink.top * f).toInt(), (ink.right * f).toInt(), (ink.bottom * f).toInt())
        }
        var bx = x
        val left = x - w / 2 + ink.left; val right = x - w / 2 + ink.right
        if (left < x - maxW / 2) bx += (x - maxW / 2) - left
        else if (right > x + maxW / 2) bx -= right - (x + maxW / 2)
        val m = ref ?: s
        text.getTextBounds(m, 0, m.length, ink)
        val room = bottom - top
        if (ink.height() > room && ink.height() > 0) {
            val f = room / ink.height()
            text.textSize *= f
            ink.set((ink.left * f).toInt(), (ink.top * f).toInt(), (ink.right * f).toInt(), (ink.bottom * f).toInt())
        }
        var by = y
        if (by + ink.bottom > bottom) by = bottom - ink.bottom
        if (by + ink.top < top) by = top - ink.top
        c.drawText(s, bx, by, text)
    }

    private fun drawKeyFace(c: Canvas, k: Key, u: Float) {
        // the letter font and weight picked in Appearance (every theme follows the weight slider)
        text.typeface = Fonts.key(context)
        text.color = theme.fg
        val iconSize = minOf(56f * u, k.width * 0.7f, k.height * 0.7f)
        when (k.type) {
            KT.BACK -> {
                if (mirrorBack) { c.save(); c.scale(-1f, 1f, k.cx, k.y + k.height / 2) }
                drawIcon(c, R.drawable.ic_backspace, k, iconSize, theme.fg)
                if (mirrorBack) c.restore()
            }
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
                if (k.label == Layouts.SPACE_GLYPH && !moving) drawSpaceGlyph(c, k, u)
                else drawFit(c, k, if (moving) "◀   ▶" else k.label, k.cx, k.y + k.height / 2 + 13f * u)
            }
            KT.SYM, KT.PAGE, KT.NUMPAD -> {
                text.textSize = (if (k.label.length > 3) 32f else 36f) * u * (if (k.pad) 1.12f else 1f)
                drawFit(c, k, k.label, k.cx, k.y + k.height / 2 + text.textSize * 0.34f)
            }
            KT.CHAR -> {
                if (k.parts.isNotEmpty()) { drawParts(c, k, u); return }
                if (k.pad) {
                    // number pad: big face centred in the key (digits larger than operators and punctuation)
                    text.textSize = (if (k.label.length > 1) 44f else if (k.num && k.label[0].isDigit()) 74f else 62f) * u
                    drawFit(c, k, k.label, k.cx, k.y + k.height / 2 + text.textSize * 0.35f)
                    return
                }
                if (k.num) { text.textSize = 43f * u; drawFit(c, k, k.label, k.cx, k.y + k.height / 2 + 15f * u); return }
                val label = k.label
                val hinted = k.hint != null && showHints
                if (hinted) {
                    text.textSize = 26f * u; text.color = theme.hint
                    drawFit(c, k, k.hint!!, k.cx, k.y + 29f * u)
                    text.color = theme.fg
                }
                if (k.fn && k.label == ".") { text.textSize = 52f * u; drawFit(c, k, ".", k.cx, k.y + k.height - 18f * u); return }
                // an Arabic letter's dots and hamza stay under the small symbol (with heavy fonts they ran into it)
                if (k.big) { text.textSize = 54f * u; drawFit(c, k, label, k.cx, k.y + k.height * 0.87f, if (hinted) k.y + 34f * u else k.y + k.height * 0.05f) }
                else if (k.fn && label.length > 1) { text.textSize = 34f * u; drawFit(c, k, label, k.cx, k.y + k.height / 2 + 12f * u) }
                else if (k.fn) { text.textSize = 52f * u; drawFit(c, k, label, k.cx, k.y + k.height / 2 + 18f * u) }
                else { text.textSize = 56f * u; drawFit(c, k, label, k.cx, k.y + k.height - 12f * u) }
            }
            else -> {}
        }
    }

    /** The open-box "space" sign of the number pad. */
    private val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private fun drawSpaceGlyph(c: Canvas, k: Key, u: Float) {
        glyph.color = theme.fg; glyph.strokeWidth = 5.5f * u
        val hw = 26f * u; val top = k.y + k.height / 2 - 6f * u; val bot = k.y + k.height / 2 + 9f * u
        val path = android.graphics.Path().apply { moveTo(k.cx - hw, top); lineTo(k.cx - hw, bot); lineTo(k.cx + hw, bot); lineTo(k.cx + hw, top) }
        c.drawPath(path, glyph)
    }

    /** A tall key with stacked symbols (+ - * /), evenly spaced; each one is its own tap zone. */
    private fun drawParts(c: Canvas, k: Key, u: Float) {
        text.textSize = 62f * u
        val n = k.parts.size
        val size = text.textSize
        k.parts.forEachIndexed { i, s ->
            text.textSize = size
            val zone = k.y + k.height * i / n
            drawInside(c, face(s), k.cx, k.y + k.height * (i + 0.5f) / n + size * 0.35f, k.width * 0.88f, zone, zone + k.height / n)
        }
    }

    /** Which stacked symbol of a tall key a touch at height [y] lands on. */
    private fun partAt(k: Key, y: Float): String {
        val i = ((y - k.y) / k.height * k.parts.size).toInt().coerceIn(0, k.parts.size - 1)
        return k.parts[i]
    }

    /**
     * Key preview: one shape, a wide rounded bubble above the key joined to it by a smooth neck, so the pressed key
     * itself looks lifted up. It appears at once and covers the key.
     */
    private val bubble = android.graphics.Path()
    private fun drawPreview(c: Canvas, t: Touch): Boolean {
        val k = t.key
        val u = u
        val p = ((SystemClock.uptimeMillis() - t.t0) / 35f).coerceIn(0f, 1f)
        val kl = k.x; val kr = k.x + k.width; val kt = k.y; val kb = k.y + k.height
        val bw = k.width * 1.5f; val bh = k.height * 1.12f; val nh = k.height * 0.24f
        var bl = (k.cx - bw / 2).coerceIn(3f, width - 3f - bw)
        if (bl > kl) bl = kl
        if (bl + bw < kr) bl = kr - bw
        val br = bl + bw
        val yB = kt - nh; val bt = yB - bh
        val big = 28f * u; val rk = (if (theme.liquid) 22f else 15f) * u
        bubble.reset()
        bubble.moveTo(bl + big, bt)
        bubble.lineTo(br - big, bt); bubble.quadTo(br, bt, br, bt + big)
        bubble.lineTo(br, yB)
        bubble.cubicTo(br, yB + nh * 0.85f, kr, kt - nh * 0.15f, kr, kt + nh * 0.45f)
        bubble.lineTo(kr, kb - rk); bubble.quadTo(kr, kb, kr - rk, kb)
        bubble.lineTo(kl + rk, kb); bubble.quadTo(kl, kb, kl, kb - rk)
        bubble.lineTo(kl, kt + nh * 0.45f)
        bubble.cubicTo(kl, kt - nh * 0.15f, bl, yB + nh * 0.85f, bl, yB)
        bubble.lineTo(bl, bt + big); bubble.quadTo(bl, bt, bl + big, bt)
        bubble.close()
        if (p < 1f) c.saveLayerAlpha(null, (255 * p).toInt())
        keyPaint.color = 0x30000000
        c.save(); c.translate(0f, 3f * u); c.drawPath(bubble, keyPaint); c.restore()
        keyPaint.color = theme.pop; c.drawPath(bubble, keyPaint)
        text.color = theme.fg; text.textSize = bh * 0.64f
        val label = if (k.big) k.label else k.out.let { if (shiftState > 0) it.uppercase() else it }
        drawInside(c, face(label), (bl + br) / 2, bt + bh / 2 + text.textSize * 0.34f, bw * 0.86f, bt + bh * 0.06f, yB)
        if (p < 1f) c.restore()
        return p < 1f
    }

    // Long-press pop-ups (accents, digit fractions, alef forms…): a lightly frosted panel that drops out of the finger.
    private val popFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val popRim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val popRect = RectF()

    /** Damped spring from 0 to 1 with one small overshoot: the settle of a water drop. */
    private fun spring(x: Float): Float =
        if (x <= 0f) 0f else if (x >= 1f) 1f else (1.0 - Math.exp(-7.0 * x) * Math.cos(11.0 * x)).toFloat()

    private fun mixColor(a: Int, b: Int, t: Float): Int {
        fun ch(s: Int) = ((a shr s and 0xFF) * (1 - t) + (b shr s and 0xFF) * t).toInt()
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** Returns true while it is still animating. */
    private fun drawPopup(c: Canvas, t: Touch, p: List<String>): Boolean {
        val u = u
        val a = ((SystemClock.uptimeMillis() - t.popT0) / POP_MS).coerceIn(0f, 1f)
        val w = t.cellW * t.popCols; val h = t.cellH * t.popRows
        // it grows out of the spot that was pressed: a small round blob first, then the panel with a springy settle
        val sx = 0.14f + 0.86f * spring(a)
        val sy = 0.14f + 0.86f * spring(a * 1.1f - 0.05f)
        val round = min(w, h) / 2
        val rr = round + (18 * u - round) * (a * 2.4f).coerceIn(0f, 1f)
        val px = t.x0.coerceIn(t.popX, t.popX + w); val py = t.y0
        c.save(); c.scale(sx, sy, px, py)
        val fade = (a * 5f).coerceIn(0f, 1f)
        if (fade < 1f) c.saveLayerAlpha(null, (255 * fade).toInt())
        rect.set(t.popX, t.popY, t.popX + w, t.popY + h)
        // soft shadow, then the glass: the panel colour slightly see-through, brighter at the top, with a light rim
        keyPaint.color = if (theme.dark) 0x55000000 else 0x30000000
        c.drawRoundRect(RectF(rect.left, rect.top + 4 * u, rect.right, rect.bottom + 5 * u), rr, rr, keyPaint)
        val body = theme.pop and 0xFFFFFF
        val sheen = mixColor(theme.pop or 0xFF000000.toInt(), 0xFFFFFFFF.toInt(), if (theme.dark) 0.14f else 0.0f) and 0xFFFFFF
        popFill.shader = android.graphics.LinearGradient(0f, rect.top, 0f, rect.bottom,
            intArrayOf((0xEE shl 24) or sheen, (0xD6 shl 24) or body), null, android.graphics.Shader.TileMode.CLAMP)
        c.drawRoundRect(rect, rr, rr, popFill)
        popRim.strokeWidth = max(1.5f, 2f * u)
        popRim.shader = android.graphics.LinearGradient(0f, rect.top, 0f, rect.bottom,
            if (theme.dark) 0x66FFFFFF else 0xE6FFFFFF.toInt(), if (theme.dark) 0x14FFFFFF else 0x22000000, android.graphics.Shader.TileMode.CLAMP)
        val inset = popRim.strokeWidth / 2
        popRect.set(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset)
        c.drawRoundRect(popRect, max(0f, rr - inset), max(0f, rr - inset), popRim)
        text.textSize = t.cellH * 0.48f
        p.forEachIndexed { i, s ->
            val x = t.popX + (i % t.popCols) * t.cellW; val y = t.popY + (i / t.popCols) * t.cellH
            if (s.isEmpty()) return@forEachIndexed
            if (i == t.sel) {
                keyPaint.color = theme.acc
                c.drawRoundRect(RectF(x + 2 * u, y + 2 * u, x + t.cellW - 2 * u, y + t.cellH - 2 * u), 16 * u, 16 * u, keyPaint)
                text.color = theme.onAcc
            } else text.color = theme.fg
            // a lone Arabic diacritic is drawn on a tatweel so it is visible; the key still types only the mark
            val shown = if (s.length == 1 && s[0] in 'ً'..'ْ') "ـ$s" else face(s)
            val size = text.textSize
            drawInside(c, shown, x + t.cellW / 2, y + t.cellH / 2 + t.cellH * 0.17f, t.cellW * 0.86f, y + t.cellH * 0.06f, y + t.cellH * 0.94f)
            text.textSize = size
        }
        if (fade < 1f) c.restore()
        c.restore()
        return a < 1f
    }

    private fun keyAt(x: Float, y: Float): Key? {
        val u = v
        // Tall keys cover several rows, so they are hit-tested by their own rectangle first.
        for (r in rows) for (k in r.keys) if (k.span > 1) {
            val gx = Layouts.GAP * (width / Layouts.U_W) / 2
            if (x >= k.x - gx && x < k.x + k.width + gx && y < k.y + k.height + Layouts.ROW_GAP * u / 2) return k
        }
        var best: Key? = null
        for ((ri, r) in rows.withIndex()) {
            val k0 = r.keys.firstOrNull() ?: continue
            val top = if (ri == 0) -1e9f else k0.y - Layouts.ROW_GAP * u / 2
            // the row's own height, not its first key's: in the number pad that key is the tall + - * / one
            val bot = if (ri == rows.size - 1) 1e9f else k0.y + r.h * u + Layouts.ROW_GAP * u / 2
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
                    t.long = Runnable { if (t.swipeDir == 0) { t.cursor = true; t.lastX = t.x0; t.lastY = t.y0; listener.onCursorMode(true); longPressBuzz(); invalidate() } }
                    h.postDelayed(t.long!!, 350)
                }
                if (k.type == KT.BACK) {
                    // Hold: delete letters, speeding up to whole words.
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
                        val s = cellAt(t, x, e.getY(i))
                        if (s != t.sel && p[s].isNotEmpty()) { t.sel = s; invalidate() }
                    }
                    // Backspace: slide left to select words (released → deleted).
                    if (t.key.type == KT.BACK && !t.selecting && t.x0 - x > 40f * u) {
                        t.selecting = true; t.long?.let { h.removeCallbacks(it) }
                        longPressBuzz()
                    }
                    if (t.selecting) {
                        val n = ((t.x0 - x - 20f * u) / (55f * u)).toInt().coerceAtLeast(0) + if (t.x0 - x > 40f * u) 1 else 0
                        if (n != t.selWords) { t.selWords = n; listener.onBackSelect(n) }
                    } else if (t.cursor) {
                        val step = 34f * u
                        while (x - t.lastX > step) { listener.onCursorMove(1); t.lastX += step }
                        while (t.lastX - x > step) { listener.onCursorMove(-1); t.lastX -= step }
                        // like a trackpad: up and down move between lines too
                        val y = e.getY(i); val stepY = (Layouts.ROW_H + Layouts.ROW_GAP) * v * 0.6f
                        while (y - t.lastY > stepY) { listener.onCursorMoveV(1); t.lastY += stepY }
                        while (t.lastY - y > stepY) { listener.onCursorMoveV(-1); t.lastY -= stepY }
                    } else if (t.key.type == KT.SPACE) {
                        if (abs(x - t.x0) > width * 0.12f) {
                            t.swipeDir = if (x > t.x0) 1 else -1; t.swiped = true
                            t.long?.let { h.removeCallbacks(it) }
                        } else if (abs(x - t.x0) < width * 0.08f) t.swipeDir = 0   // back where it started: the swipe is called off
                        if (t.swiped) moveSwipe(t, x)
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
        if (t.cursor) listener.onCursorMode(false)
        if (cancel || t.repeating || t.cursor) return
        val p = t.popup
        when {
            p != null -> if (p[t.sel].isNotEmpty()) listener.onKey(t.key, p[t.sel])
            t.key.type == KT.SPACE && t.swiped -> if (t.swipeDir != 0) listener.onSpaceSwipe(t.swipeDir)
            t.key.parts.isNotEmpty() -> listener.onKey(t.key, partAt(t.key, t.y0))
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

    /** The popup cell under (x, y); below or beside the popup it is the nearest cell, so a finger on the key is under its bottom row. */
    private fun cellAt(t: Touch, x: Float, y: Float): Int {
        val col = ((x - t.popX) / t.cellW).toInt().coerceIn(0, t.popCols - 1)
        val row = ((y - t.popY) / t.cellH).toInt().coerceIn(0, t.popRows - 1)
        return row * t.popCols + col
    }

    /**
     * While space is swiped: the language it will switch to, in the same glass panel as the long-press pop-ups, above the
     * finger and following it. Highlighted while lifting the finger switches; plain when it was brought back.
     */
    private fun moveSwipe(t: Touch, x: Float) {
        val name = listener.swipeLabel(if (t.swipeDir != 0) t.swipeDir else if (x >= t.x0) 1 else -1) ?: return
        val k = t.key
        t.cellH = min(k.height, Layouts.ROW_H * v)
        text.textSize = t.cellH * 0.48f
        t.cellW = min(text.measureText(name) / 0.86f + 56f * u, width - 4f)
        t.popX = (x - t.cellW / 2).coerceIn(2f, max(2f, width - 2f - t.cellW)); t.popY = k.y - t.cellH - k.height * 0.12f
        t.sel = if (t.swipeDir != 0) 0 else -1
        if (t.swipe == null) { t.popT0 = SystemClock.uptimeMillis(); longPressBuzz() }
        if (t.swipe?.first() != name) t.swipe = listOf(name)
        invalidate()
    }

    private fun openPopup(t: Touch) {
        if (!touches.containsValue(t)) return
        val k = t.key
        val items = k.alts
        val cols = if (k.altCols > 0) k.altCols else items.size
        val rowsN = (items.size + cols - 1) / cols
        // never wider than the keyboard: the number pad's wide keys with many choices (1 and its fractions) used to run off the edge
        t.cellW = min(max(k.width, 76f * u), (width - 4f) / cols); t.cellH = min(k.height, Layouts.ROW_H * v)
        val total = t.cellW * cols
        var left = k.x
        val rightAligned = left + total > width - 2
        if (rightAligned) left = k.x + k.width - total
        t.popX = max(2f, left); t.popY = k.y - t.cellH * rowsN - k.height * 0.12f
        t.popCols = cols; t.popRows = rowsN
        // The first alternative (the usual pick) sits right by the finger: bottom row, on the key's side; the rest spread
        // outwards and then upwards.
        val cells = Array(rowsN * cols) { "" }
        var n = 0
        for (r in rowsN - 1 downTo 0) {
            val order = if (rightAligned) (cols - 1 downTo 0) else (0 until cols)
            for (c in order) if (n < items.size) cells[r * cols + c] = items[n++]
        }
        t.popup = cells.toList()
        t.sel = cellAt(t, t.x0, t.y0).let { if (cells[it].isEmpty()) cells.indexOfFirst { s -> s.isNotEmpty() } else it }
        t.popT0 = SystemClock.uptimeMillis()
        longPressBuzz()
        invalidate()
    }
}
