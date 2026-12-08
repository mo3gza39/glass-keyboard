package com.glass.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The calculator (🧮 in the toolbar, the suggestion strip hides while it is open): a tall display with the sum and
 * its result on top, the operators down the left, the digits in the
 * middle, and delete, %, brackets and = on the right. "Insert" writes the sum with its result into the field
 * ("12×3+4 = 40"); ABC goes back to the letters. Always left to right, like every calculator.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class CalcPanel(ctx: Context, private val t: KbTheme, start: String, private val onChange: (String) -> Unit,
                private val onInsert: (String) -> Unit, onAbc: () -> Unit, private val onKey: () -> Unit) : LinearLayout(ctx) {
    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)
    private var expr = start
    /** After "=": the next digit starts a new sum, an operator goes on from the result. */
    private var done = false
    private val sumView: TextView
    private val resView: TextView

    init {
        orientation = VERTICAL; layoutDirection = LAYOUT_DIRECTION_LTR
        val pad = dp(6f).toInt(); setPadding(pad, pad / 2, pad, pad)
        val display = LinearLayout(ctx).apply {
            orientation = VERTICAL; gravity = Gravity.END or Gravity.CENTER_VERTICAL
            background = roundBg(t.key, dp(10f), t.line, if (t.glass) 2 else 0)
            setPadding(pad * 2, pad / 2, pad * 2, pad / 2)
        }
        sumView = TextView(ctx).apply {
            textSize = 30f; setTextColor(t.fg); maxLines = 1; ellipsize = TextUtils.TruncateAt.START; gravity = Gravity.END
            textDirection = TEXT_DIRECTION_LTR; typeface = Fonts.w(500)
        }
        resView = TextView(ctx).apply { textSize = 18f; setTextColor(t.hint); maxLines = 1; gravity = Gravity.END; textDirection = TEXT_DIRECTION_LTR }
        display.addView(sumView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        display.addView(resView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(display, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1.9f).apply { bottomMargin = pad })

        val rows = listOf(
            listOf("÷", "7", "8", "9", "⌫"),
            listOf("×", "4", "5", "6", "%"),
            listOf("−", "1", "2", "3", "()"),
            listOf("+", "0", ".", "±", "="),
        )
        for (r in rows) {
            val row = LinearLayout(ctx).apply { orientation = HORIZONTAL }
            r.forEachIndexed { i, k -> row.addView(key(k, side = i == 0 || i == r.size - 1), LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { setMargins(pad / 2, pad / 2, pad / 2, pad / 2) }) }
            addView(row, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        }
        val bottom = LinearLayout(ctx).apply { orientation = HORIZONTAL }
        bottom.addView(button(context.getString(R.string.calc_abc), fn = true) { onAbc() }, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { setMargins(pad / 2, pad / 2, pad / 2, pad / 2) })
        bottom.addView(button("C", fn = true) { press("C") }, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { setMargins(pad / 2, pad / 2, pad / 2, pad / 2) })
        bottom.addView(button(context.getString(R.string.calc_insert) + "  ↵", accent = true) { insert() }, LayoutParams(0, LayoutParams.MATCH_PARENT, 3f).apply { setMargins(pad / 2, pad / 2, pad / 2, pad / 2) })
        addView(bottom, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        show()
    }

    private fun key(k: String, side: Boolean): View = when (k) {
        "=" -> button(k, accent = true) { equals() }
        "⌫" -> button(k, fn = true) { press(k) }.also { b ->
            // hold to clear everything
            b.setOnLongClickListener { press("C"); true }
        }
        else -> button(k, fn = side) { press(k) }
    }

    private fun button(label: String, fn: Boolean = false, accent: Boolean = false, click: () -> Unit) = TextView(context).apply {
        text = label; gravity = Gravity.CENTER; textSize = if (label.length > 2) 15f else 21f
        typeface = Fonts.w(if (fn || accent) 500 else 400)
        setTextColor(if (accent) (if (t.glass) t.popSelFg else t.bar) else if (fn && label.length == 1 && label[0] in Calc.OPS) t.acc else t.fg)
        background = if (accent) roundBg(t.acc, dp(9f)) else roundBg(if (fn) t.fn else t.key, dp(9f), t.line, if (t.glass) 2 else 0)
        setOnClickListener { onKey(); click() }
        setOnTouchListener { v, e ->
            when (e.actionMasked) { MotionEvent.ACTION_DOWN -> v.alpha = 0.6f; MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.alpha = 1f }
            false
        }
    }

    private fun press(k: String) {
        if (done) {
            done = false
            // a digit after "=" starts again; an operator goes on from the result
            if (k.length == 1 && (k[0].isDigit() || k == ".")) expr = ""
            else if (k.length == 1 && k[0] in Calc.OPS || k == "%") expr = Calc.result(expr) ?: expr
        }
        expr = Calc.press(expr, k)
        show()
    }

    private fun equals() {
        val r = Calc.result(expr) ?: return
        resView.text = ""
        sumView.text = r
        done = true
        onChange(expr)
    }

    private fun insert() {
        val line = Calc.line(expr)
        if (line.isNotEmpty()) onInsert(line)
    }

    private fun show() {
        sumView.text = expr.ifEmpty { "0" }
        val r = Calc.result(expr)
        resView.text = if (r != null && r != expr && !expr.all { it.isDigit() || it == '.' }) "= $r" else ""
        onChange(expr)
    }
}
