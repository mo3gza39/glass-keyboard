package com.glass.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View

/** Toolbar (110u) and suggestion strip (104u), in the keyboard's width units (see Layouts). */
@SuppressLint("ViewConstructor")
class BarView(ctx: Context, private val cb: Callback) : View(ctx) {
    interface Callback {
        fun onTool(id: String)
        fun onSuggestion(index: Int, word: String)
        fun onUndoCorrection()
        fun onToggleSuggestions()
        fun onClipOffer()
        /** A suggestion was held down: ask whether to remove it from the suggestions. */
        fun onSuggestionLong(index: Int, word: String)
        /** The answer to that question: [remove] true = never suggest [word] again. */
        fun onRemoveSuggestion(word: String, remove: Boolean)
        /** The new screenshot in the strip: "send", "edit" or "dismiss". */
        fun onShot(action: String)
    }

    companion object {
        const val TOOL_H = 110f
        const val SUGG_H = 104f
    }

    var theme: KbTheme = KbTheme.LIGHT; set(v) { field = v; invalidate() }
    var tools: List<Tool> = Tools.DEFAULT.mapNotNull { Tools.get(it) } + Tools.MORE; set(v) { field = v; invalidate() }
    var activeIds: Set<String> = emptySet(); set(v) { field = v; invalidate() }
    var suggestions: List<String> = emptyList()
        set(v) { if (v != field) { prevSugg = field; sT0 = SystemClock.uptimeMillis() }; field = v; invalidate() }
    // Suggestions change by a short crossfade (old slides up and fades, new rises in) instead of swapping.
    private var prevSugg: List<String> = emptyList()
    private var sT0 = 0L
    // Tool highlight: the accent pill fades in and out when a tool turns on or off.
    private val toolGlow = HashMap<String, Float>()
    private var toolT = 0L
    var undoWord: String? = null
        set(v) {
            if (v != null && v != field) popIn()
            field = v; invalidate()
        }
    /** After an auto-correction: the words closest to what you typed, offered beside it (empty: only the ↶ pill). */
    var undoAlts: List<String> = emptyList(); set(v) { if (v != field) { field = v; invalidate() } }
    /** The undo of a deleted text: always in the right slot, in every language. */
    var undoRight = false; set(v) { if (v != field) { field = v; invalidate() } }
    /** A one-time explanation that takes the strip for a moment (then the suggestions come back). */
    var tip: String? = null; set(v) { if (v != field) { if (v != null) popIn(); field = v; invalidate() } }
    /** The tool the tip is about: a glowing ring pulses around it while the tip shows. */
    var ringTool: String? = null; set(v) { if (v != field) { field = v; ringT0 = SystemClock.uptimeMillis(); invalidate() } }
    private var ringT0 = 0L
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    /**
     * A held-down suggestion: the strip asks "Remove «word» from the suggestions?" with Remove and ✕ (like SwiftKey),
     * until it is answered or you type on.
     */
    var removeAsk: String? = null; set(v) { if (v != field) { if (v != null) popIn(); field = v; invalidate() } }
    private val askYes = RectF(); private val askNo = RectF()
    /** The slot space will write (the auto-correction), marked so you see it before you press space; -1 for none. */
    var autoSlot = -1; set(v) { if (v != field) { field = v; invalidate() } }
    private var pop = 1f
    private var popAnim: android.animation.ValueAnimator? = null

    /** The undo pill grows in with a small overshoot when a word gets auto-corrected. */
    private fun popIn() {
        popAnim?.cancel()
        popAnim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 260; interpolator = android.view.animation.OvershootInterpolator(2.2f)
            addUpdateListener { pop = it.animatedValue as Float; invalidate() }
            start()
        }
    }
    var showSuggestions = true; set(v) { field = v; requestLayout(); invalidate() }
    /** Typing a right-to-left language: the arrows of the cursor tools point the other way. */
    var rtlText = false; set(v) { if (v != field) { field = v; invalidate() } }
    /** Space-bar trackpad on: the strip says how it works instead of showing suggestions. */
    var cursorHint = false; set(v) { if (v != field) { field = v; invalidate() } }
    /** The emoji and clipboard panels take the suggestion strip's place: only the toolbar is left. */
    var stripHidden = false; set(v) { if (v != field) { field = v; requestLayout(); invalidate() } }
    private val stripShown get() = showSuggestions && !stripHidden

    /** Height in pixels the suggestion strip takes on a keyboard [w] wide (0 when it is switched off). */
    fun stripHeightFor(w: Int): Int {
        if (!showSuggestions) return 0
        val v = vScale(context, w)
        return (v * (TOOL_H + SUGG_H)).toInt() - (v * TOOL_H).toInt()
    }
    var emojiFace: Typeface? = null
    /** Text copied a moment ago, offered in the suggestion strip until you type or paste it. */
    var clipOffer: String? = null
        set(v) { if (v != null && v != field) popIn(); field = v; invalidate() }
    /** A new screenshot is offered in the strip (its picture, Send, Edit and ✕) until it is sent or dismissed. */
    var shot = false; set(v) { if (v != field) { if (v) popIn(); field = v; invalidate() } }
    var shotThumb: android.graphics.Bitmap? = null; set(v) { field = v; invalidate() }
    private val shotPic = RectF(); private val shotSend = RectF(); private val shotEdit = RectF(); private val shotNo = RectF()
    private val shotPath = android.graphics.Path()
    /** Incognito: only 2 suggestions, and the last slot is always the "تخفي" reminder (tap to turn it off). */
    var incognito: Boolean = false; set(v) { field = v; invalidate() }
    private val glassesIcon by lazy { context.getDrawable(R.drawable.ic_incognito)!!.mutate() }

    // `u` (height-scaled) sizes the bar's own height, following the keyboard-height setting.
    // `hu` (fixed, horizontal) sizes everything else (icons, text, radii, margins) so nothing
    // outgrows the screen width or looks tiny/huge as the height setting changes.
    private val u get() = vScale(context, width)
    private val hu get() = width / Layouts.U_W
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val bold get() = Fonts.key(context, bar = true)
    private val icons = HashMap<Int, Drawable>()
    private val r = RectF()
    private var downX = 0f; private var downY = 0f
    private var swiped = false

    /**
     * The hide button: after a while without typing it slides into the toolbar from the right (the tools move left to make
     * room, none gets smaller), and slides out again a moment after you touch the keyboard.
     */
    var hideShown = false
        set(v) {
            if (v == field) return
            field = v
            hideAnim?.cancel()
            hideAnim = android.animation.ValueAnimator.ofFloat(hideA, if (v) 1f else 0f).apply {
                duration = if (v) 320 else 220; interpolator = android.view.animation.DecelerateInterpolator(1.6f)
                addUpdateListener { hideA = it.animatedValue as Float; invalidate() }
                start()
            }
        }
    /** The first few times it comes, it glows so you notice it. */
    var hideGlow = false; set(v) { if (v != field) { field = v; ringT0 = SystemClock.uptimeMillis(); invalidate() } }
    private var hideA = 0f
    private var hideAnim: android.animation.ValueAnimator? = null
    /** Once: the toolbar is outlined, its buttons dimmed, and an arrow shows it can be swiped down to hide the keyboard. */
    var swipeTeach = false; set(v) { if (v != field) { field = v; teachT0 = SystemClock.uptimeMillis(); invalidate() } }
    private var teachT0 = 0L
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val iconPath = android.graphics.Path()
    /** How wide one toolbar button is (the hide button takes a share while it slides in). */
    private fun toolSlot() = width / (tools.size + hideA)

    /** A small keyboard with an arrow under it, drawn in lines like the other icons. */
    private fun drawHideIcon(c: Canvas, cx: Float, cy: Float, sz: Float, color: Int) {
        stroke.color = color; stroke.strokeWidth = maxOf(2f, sz * 0.075f)
        val w = sz * 0.86f; val h = sz * 0.5f; val top = cy - sz * 0.36f
        r.set(cx - w / 2, top, cx + w / 2, top + h)
        c.drawRoundRect(r, h * 0.22f, h * 0.22f, stroke)
        // two rows of keys as short dashes, and the space bar
        val dot = stroke.strokeWidth * 0.5f
        p.color = color
        for (row in 0..1) for (k in 0..3) c.drawCircle(cx - w * 0.3f + k * w * 0.2f, top + h * (0.3f + row * 0.22f), dot, p)
        c.drawLine(cx - w * 0.2f, top + h * 0.76f, cx + w * 0.2f, top + h * 0.76f, stroke)
        // the arrow pointing down
        val ay = top + h + sz * 0.16f; val aw = sz * 0.2f
        iconPath.reset(); iconPath.moveTo(cx - aw, ay); iconPath.lineTo(cx, ay + aw * 0.75f); iconPath.lineTo(cx + aw, ay)
        c.drawPath(iconPath, stroke)
    }

    // Long press on a toolbar button: its name shows in a small bubble above it for a second, and the tap is not run.
    private var labelShown = false
    private var labelPopup: android.widget.PopupWindow? = null
    private val slop = android.view.ViewConfiguration.get(ctx).scaledTouchSlop
    private val showLabel = Runnable {
        val u = u
        val i = (downX / toolSlot()).toInt()
        val tool = tools.getOrNull(i) ?: return@Runnable
        labelShown = true
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        val tv = android.widget.TextView(context).apply {
            text = context.getString(tool.label); textSize = 13f; setTextColor(theme.fg); typeface = bold
            val px = (12 * resources.displayMetrics.density).toInt(); setPadding(px, px / 2, px, px / 2)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(theme.pop or 0xFF000000.toInt()); cornerRadius = 14 * resources.displayMetrics.density
                setStroke(1, theme.line)
            }
            elevation = 6 * resources.displayMetrics.density
        }
        tv.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED)
        val slot = width / tools.size.toFloat()
        val at = IntArray(2); getLocationInWindow(at)
        val x = (at[0] + slot * i + slot / 2 - tv.measuredWidth / 2f).toInt().coerceIn(at[0] + 4, at[0] + width - tv.measuredWidth - 4)
        // above the button, over the app: the bubble is its own small window, so it may sit outside the keyboard's window
        val y = (at[1] + 6 * u - tv.measuredHeight - 8 * resources.displayMetrics.density).toInt()
        labelPopup?.dismiss()
        labelPopup = android.widget.PopupWindow(tv, tv.measuredWidth, tv.measuredHeight).apply {
            isTouchable = false; isClippingEnabled = false
            runCatching { showAtLocation(this@BarView, android.view.Gravity.NO_GRAVITY, x, y) }
        }
        postDelayed(hideLabel, 1000)
    }
    private val hideLabel = Runnable { labelPopup?.dismiss(); labelPopup = null }

    /** Long press on a suggestion: the slot under the finger is offered for removal (not emoji, not the undo or clipboard pill). */
    private val holdSuggestion = Runnable {
        val hu = hu
        val area0 = 24f * hu; val sw = (width - area0 * 2) / 3f
        val i = ((downX - area0) / sw).toInt()
        if (incognito && i == 2) return@Runnable
        val w = suggestions.getOrNull(i)?.takeIf { it.isNotBlank() } ?: return@Runnable
        labelShown = true
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        cb.onSuggestionLong(i, w)
    }

    override fun onDetachedFromWindow() { removeCallbacks(holdSuggestion); removeCallbacks(showLabel); removeCallbacks(hideLabel); hideLabel.run(); super.onDetachedFromWindow() }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec)
        val units = TOOL_H + if (stripShown) SUGG_H else 0f
        setMeasuredDimension(w, (vScale(context, w) * units).toInt())
    }

    private fun icon(id: Int) = icons.getOrPut(id) { context.getDrawable(id)!!.mutate() }

    override fun onDraw(c: Canvas) {
        val u = u; val hu = hu
        p.color = theme.bar
        if (theme.liquid) {
            // floating capsule toolbar
            r.set(18f * hu, 12f * u, width - 18f * hu, TOOL_H * u - 8f * u)
            c.drawRoundRect(r, r.height() / 2, r.height() / 2, p)
        } else c.drawRect(0f, 0f, width.toFloat(), TOOL_H * u, p)
        val n = tools.size
        val sc = (u / hu).coerceIn(0.7f, 1.4f)   // how much taller than the base the keyboard is set
        val slot = toolSlot(); val sz = minOf(58f * hu * sc, width / (n + 1f) * 0.62f)   // the same size with or without the hide button
        val now = SystemClock.uptimeMillis()
        val dt = if (toolT == 0L) 16L else (now - toolT).coerceIn(1L, 50L); toolT = now
        var toolMoving = false
        val onFg = theme.onAcc
        for (i in 0 until n) {
            val cx = slot * i + slot / 2; val cy = TOOL_H * u / 2
            val id = tools[i].id
            val target = if (id in activeIds) 1f else 0f
            var g = toolGlow[id] ?: target
            if (g != target) { g = if (target > g) minOf(target, g + dt / 140f) else maxOf(target, g - dt / 180f); toolMoving = toolMoving || g != target }
            toolGlow[id] = g
            if (g > 0f) {
                p.color = fadeAlpha(theme.acc, g)
                r.set(cx - 50 * hu, cy - 42 * hu, cx + 50 * hu, cy + 42 * hu)
                c.drawRoundRect(r, 20 * hu, 20 * hu, p)
            }
            val d = icon(tools[i].icon)
            d.setTint(if (swipeTeach) fadeAlpha(theme.hint, 0.45f) else mix(theme.fg, onFg, g))
            d.setBounds((cx - sz / 2).toInt(), (cy - sz / 2).toInt(), (cx + sz / 2).toInt(), (cy + sz / 2).toInt())
            if (rtlText && id in Tools.DIRECTIONAL) { c.save(); c.scale(-1f, 1f, cx, cy); d.draw(c); c.restore() } else d.draw(c)
        }
        if (hideA > 0f) {
            val cx = slot * n + slot / 2; val cy = TOOL_H * u / 2
            if (hideGlow) drawRing(c, cx, cy, sz * 0.66f, hu)
            drawHideIcon(c, cx, cy, sz, fadeAlpha(theme.fg, hideA))
        }
        if (swipeTeach) drawSwipeTeach(c, u, hu)
        ringTool?.let { id ->
            val i = tools.indexOfFirst { it.id == id }
            if (i >= 0) {
                val cx = slot * i + slot / 2; val cy = TOOL_H * u / 2
                drawRing(c, cx, cy, sz * 0.78f, hu)
            }
        }
        if (toolMoving) postInvalidateOnAnimation() else if (toolGlow.values.none { it > 0f && it < 1f }) toolT = 0L
        if (!stripShown) return
        val top = TOOL_H * u
        val bandH = SUGG_H * u
        val pad = minOf(14f * hu, bandH * 0.22f)

        if (cursorHint) { drawCursorHint(c, top + bandH / 2, hu); return }
        removeAsk?.let { drawRemoveAsk(c, it, top, bandH, pad); return }
        tip?.let { drawTip(c, it, top, bandH, pad); return }
        val undo = undoWord
        if (undo != null && !incognito && undoAlts.isNotEmpty()) { drawCorrection(c, undo, top, bandH, pad); return }
        if (undo != null && !incognito) {
            tp.typeface = bold; tp.textSize = 40f * hu; tp.color = theme.fg
            val label = "↶  $undo"
            val tw = tp.measureText(label) + 80 * hu
            r.set(width / 2f - tw / 2, top + pad, width / 2f + tw / 2, top + bandH - pad)
            c.saveLayerAlpha(null, (255 * pop.coerceIn(0f, 1f)).toInt())
            val sc = 0.6f + 0.4f * pop; c.scale(sc, sc, r.centerX(), r.centerY())
            p.color = theme.pill(); c.drawRoundRect(r, r.height() / 2, r.height() / 2, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = 2.5f * hu; p.color = theme.hint; c.drawRoundRect(r, r.height() / 2, r.height() / 2, p); p.style = Paint.Style.FILL
            c.drawText(label, width / 2f, r.centerY() + 14 * hu, tp)
            c.restore()
            return
        }
        if (theme.glass && theme.dark) tp.setShadowLayer(4f * hu, 0f, 1.5f * hu, 0x55000000) else tp.clearShadowLayer()
        if (incognito) { drawIncognitoStrip(c, top, bandH, hu); return }
        val offer = clipOffer
        if (offer != null) {
            val left = 24f * hu; val right = width - 24f * hu
            r.set(left, top + pad, right, top + bandH - pad)
            c.saveLayerAlpha(null, (255 * pop.coerceIn(0f, 1f)).toInt())
            p.color = theme.pill(); c.drawRoundRect(r, r.height() / 2, r.height() / 2, p)
            val ic = icon(R.drawable.ic_clipboard); ic.setTint(theme.fg)
            val isz = 44f * hu; val ix = r.right - 30f * hu - isz
            ic.setBounds(ix.toInt(), (r.centerY() - isz / 2).toInt(), (ix + isz).toInt(), (r.centerY() + isz / 2).toInt()); ic.draw(c)
            tp.typeface = bold; tp.textSize = 38f * hu; tp.color = theme.fg; tp.textAlign = Paint.Align.RIGHT
            // only the start of a long copied text is ever measured: fitting it letter by letter froze the keyboard on big texts
            var label = offer.take(240).replace('\n', ' ').trim()
            val maxW = ix - r.left - 50f * hu
            if (offer.length > 240 || tp.measureText(label) > maxW) label = fitEnd(label, maxW)
            c.drawText(label, ix - 20f * hu, r.centerY() + 13 * hu, tp)
            tp.textAlign = Paint.Align.CENTER
            c.restore()
            return
        }
        if (shot) { drawShot(c, top, bandH, pad); return }
        val area0 = 24f * hu; val sw = (width - area0 * 2) / 3f
        val cy = top + bandH / 2
        // faint dividers between the three suggestions
        p.color = theme.hint; p.alpha = 70; p.strokeWidth = maxOf(1f, 2f * hu)
        val dTop = top + bandH * 0.3f; val dBot = top + bandH * 0.7f
        for (i in 1..2) { val x = area0 + sw * i; c.drawLine(x, dTop, x, dBot, p) }
        p.alpha = 255
        tp.typeface = bold
        drawSlots(c, 3, area0, sw, cy, hu * sc)
    }

    /** A soft halo that breathes, and a ring that grows out of it and fades, around ([cx], [cy]). */
    private fun drawRing(c: Canvas, cx: Float, cy: Float, rad: Float, hu: Float) {
        val t = ((SystemClock.uptimeMillis() - ringT0) % 1400L) / 1400f
        p.color = fadeAlpha(theme.acc, 0.16f + 0.10f * kotlin.math.sin(t * 2 * Math.PI).toFloat()); c.drawCircle(cx, cy, rad, p)
        ring.color = theme.acc; ring.strokeWidth = 3.5f * hu; c.drawCircle(cx, cy, rad, ring)
        ring.color = fadeAlpha(theme.acc, 1f - t); ring.strokeWidth = 3f * hu * (1f - t) + 1f; c.drawCircle(cx, cy, rad * (1f + 0.35f * t), ring)
        postInvalidateOnAnimation()
    }

    /** The toolbar outlined in the accent colour (pulsing), its buttons dimmed, and an arrow sliding down through the middle. */
    private fun drawSwipeTeach(c: Canvas, u: Float, hu: Float) {
        val t = ((SystemClock.uptimeMillis() - teachT0) % 1300L) / 1300f
        val h = TOOL_H * u
        val inset = 6f * hu
        r.set(inset, inset, width - inset, h - inset)
        p.color = fadeAlpha(theme.acc, 0.10f + 0.06f * kotlin.math.sin(t * 2 * Math.PI).toFloat()); c.drawRoundRect(r, r.height() / 2, r.height() / 2, p)
        ring.color = theme.acc; ring.strokeWidth = 3f * hu; c.drawRoundRect(r, r.height() / 2, r.height() / 2, ring)
        // in the middle, over the button there, a round badge with an arrow that moves down and fades, again and again
        val cx = width / 2f
        p.color = theme.bar or 0xFF000000.toInt(); c.drawCircle(cx, h / 2, h * 0.36f, p)
        p.color = fadeAlpha(theme.acc, 0.22f); c.drawCircle(cx, h / 2, h * 0.36f, p)
        val y = h * (0.36f + 0.2f * t); val aw = h * 0.11f
        stroke.color = fadeAlpha(theme.acc, 1f - t * 0.8f); stroke.strokeWidth = 5f * hu
        c.drawLine(cx, y - aw * 1.1f, cx, y + aw * 0.9f, stroke)
        iconPath.reset(); iconPath.moveTo(cx - aw * 0.7f, y + aw * 0.2f); iconPath.lineTo(cx, y + aw * 0.95f); iconPath.lineTo(cx + aw * 0.7f, y + aw * 0.2f)
        c.drawPath(iconPath, stroke)
        postInvalidateOnAnimation()
    }

    /** The slot of what you typed after a correction: the first one you read (right in right-to-left, else left). */
    private val corrRtl get() = layoutDirection == LAYOUT_DIRECTION_RTL || rtlText
    private val undoSlot get() = if (corrRtl || undoRight) 2 else 0
    /** The slots of the two words offered beside it, the closer one next to it. */
    private val altSlots get() = if (corrRtl || undoRight) listOf(1, 0) else listOf(1, 2)

    /** After a correction: "↶ what you typed" in the first slot, the two closest words in the others. */
    private fun drawCorrection(c: Canvas, typed: String, top: Float, bandH: Float, pad: Float) {
        val hu = hu
        val area0 = 24f * hu; val sw = (width - area0 * 2) / 3f
        val cy = top + bandH / 2
        p.color = theme.hint; p.alpha = 70; p.strokeWidth = maxOf(1f, 2f * hu)
        val dTop = top + bandH * 0.3f; val dBot = top + bandH * 0.7f
        for (i in 1..2) { val x = area0 + sw * i; c.drawLine(x, dTop, x, dBot, p) }
        p.alpha = 255
        // the pill with what you typed
        tp.clearShadowLayer(); tp.typeface = bold; tp.textSize = 40f * hu; tp.color = theme.fg
        val x0 = area0 + sw * undoSlot
        r.set(x0 + 10f * hu, top + pad, x0 + sw - 10f * hu, top + bandH - pad)
        val maxW = r.width() - 40f * hu
        var label = "↶ $typed"
        if (tp.measureText(label) > maxW) label = "↶ " + fitEnd(typed, maxW - tp.measureText("↶ "))
        c.saveLayerAlpha(null, (255 * pop.coerceIn(0f, 1f)).toInt())
        val sc = 0.6f + 0.4f * pop; c.scale(sc, sc, r.centerX(), r.centerY())
        p.color = theme.pill(); c.drawRoundRect(r, r.height() / 2, r.height() / 2, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 2.5f * hu; p.color = theme.hint; c.drawRoundRect(r, r.height() / 2, r.height() / 2, p); p.style = Paint.Style.FILL
        c.drawText(label, r.centerX(), r.centerY() + 14 * hu, tp)
        c.restore()
        undoAlts.forEachIndexed { j, w -> altSlots.getOrNull(j)?.let { drawSlot(c, w, it, area0, sw, cy, hu * sc0(), 1f, 0f) } }
    }
    private fun sc0() = (u / hu).coerceIn(0.7f, 1.4f)

    /** A one-time explanation across the strip, with a small accent dot in front. */
    private fun drawTip(c: Canvas, text: String, top: Float, bandH: Float, pad: Float) {
        val hu = hu
        tp.clearShadowLayer(); tp.typeface = bold; tp.textSize = 34f * hu
        val maxW = width - 120f * hu
        val label = if (tp.measureText(text) <= maxW) text else fitEnd(text, maxW)
        val tw = tp.measureText(label)
        c.saveLayerAlpha(null, (255 * pop.coerceIn(0f, 1f)).toInt())
        r.set(width / 2f - tw / 2 - 40f * hu, top + pad, width / 2f + tw / 2 + 40f * hu, top + bandH - pad)
        p.color = fadeAlpha(theme.acc, 0.16f); c.drawRoundRect(r, r.height() / 2, r.height() / 2, p)
        tp.color = if (theme.glass && theme.dark) theme.fg else theme.acc
        c.drawText(label, width / 2f, r.centerY() + 12 * hu, tp)
        c.restore()
    }

    /** "Remove «word» from the suggestions?" with Remove (accent) and ✕ pills, mirrored for right-to-left. */
    private fun drawRemoveAsk(c: Canvas, word: String, top: Float, bandH: Float, pad: Float) {
        val hu = hu
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        tp.clearShadowLayer(); tp.typeface = bold
        val h = bandH - pad * 2
        // the two buttons at the end of the line (left in right-to-left)
        tp.textSize = 36f * hu
        val yesLabel = context.getString(R.string.remove_suggestion_yes)
        val yesW = tp.measureText(yesLabel) + 64f * hu; val noW = h * 1.15f
        val edge = 24f * hu; val gap = 14f * hu
        if (!rtl) { askNo.set(width - edge - noW, top + pad, width - edge, top + pad + h); askYes.set(askNo.left - gap - yesW, askNo.top, askNo.left - gap, askNo.bottom) }
        else { askNo.set(edge, top + pad, edge + noW, top + pad + h); askYes.set(askNo.right + gap, askNo.top, askNo.right + gap + yesW, askNo.bottom) }
        c.saveLayerAlpha(null, (255 * pop.coerceIn(0f, 1f)).toInt())
        p.color = theme.acc; c.drawRoundRect(askYes, h / 2, h / 2, p)
        tp.color = theme.onAcc
        c.drawText(yesLabel, askYes.centerX(), askYes.centerY() + 12 * hu, tp)
        p.color = theme.pill(); c.drawRoundRect(askNo, h / 2, h / 2, p)
        tp.color = theme.fg; tp.textSize = 40f * hu
        c.drawText("✕", askNo.centerX(), askNo.centerY() + 14 * hu, tp)
        // the question in the rest of the line
        tp.textSize = 36f * hu; tp.color = theme.fg
        val from = if (!rtl) edge else askYes.right + gap; val to = if (!rtl) askYes.left - gap else width - edge
        val q = context.getString(R.string.remove_suggestion_ask, word)
        val text = if (tp.measureText(q) <= to - from) q else fitEnd(q, to - from)
        c.drawText(text, (from + to) / 2, top + bandH / 2 + 12 * hu, tp)
        c.restore()
    }

    /** The screenshot: its picture and "Screenshot" on the left, Send (accent), Edit and ✕ on the right. */
    private fun drawShot(c: Canvas, top: Float, bandH: Float, pad: Float) {
        val hu = hu
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        tp.clearShadowLayer(); tp.typeface = bold
        val h = bandH - pad * 2; val y0 = top + pad
        val edge = 24f * hu; val gap = 14f * hu
        tp.textSize = 36f * hu
        val sendL = context.getString(R.string.shots_send); val editL = context.getString(R.string.shots_edit)
        val sendW = tp.measureText(sendL) + 64f * hu; val editW = tp.measureText(editL) + 56f * hu; val noW = h * 1.15f
        val picW = h * 0.62f
        // the picture always on the left, the buttons on the right; right-to-left they read Send, Edit, ✕ from the right edge
        fun at(rr: RectF, l: Float, w: Float) = rr.set(l, y0, l + w, y0 + h)
        at(shotPic, edge, picW)
        val order = if (rtl) listOf(shotSend to sendW, shotEdit to editW, shotNo to noW) else listOf(shotNo to noW, shotEdit to editW, shotSend to sendW)
        var x = width - edge
        for ((rr, w) in order) { at(rr, x - w, w); x -= w + gap }
        c.saveLayerAlpha(null, (255 * pop.coerceIn(0f, 1f)).toInt())
        c.translate(0f, (1f - pop) * bandH * 0.6f)   // it rises into the strip
        // the picture, cut to its top part (where a chat or a page starts), with rounded corners and a thin rim
        val rad = 10f * hu
        val bmp = shotThumb
        c.save()
        shotPath.reset(); shotPath.addRoundRect(shotPic, rad, rad, android.graphics.Path.Direction.CW); c.clipPath(shotPath)
        if (bmp != null && !bmp.isRecycled) {
            val sc = maxOf(shotPic.width() / bmp.width, shotPic.height() / bmp.height)
            val sw = shotPic.width() / sc; val sh = shotPic.height() / sc
            val sx = (bmp.width - sw) / 2
            c.drawBitmap(bmp, android.graphics.Rect(sx.toInt(), 0, (sx + sw).toInt(), sh.toInt().coerceAtMost(bmp.height)), shotPic, p)
        } else { p.color = theme.pill(); c.drawRect(shotPic, p) }
        c.restore()
        p.style = Paint.Style.STROKE; p.strokeWidth = 2f * hu; p.color = theme.hint; c.drawRoundRect(shotPic, rad, rad, p); p.style = Paint.Style.FILL
        // the buttons
        p.color = theme.acc; c.drawRoundRect(shotSend, h / 2, h / 2, p)
        tp.color = theme.onAcc
        c.drawText(sendL, shotSend.centerX(), shotSend.centerY() + 12 * hu, tp)
        p.color = theme.pill(); c.drawRoundRect(shotEdit, h / 2, h / 2, p)
        tp.color = theme.fg; c.drawText(editL, shotEdit.centerX(), shotEdit.centerY() + 12 * hu, tp)
        c.drawRoundRect(shotNo, h / 2, h / 2, p)
        tp.textSize = 40f * hu; c.drawText("✕", shotNo.centerX(), shotNo.centerY() + 14 * hu, tp)
        // "Screenshot" between the picture and the buttons, if it fits
        tp.textSize = 34f * hu; tp.color = theme.hint
        val from = shotPic.right + gap
        val to = minOf(shotSend.left, shotEdit.left, shotNo.left) - gap
        val label = context.getString(R.string.shots_label)
        if (to - from > 60f * hu) c.drawText(if (tp.measureText(label) <= to - from) label else fitEnd(label, to - from), (from + to) / 2, top + bandH / 2 + 12 * hu, tp)
        c.restore()
    }

    private val hintStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }

    /** "Drag finger to move cursor" with a four-way arrows sign, centred in the strip. */
    private fun drawCursorHint(c: Canvas, cy: Float, hu: Float) {
        tp.clearShadowLayer(); tp.typeface = bold; tp.textSize = 40f * hu; tp.color = theme.fg; tp.textAlign = Paint.Align.LEFT
        val label = context.getString(R.string.drag_finger_to_move_cursor)
        val tw = tp.measureText(label)
        val isz = 50f * hu; val gap = 22f * hu
        val x0 = (width - (isz + gap + tw)) / 2
        val ix = if (L.isRtl(context)) x0 + tw + gap + isz / 2 else x0 + isz / 2
        val tx = if (L.isRtl(context)) x0 else x0 + isz + gap
        hintStroke.color = theme.fg; hintStroke.strokeWidth = 4f * hu
        val r = isz / 2; val head = 7f * hu
        c.drawCircle(ix, cy, 6.5f * hu, hintStroke)
        for ((dx, dy) in listOf(1f to 0f, -1f to 0f, 0f to 1f, 0f to -1f)) {
            val ex = ix + dx * r; val ey = cy + dy * r
            c.drawLine(ix + dx * 13f * hu, cy + dy * 13f * hu, ex, ey, hintStroke)
            // arrow head: two short strokes back from the tip
            c.drawLine(ex, ey, ex - dx * head + dy * head, ey - dy * head + dx * head, hintStroke)
            c.drawLine(ex, ey, ex - dx * head - dy * head, ey - dy * head - dx * head, hintStroke)
        }
        c.drawText(label, tx, cy + 14f * hu, tp)
        tp.textAlign = Paint.Align.CENTER
    }

    private fun fadeAlpha(argb: Int, f: Float) = (((argb ushr 24) * f.coerceIn(0f, 1f)).toInt() shl 24) or (argb and 0xFFFFFF)

    private fun mix(a: Int, b: Int, t: Float): Int {
        fun ch(s: Int) = ((a shr s and 0xFF) * (1 - t) + (b shr s and 0xFF) * t).toInt()
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** [s] cut to the letters that fit in [maxW] with "…" after them (one measuring pass, not one per letter). */
    private fun fitEnd(s: String, maxW: Float): String {
        if (s.isEmpty()) return s
        var n = tp.breakText(s, true, (maxW - tp.measureText("…")).coerceAtLeast(0f), null)
        if (n > 0 && n < s.length && Character.isHighSurrogate(s[n - 1])) n--
        return s.substring(0, n).trimEnd() + "…"
    }

    private fun drawSlot(c: Canvas, s: String, i: Int, area0: Float, sw: Float, cy: Float, u: Float, a: Float, dy: Float) {
        if (s.isEmpty() || a <= 0f) return
        val cx = area0 + sw * i + sw / 2
        val emoji = s.codePointAt(0).let { Character.getType(it) == Character.OTHER_SYMBOL.toInt() || Character.isSurrogate(s[0]) }
        tp.typeface = if (emoji && emojiFace != null) emojiFace else bold
        tp.textSize = (if (emoji) 50f else 46f) * u
        tp.color = fadeAlpha(theme.fg, a)
        val label = if (tp.measureText(s) > sw - 20 * u) fitEnd(s, sw - 20 * u) else s
        if (i == autoSlot && !emoji) {
            // what space will write: a soft pill behind it, in the accent colour
            val tw = minOf(tp.measureText(label) + 44 * u, sw - 8 * u)
            r.set(cx - tw / 2, cy - 34 * u + dy, cx + tw / 2, cy + 34 * u + dy)
            p.color = fadeAlpha(theme.acc, a * 0.18f); c.drawRoundRect(r, r.height() / 2, r.height() / 2, p)
            tp.color = fadeAlpha(if (theme.glass && theme.dark) theme.fg else theme.acc, a)
        }
        c.drawText(label, cx, cy + 16 * u + dy, tp)
    }

    /** The suggestion slots, crossfading from what they showed a moment ago. */
    private fun drawSlots(c: Canvas, count: Int, area0: Float, sw: Float, cy: Float, u: Float) {
        val sp = ((SystemClock.uptimeMillis() - sT0) / 40f).coerceIn(0f, 1f)
        for (i in 0 until count) {
            val new = suggestions.getOrElse(i) { "" }; val old = prevSugg.getOrElse(i) { "" }
            if (sp >= 1f || new == old) drawSlot(c, new, i, area0, sw, cy, u, 1f, 0f)
            else {
                drawSlot(c, old, i, area0, sw, cy, u, 1f - sp, 0f)
                drawSlot(c, new, i, area0, sw, cy, u, sp, 0f)
            }
        }
        if (sp < 1f) postInvalidateOnAnimation()
    }

    /** Soft pills on the strip (undo, the screenshot buttons…) in the theme's own function-key colour. */
    private fun KbTheme.pill() = if (glass) 0x29FFFFFF else fn

    /** Incognito: two suggestion slots, and the last slot always reminds you it's on (tap to turn it off). */
    private fun drawIncognitoStrip(c: Canvas, top: Float, bandH: Float, u: Float) {
        val area0 = 24f * u; val sw = (width - area0 * 2) / 3f
        val cy = top + bandH / 2
        p.color = theme.hint; p.alpha = 70; p.strokeWidth = maxOf(1f, 2f * u)
        val dTop = top + bandH * 0.3f; val dBot = top + bandH * 0.7f
        for (i in 1..2) { val x = area0 + sw * i; c.drawLine(x, dTop, x, dBot, p) }
        p.alpha = 255
        tp.typeface = bold
        drawSlots(c, 2, area0, sw, cy, u)
        // reserved last slot: glasses + "تخفي"
        val rcx = area0 + sw * 2 + sw / 2
        tp.typeface = bold; tp.textSize = 38f * u; tp.color = theme.incogAccent()
        val label = context.getString(R.string.incognito_2)
        val tw = tp.measureText(label)
        val isz = 40f * u; val gap = 8f * u
        val totalW = isz + gap + tw
        val gx = rcx - totalW / 2
        glassesIcon.setTint(theme.incogAccent())
        glassesIcon.setBounds(gx.toInt(), (cy - isz / 2).toInt(), (gx + isz).toInt(), (cy + isz / 2).toInt())
        glassesIcon.draw(c)
        c.drawText(label, gx + isz + gap + tw / 2, cy + 13 * u, tp)
    }

    private fun KbTheme.incogAccent() = if (dark || glass || liquid) 0xFFB9AEE6.toInt() else 0xFF6B5FA8.toInt()

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.action) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; labelShown = false; swiped = false
                val hold = android.view.ViewConfiguration.getLongPressTimeout().toLong()
                if (downY < TOOL_H * u) postDelayed(showLabel, hold)
                else if (stripShown && !cursorHint && undoWord == null && tip == null && clipOffer == null && removeAsk == null && !shot) postDelayed(holdSuggestion, hold)
            }
            MotionEvent.ACTION_MOVE -> {
                if (kotlin.math.abs(e.x - downX) > slop || kotlin.math.abs(e.y - downY) > slop) { removeCallbacks(showLabel); removeCallbacks(holdSuggestion) }
                // a swipe down that starts on the toolbar hides the keyboard
                val dy = e.y - downY
                if (!swiped && downY < TOOL_H * u && dy > TOOL_H * u * 0.55f && dy > kotlin.math.abs(e.x - downX) * 1.3f) {
                    swiped = true; performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP); cb.onTool("hide")
                }
            }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(showLabel); removeCallbacks(holdSuggestion) }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(showLabel); removeCallbacks(holdSuggestion)
                val u = u; val hu = hu
                if (swiped) return true
                if (labelShown) return true   // it was a long press (a tool's name, or a suggestion to remove): no tap
                val ask = removeAsk
                if (ask != null && downY >= TOOL_H * u) {
                    // a tap anywhere else in the strip keeps the word (like ✕)
                    cb.onRemoveSuggestion(ask, askYes.contains(downX, downY))
                    return true
                }
                if (downY < TOOL_H * u) {
                    val i = (downX / toolSlot()).toInt()
                    if (i >= tools.size) { if (hideA > 0.5f) cb.onTool("hide") } else tools.getOrNull(i)?.let { cb.onTool(it.id) }
                    return true
                }
                if (!stripShown) return true
                if (incognito) {
                    val area0 = 24f * hu; val sw = (width - area0 * 2) / 3f
                    val i = ((downX - area0) / sw).toInt()
                    if (i == 2) cb.onTool("incognito") else suggestions.getOrNull(i)?.let { cb.onSuggestion(i, it) }
                    return true
                }
                if (tip != null) return true
                if (undoWord != null && undoAlts.isNotEmpty()) {
                    val area0 = 24f * hu
                    val i = ((downX - area0) / ((width - area0 * 2) / 3f)).toInt().coerceIn(0, 2)
                    if (i == undoSlot) cb.onUndoCorrection() else undoAlts.getOrNull(altSlots.indexOf(i))?.let { cb.onSuggestion(i, it) }
                    return true
                }
                if (undoWord != null) { cb.onUndoCorrection(); return true }
                if (clipOffer != null) { cb.onClipOffer(); return true }
                if (shot) {
                    when {
                        shotSend.contains(downX, downY) -> cb.onShot("send")
                        shotEdit.contains(downX, downY) || shotPic.contains(downX, downY) -> cb.onShot("edit")
                        shotNo.contains(downX, downY) -> cb.onShot("dismiss")
                    }
                    return true
                }
                val area0 = 24f * hu
                val i = ((downX - area0) / ((width - area0 * 2) / 3f)).toInt()
                suggestions.getOrNull(i)?.let { cb.onSuggestion(i, it) }
            }
        }
        return true
    }
}
