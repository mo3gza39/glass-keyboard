package com.glass.keyboard

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import android.widget.CompoundButton
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Switches, sliders and progress bars in the iOS 7 style: flat tracks, and a round white knob with a soft shadow.
 * The switch's knob stretches a little while your finger is on it; a slider's knob turns into a clear glass lens that
 * magnifies the track under it while it moves. Everything is drawn here, so the look is the same on every phone, in the
 * app's royal blue.
 */
internal object GlassPaint {
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val r2 = RectF()

    fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
    fun mix(a: Int, b: Int, t: Float): Int {
        fun ch(s: Int) = (lerp(((a shr s) and 0xFF).toFloat(), ((b shr s) and 0xFF).toFloat(), t)).roundToInt() shl s
        return ch(24) or ch(16) or ch(8) or ch(0)
    }

    /** The white knob in [r] (a circle, or a capsule while stretched): soft shadow below, hairline edge. */
    fun knob(c: Canvas, r: RectF, dp: Float, dark: Boolean) {
        val rad = r.height() / 2
        shadow.color = if (dark) 0x59000000 else 0x33000000
        shadow.maskFilter = BlurMaskFilter(3.5f * dp, BlurMaskFilter.Blur.NORMAL)
        r2.set(r); r2.offset(0f, 2.5f * dp)
        c.drawRoundRect(r2, rad, rad, shadow)
        fill.color = 0xFFFFFFFF.toInt()
        c.drawRoundRect(r, rad, rad, fill)
        rim.strokeWidth = 0.6f * dp
        rim.color = 0x1A000000
        r2.set(r); r2.inset(rim.strokeWidth / 2, rim.strokeWidth / 2)
        c.drawRoundRect(r2, r2.height() / 2, r2.height() / 2, rim)
    }

    private val path = Path()
    /**
     * The knob in [r] as a glass lens: the plain white [knob] at [press] 0; towards 1 the white clears into glass that
     * shows [under] (the track) magnified, with light on its top half and a bright rim.
     */
    fun lens(c: Canvas, r: RectF, press: Float, dp: Float, dark: Boolean, under: (Canvas) -> Unit) {
        if (press <= 0f) { knob(c, r, dp, dark); return }
        val rad = r.height() / 2
        shadow.color = (lerp(if (dark) 0x59.toFloat() else 0x33.toFloat(), 0x22.toFloat(), press).toInt() shl 24)
        shadow.maskFilter = BlurMaskFilter(lerp(3.5f, 6f, press) * dp, BlurMaskFilter.Blur.NORMAL)
        r2.set(r); r2.offset(0f, 2.5f * dp)
        c.drawRoundRect(r2, rad, rad, shadow)
        path.reset(); path.addRoundRect(r, rad, rad, Path.Direction.CW)
        c.save(); c.clipPath(path)
        val s = 1f + 0.25f * press
        c.scale(s, s, r.centerX(), r.centerY()); under(c)
        c.restore()
        // white at rest, a faint milky tint once it is glass
        fill.color = (lerp(255f, 40f, press).toInt() shl 24) or 0xFFFFFF
        c.drawRoundRect(r, rad, rad, fill)
        fill.shader = LinearGradient(0f, r.top, 0f, r.centerY() + r.height() * 0.1f, (lerp(0f, 150f, press).toInt() shl 24) or 0xFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
        r2.set(r); r2.inset(1.5f * dp, 1.5f * dp)
        c.drawRoundRect(r2, r2.height() / 2, r2.height() / 2, fill)
        fill.shader = null
        rim.strokeWidth = lerp(0.6f, 1.2f, press) * dp
        rim.color = mix(0x1A000000, 0xCCFFFFFF.toInt(), press)
        r2.set(r); r2.inset(rim.strokeWidth / 2, rim.strokeWidth / 2)
        c.drawRoundRect(r2, r2.height() / 2, r2.height() / 2, rim)
    }

    /** Animates [from] → [to] over [ms], calling [step] with each value. */
    fun animate(old: ValueAnimator?, from: Float, to: Float, ms: Long, step: (Float) -> Unit): ValueAnimator {
        old?.cancel()
        return ValueAnimator.ofFloat(from, to).apply {
            duration = ms; interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { step(it.animatedValue as Float) }
            start()
        }
    }
}

/** An on / off switch, as on iOS 7: a capsule track and a round white knob that slides; drag it or tap it. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class GlassSwitch(ctx: Context, private val accent: Int, private val dark: Boolean) : CompoundButton(ctx) {
    private val dp = resources.displayMetrics.density
    private val trackOff = if (dark) 0xFF3A4150.toInt() else 0xFFE3E5EA.toInt()
    /** The off switch's middle: white in the light (an outlined track, as on iOS 7), the track's own grey in the dark. */
    private val middle = if (dark) 0xFF3A4150.toInt() else 0xFFFFFFFF.toInt()
    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tr = RectF(); private val th = RectF()
    /** 0 = off side, 1 = on side (follows the finger while dragging). */
    private var pos = 0f
    private var press = 0f
    private var posAnim: ValueAnimator? = null
    private var pressAnim: ValueAnimator? = null
    private var downX = 0f; private var downPos = 0f; private var dragging = false
    private var ready = false

    init {
        buttonDrawable = null; background = null
        setLayerType(LAYER_TYPE_SOFTWARE, null)   // the blurred shadow
        pos = if (isChecked) 1f else 0f
        ready = true
        isClickable = true; isFocusable = true
    }

    override fun getAccessibilityClassName(): CharSequence = android.widget.Switch::class.java.name
    override fun setEnabled(enabled: Boolean) { super.setEnabled(enabled); alpha = if (enabled) 1f else 0.45f }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((67 * dp).toInt(), (48 * dp).toInt())

    override fun setChecked(checked: Boolean) {
        val was = isChecked
        super.setChecked(checked)
        if (!ready) return
        if (was != checked && isAttachedToWindow && width > 0 && !dragging) posAnim = GlassPaint.animate(posAnim, pos, if (checked) 1f else 0f, 260) { pos = it; invalidate() }
        else if (!dragging) { pos = if (checked) 1f else 0f; invalidate() }
    }

    private fun travel() = 51 * dp - 4 * dp - 27 * dp

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downPos = pos; dragging = false
                pressAnim = GlassPaint.animate(pressAnim, press, 1f, 160) { press = it; invalidate() }
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = (e.x - downX) * (if (layoutDirection == LAYOUT_DIRECTION_RTL) -1 else 1)
                if (!dragging && abs(e.x - downX) > ViewConfiguration.get(context).scaledTouchSlop) { dragging = true; parent?.requestDisallowInterceptTouchEvent(true); posAnim?.cancel() }
                if (dragging) { pos = (downPos + dx / travel()).coerceIn(0f, 1f); invalidate(); return true }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                pressAnim = GlassPaint.animate(pressAnim, press, 0f, 220) { press = it; invalidate() }
                if (dragging) {
                    dragging = false
                    val on = pos > 0.5f
                    super.onTouchEvent(MotionEvent.obtain(e).apply { action = MotionEvent.ACTION_CANCEL })
                    if (on != isChecked) { isChecked = on; performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }
                    posAnim = GlassPaint.animate(posAnim, pos, if (on) 1f else 0f, 200) { pos = it; invalidate() }
                    return true
                }
            }
        }
        return super.onTouchEvent(e)
    }

    override fun onDraw(c: Canvas) {
        // iOS 7: a 51 × 31 capsule. Off, a grey outline around a white (dark: grey) middle that shrinks away as it turns
        // on and the accent fills the track. The 27 dp knob sits 2 dp inside and stretches to 34 dp while held.
        val tw = 51 * dp; val tH = 31 * dp
        val left = (width - tw) / 2; val top = (height - tH) / 2
        tr.set(left, top, left + tw, top + tH)
        track.color = GlassPaint.mix(trackOff, accent, pos)
        c.drawRoundRect(tr, tH / 2, tH / 2, track)
        val inner = (1f - pos) * (1f - press * 0.85f)
        if (inner > 0.01f) {
            val iw = (tw - 3 * dp) * inner; val ih = (tH - 3 * dp) * inner
            th.set(tr.centerX() - iw / 2, tr.centerY() - ih / 2, tr.centerX() + iw / 2, tr.centerY() + ih / 2)
            track.color = middle
            c.drawRoundRect(th, ih / 2, ih / 2, track)
        }
        val p = if (layoutDirection == LAYOUT_DIRECTION_RTL) 1 - pos else pos
        val kd = 27 * dp; val kw = kd + 7 * dp * press
        // the knob grows away from the edge it rests on
        val kl = tr.left + 2 * dp + (tw - 4 * dp - kw) * p
        th.set(kl, tr.centerY() - kd / 2, kl + kw, tr.centerY() + kd / 2)
        GlassPaint.knob(c, th, dp, dark)
    }
}

/**
 * A slider from 0 to [max], as on iOS 7: a thin track filled with the accent up to a round white knob, which turns into
 * a glass lens while it moves; [onChange] gets each new value. With [steps] it has only that many values: each one is
 * a dot on the track with its name under it ([labels]), and the knob jumps from one to the next, never resting between.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class GlassSlider(ctx: Context, private val accent: Int, private val dark: Boolean) : View(ctx) {
    private val dp = resources.displayMetrics.density
    private val trackOff = if (dark) 0xFF3A4150.toInt() else 0xFFD1D4DB.toInt()
    /** A stop not reached yet: darker than the track, so every stop shows. */
    private val dotOff = if (dark) 0xFF64748B.toInt() else 0xFFA3AAB8.toInt()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 12.5f * resources.displayMetrics.scaledDensity }
    private val r = RectF(); private val th = RectF()
    var max = 100
    var progress = 0
        set(v) { val n = v.coerceIn(0, max); if (n != field) { field = n; onChange(n) }; invalidate() }
    var onChange: (Int) -> Unit = {}
    /** 0: any value from 0 to [max]. 2 or more: only that many values, 0 until [steps] ([max] follows). */
    var steps = 0
        set(v) { field = v; if (v >= 2) { max = v - 1; progress = progress.coerceIn(0, max) }; requestLayout(); invalidate() }
    /** The names written under the stops, one per step. */
    var labels: List<String> = emptyList(); set(v) { field = v; requestLayout(); invalidate() }
    var labelColor = if (dark) 0xFF94A3B8.toInt() else 0xFF5B6474.toInt()
    private var press = 0f
    private var pressAnim: ValueAnimator? = null
    /** Where the knob is drawn while a finger moves it (smooth); -1 when it sits on the value. */
    private var dragFrac = -1f
    /** With steps: where the knob is drawn while it jumps to the next stop; -1 when it sits on the value. */
    private var jumpFrac = -1f
    private var jumpAnim: ValueAnimator? = null

    init { setLayerType(LAYER_TYPE_SOFTWARE, null); isFocusable = true; isClickable = true }

    private val labelRoom get() = if (steps >= 2 && labels.isNotEmpty()) 28 * dp else 0f
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (56 * dp + labelRoom).toInt())

    private val padX get() = 26 * dp
    private fun valueFrac() = if (max == 0) 0f else progress / max.toFloat()
    private fun frac() = when { dragFrac >= 0 -> dragFrac; jumpFrac >= 0 -> jumpFrac; else -> valueFrac() }
    private fun xOf(f: Float) = if (layoutDirection == LAYOUT_DIRECTION_RTL) width - padX - (width - 2 * padX) * f else padX + (width - 2 * padX) * f

    /** The finger is at [f] (0–1 along the track, in reading order). */
    private fun follow(f: Float) {
        if (steps < 2) { dragFrac = f; progress = (f * max).roundToInt(); invalidate(); return }
        val n = (f * max).roundToInt().coerceIn(0, max)
        if (n == progress) return
        val from = frac()
        progress = n
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        val to = valueFrac()
        jumpAnim = GlassPaint.animate(jumpAnim, from, to, 150) { jumpFrac = if (abs(it - to) < 1e-4f) -1f else it; invalidate() }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!isEnabled) return false
        fun at(x: Float): Float {
            val f = ((x - padX) / (width - 2 * padX)).coerceIn(0f, 1f)
            return if (layoutDirection == LAYOUT_DIRECTION_RTL) 1 - f else f
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                pressAnim = GlassPaint.animate(pressAnim, press, 1f, 160) { press = it; invalidate() }
                follow(at(e.x))
            }
            MotionEvent.ACTION_MOVE -> follow(at(e.x))
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragFrac = -1f
                pressAnim = GlassPaint.animate(pressAnim, press, 0f, 220) { press = it; invalidate() }
                if (e.actionMasked == MotionEvent.ACTION_UP) performClick()
            }
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }
    override fun setEnabled(enabled: Boolean) { super.setEnabled(enabled); alpha = if (enabled) 1f else 0.45f }

    override fun onDraw(c: Canvas) {
        // iOS 7: a hairline-thin track, the accent up to the knob, and a 28 dp white knob with a soft shadow; with steps,
        // a dot on every stop. While it moves the knob grows into a 40 dp glass lens over the track.
        val cy = (height - labelRoom) / 2f; val h = 2.5f * dp
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val x = xOf(frac())
        val drawTrack: (Canvas) -> Unit = { cv ->
            r.set(padX - h / 2, cy - h / 2, width - padX + h / 2, cy + h / 2)
            paint.color = trackOff; cv.drawRoundRect(r, h / 2, h / 2, paint)
            if (rtl) r.set(x, cy - h / 2, width - padX + h / 2, cy + h / 2) else r.set(padX - h / 2, cy - h / 2, x, cy + h / 2)
            paint.color = accent; cv.drawRoundRect(r, h / 2, h / 2, paint)
            if (steps >= 2) for (i in 0..max) {
                paint.color = if (i <= progress) accent else dotOff
                cv.drawCircle(xOf(i / max.toFloat()), cy, 5 * dp, paint)
            }
        }
        drawTrack(c)
        if (labelRoom > 0f) labels.forEachIndexed { i, s ->
            if (i > max) return@forEachIndexed
            val on = i == progress
            labelPaint.color = if (on) accent else labelColor
            labelPaint.typeface = Fonts.w(if (on) 700 else 400)
            // the end labels stay inside the view, the middle ones sit right under their stop
            val half = labelPaint.measureText(s) / 2
            val lx = xOf(i / max.toFloat()).coerceIn(half + 2 * dp, width - half - 2 * dp)
            c.drawText(s, lx, cy + 36 * dp, labelPaint)   // clear of the 40 dp lens
        }
        val kd = GlassPaint.lerp(28f, 40f, press) * dp
        th.set(x - kd / 2, cy - kd / 2, x + kd / 2, cy + kd / 2)
        GlassPaint.lens(c, th, press, dp, dark, drawTrack)
    }

    // read and moved by TalkBack like a seek bar
    override fun getAccessibilityClassName(): CharSequence = android.widget.SeekBar::class.java.name
    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.rangeInfo = AccessibilityNodeInfo.RangeInfo.obtain(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT, 0f, max.toFloat(), progress.toFloat())
        if (progress > 0) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
        if (progress < max) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
    }
    override fun performAccessibilityAction(action: Int, args: Bundle?): Boolean = when (action) {
        AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> { progress += if (steps >= 2) 1 else maxOf(1, max / 20); true }
        AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> { progress -= if (steps >= 2) 1 else maxOf(1, max / 20); true }
        else -> super.performAccessibilityAction(action, args)
    }
}

/** A progress bar, flat as on iOS 7: a thin track filling with the accent. [progress] 0–1 slides smoothly. */
class GlassProgress(ctx: Context, private val accent: Int, private val dark: Boolean) : View(ctx) {
    private val dp = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private var shown = 0f
    private var anim: ValueAnimator? = null
    var progress = 0f
        set(v) { field = v.coerceIn(0f, 1f); anim = GlassPaint.animate(anim, shown, field, 240) { shown = it; invalidate() } }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (4 * dp).toInt())

    override fun onDraw(c: Canvas) {
        val h = height.toFloat()
        r.set(0f, 0f, width.toFloat(), h)
        paint.shader = null; paint.color = if (dark) 0xFF3A4150.toInt() else 0xFFE3E5EA.toInt()
        c.drawRoundRect(r, h / 2, h / 2, paint)
        if (shown <= 0f) return
        val w = maxOf(h, width * shown)
        if (layoutDirection == LAYOUT_DIRECTION_RTL) r.set(width - w, 0f, width.toFloat(), h) else r.set(0f, 0f, w, h)
        paint.color = accent; c.drawRoundRect(r, h / 2, h / 2, paint)
    }
}
