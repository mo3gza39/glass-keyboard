package com.glass.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View

/**
 * A row above the letters with the emoji you use most (8 of them), one tap to type each. Optional: off until it is
 * switched on in the settings. Before there is any history it shows a few common ones.
 */
@SuppressLint("ViewConstructor")
class EmojiRowView(ctx: Context, private val onEmoji: (String) -> Unit) : View(ctx) {
    companion object {
        const val COUNT = 8
        /** Height in keyboard units (the toolbar is 110, a letter row 98). */
        const val H = 72f
        val DEFAULTS = listOf("😂", "❤️", "👍", "😍", "🙏", "😊", "😭", "🔥")

        /** [used] (most used first) completed with the common ones, [COUNT] in all. */
        fun fill(used: List<String>): List<String> = (used + DEFAULTS).distinct().take(COUNT)
    }

    var theme: KbTheme = KbTheme.LIGHT; set(v) { field = v; invalidate() }
    var face: Typeface? = null; set(v) { field = v; invalidate() }
    var items: List<String> = DEFAULTS; set(v) { if (v != field) { field = v; invalidate() } }

    private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var down = -1

    /** Height in pixels for a keyboard that is [w] wide. */
    fun heightFor(w: Int) = (vScale(context, w) * H).toInt()

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec)
        setMeasuredDimension(w, heightFor(w))
    }

    private fun cell(x: Float): Int {
        val pad = 24f * width / Layouts.U_W
        return (((x - pad) / ((width - pad * 2) / COUNT)).toInt()).coerceIn(0, COUNT - 1)
    }

    override fun onDraw(c: Canvas) {
        val hu = width / Layouts.U_W
        val pad = 24f * hu
        val cw = (width - pad * 2) / COUNT
        tp.typeface = face ?: Typeface.DEFAULT
        tp.textSize = minOf(cw * 0.56f, height * 0.62f)
        // faint dividers between them, like the ones between the suggestions
        p.color = theme.hint; p.alpha = 70; p.strokeWidth = maxOf(1f, 2f * hu)
        for (i in 1 until COUNT) { val x = pad + cw * i; c.drawLine(x, height * 0.3f, x, height * 0.7f, p) }
        p.alpha = 255
        items.take(COUNT).forEachIndexed { i, e ->
            val cx = pad + cw * i + cw / 2
            if (i == down) {
                p.color = if (theme.dark) 0x33FFFFFF else 0x1A000000
                c.drawCircle(cx, height / 2f, minOf(cw, height.toFloat()) * 0.46f, p)
            }
            c.drawText(e, cx, height / 2f + tp.textSize * 0.34f, tp)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { down = cell(e.x); invalidate() }
            MotionEvent.ACTION_MOVE -> { if (cell(e.x) != down) { down = -1; invalidate() } }
            MotionEvent.ACTION_UP -> {
                val i = down; down = -1; invalidate()
                if (i >= 0 && cell(e.x) == i) items.getOrNull(i)?.let { onEmoji(it) }
            }
            MotionEvent.ACTION_CANCEL -> { down = -1; invalidate() }
        }
        return true
    }
}
