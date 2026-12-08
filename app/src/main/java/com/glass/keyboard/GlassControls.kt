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
 * Switches, sliders and progress bars in the glass style: a white pill rests on the track; while your finger is on it,
 * it grows into a clear lens that bends the track under it, with a bright rim and a soft light on top. Everything is
 * drawn here, so the look is the same on every phone.
 */
internal object GlassPaint {
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val path = Path()
    private val r2 = RectF()

    fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
    fun mix(a: Int, b: Int, t: Float): Int {
        fun ch(s: Int) = (lerp(((a shr s) and 0xFF).toFloat(), ((b shr s) and 0xFF).toFloat(), t)).roundToInt() shl s
        return ch(24) or ch(16) or ch(8) or ch(0)
    }

    /**
     * The pill in [r]: solid white at rest ([press] 0), a clear lens at [press] 1. [under] draws what is behind it,
     * redrawn slightly magnified inside the lens.
     */
    fun pill(c: Canvas, r: RectF, press: Float, dp: Float, dark: Boolean, under: (Canvas) -> Unit) {
        val rad = r.height() / 2
        // the soft shadow under it (lighter as it turns to glass)
        shadow.color = (lerp(if (dark) 0x66.toFloat() else 0x33.toFloat(), 0x22.toFloat(), press).toInt() shl 24)
        shadow.maskFilter = BlurMaskFilter(lerp(4f, 6f, press) * dp, BlurMaskFilter.Blur.NORMAL)
        r2.set(r); r2.offset(0f, lerp(1.5f, 2.5f, press) * dp)
        c.drawRoundRect(r2, rad, rad, shadow)
        path.reset(); path.addRoundRect(r, rad, rad, Path.Direction.CW)
        // the body: white, fading out as the lens takes over
        fill.shader = null; fill.color = (lerp(255f, 0f, press).toInt() shl 24) or 0xFFFFFF
        if (press > 0f) {
            c.save(); c.clipPath(path)
            // what is under the lens, magnified a little around its centre
            val s = 1f + 0.16f * press
            c.scale(s, s, r.centerX(), r.centerY()); under(c)
            c.restore()
            // a faint milky tint so the lens reads as glass
            fill.color = (lerp(255f, 46f, press).toInt() shl 24) or 0xFFFFFF
        }
        c.drawRoundRect(r, rad, rad, fill)
        if (press > 0f) {
            // light on the top half
            fill.shader = LinearGradient(0f, r.top, 0f, r.centerY() + r.height() * 0.1f, (lerp(0f, 150f, press).toInt() shl 24) or 0xFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
            r2.set(r); r2.inset(1.5f * dp, 1.5f * dp)
            c.drawRoundRect(r2, r2.height() / 2, r2.height() / 2, fill)
            fill.shader = null
        }
        // the rim: a hairline at rest, a bright edge on the lens
        rim.strokeWidth = lerp(0.8f, 1.2f, press) * dp
        rim.color = mix(if (dark) 0x26000000 else 0x14000000, 0xCCFFFFFF.toInt(), press)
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

/** An on / off switch: a capsule track and a white pill that slides; drag it or tap it. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class GlassSwitch(ctx: Context, private val accent: Int, private val dark: Boolean) : CompoundButton(ctx) {
    private val dp = resources.displayMetrics.density
    private val trackOff = if (dark) 0xFF3A4150.toInt() else 0xFFE3E5EA.toInt()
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

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((72 * dp).toInt(), (50 * dp).toInt())

    override fun setChecked(checked: Boolean) {
        val was = isChecked
        super.setChecked(checked)
        if (!ready) return
        if (was != checked && isAttachedToWindow && width > 0 && !dragging) posAnim = GlassPaint.animate(posAnim, pos, if (checked) 1f else 0f, 260) { pos = it; invalidate() }
        else if (!dragging) { pos = if (checked) 1f else 0f; invalidate() }
    }

    private fun travel() = 56 * dp - 38 * dp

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
        val tw = 56 * dp; val tH = 30 * dp
        val left = (width - tw) / 2; val top = (height - tH) / 2
        tr.set(left, top, left + tw, top + tH)
        val p = if (layoutDirection == LAYOUT_DIRECTION_RTL) 1 - pos else pos
        val drawTrack: (Canvas) -> Unit = { cv ->
            track.color = GlassPaint.mix(trackOff, accent, pos)
            cv.drawRoundRect(tr, tH / 2, tH / 2, track)
        }
        drawTrack(c)
        // the pill: 38 × 26 at rest, a bigger lens while held
        val pw = GlassPaint.lerp(38f, 48f, press) * dp; val ph = GlassPaint.lerp(26f, 34f, press) * dp
        val cx = tr.left + 2 * dp + 19 * dp + (tw - 4 * dp - 38 * dp) * p
        th.set(cx - pw / 2, tr.centerY() - ph / 2, cx + pw / 2, tr.centerY() + ph / 2)
        GlassPaint.pill(c, th, press, dp, dark, drawTrack)
    }
}

/** A slider from 0 to [max]: a thin track filled with the accent up to a white pill; [onChange] gets each new value. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class GlassSlider(ctx: Context, private val accent: Int, private val dark: Boolean) : View(ctx) {
    private val dp = resources.displayMetrics.density
    private val trackOff = if (dark) 0xFF3A4150.toInt() else 0xFFE3E5EA.toInt()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF(); private val th = RectF()
    var max = 100
    var progress = 0
        set(v) { val n = v.coerceIn(0, max); if (n != field) { field = n; onChange(n) }; invalidate() }
    var onChange: (Int) -> Unit = {}
    private var press = 0f
    private var pressAnim: ValueAnimator? = null
    /** Where the pill is drawn: the finger's own spot while dragging (smooth), the value's spot otherwise. */
    private var dragFrac = -1f

    init { setLayerType(LAYER_TYPE_SOFTWARE, null); isFocusable = true; isClickable = true }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (56 * dp).toInt())

    private val padX get() = 26 * dp
    private fun frac() = if (dragFrac >= 0) dragFrac else if (max == 0) 0f else progress / max.toFloat()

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
                dragFrac = at(e.x); progress = (dragFrac * max).roundToInt()
            }
            MotionEvent.ACTION_MOVE -> { dragFrac = at(e.x); progress = (dragFrac * max).roundToInt(); invalidate() }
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
        val cy = height / 2f; val h = 6 * dp
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val x = if (rtl) width - padX - (width - 2 * padX) * frac() else padX + (width - 2 * padX) * frac()
        val drawTrack: (Canvas) -> Unit = { cv ->
            r.set(padX - h / 2, cy - h / 2, width - padX + h / 2, cy + h / 2)
            paint.color = trackOff; cv.drawRoundRect(r, h / 2, h / 2, paint)
            if (rtl) r.set(x, cy - h / 2, width - padX + h / 2, cy + h / 2) else r.set(padX - h / 2, cy - h / 2, x, cy + h / 2)
            paint.color = accent; cv.drawRoundRect(r, h / 2, h / 2, paint)
        }
        drawTrack(c)
        val pw = GlassPaint.lerp(40f, 54f, press) * dp; val ph = GlassPaint.lerp(26f, 34f, press) * dp
        th.set(x - pw / 2, cy - ph / 2, x + pw / 2, cy + ph / 2)
        GlassPaint.pill(c, th, press, dp, dark, drawTrack)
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
        AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> { progress += maxOf(1, max / 20); true }
        AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> { progress -= maxOf(1, max / 20); true }
        else -> super.performAccessibilityAction(action, args)
    }
}

/** A progress bar: a capsule track filling with the accent, with a glassy light on top. [progress] 0–1 slides smoothly. */
class GlassProgress(ctx: Context, private val accent: Int, private val dark: Boolean) : View(ctx) {
    private val dp = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private var shown = 0f
    private var anim: ValueAnimator? = null
    var progress = 0f
        set(v) { field = v.coerceIn(0f, 1f); anim = GlassPaint.animate(anim, shown, field, 240) { shown = it; invalidate() } }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (10 * dp).toInt())

    override fun onDraw(c: Canvas) {
        val h = height.toFloat()
        r.set(0f, 0f, width.toFloat(), h)
        paint.shader = null; paint.color = if (dark) 0xFF3A4150.toInt() else 0xFFE3E5EA.toInt()
        c.drawRoundRect(r, h / 2, h / 2, paint)
        if (shown <= 0f) return
        val w = maxOf(h, width * shown)
        if (layoutDirection == LAYOUT_DIRECTION_RTL) r.set(width - w, 0f, width.toFloat(), h) else r.set(0f, 0f, w, h)
        paint.color = accent; c.drawRoundRect(r, h / 2, h / 2, paint)
        // the glass light along the top of the filled part
        paint.shader = LinearGradient(0f, 0f, 0f, h * 0.6f, 0x73FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
        c.drawRoundRect(r, h / 2, h / 2, paint)
        paint.shader = null
    }
}
