package com.glass.keyboard

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/**
 * The calculator's arithmetic: + − × ÷, brackets and %, with × and ÷ before + and −. Written as it is typed, with the
 * signs the keys show ("12×3+4"). A number right before "(" or right after ")" is multiplied: 2(3+1) = 8.
 *
 * % is the phone-calculator percent: after + or − it is a share of what came before (200+10% = 220), anywhere else it
 * is a hundredth (50% = 0.5, 80×25% = 20).
 */
object Calc {
    private val MC = MathContext(16, RoundingMode.HALF_EVEN)
    const val OPS = "+−×÷"

    /** The value of [expr], or null when it is not complete yet ("12×", "(3") or can't be worked out (÷0). */
    fun eval(expr: String): BigDecimal? = runCatching { Parser(normalize(expr)).run { val v = sum(); if (i != s.length) null else v } }.getOrNull()

    /** [expr]'s value written for a person: no exponent, at most 10 decimals, no trailing zeros ("40", "0.3333333333"). */
    fun result(expr: String): String? = eval(expr)?.let { format(it) }

    fun format(v: BigDecimal): String {
        val r = v.setScale(10, RoundingMode.HALF_EVEN).stripTrailingZeros()
        return if (r.signum() == 0) "0" else r.toPlainString()
    }

    /** What the insert key writes: the sum and its result ("12×3+4 = 40"); only the expression while it is not complete. */
    fun line(expr: String): String {
        val e = expr.trim()
        if (e.isEmpty()) return ""
        val r = result(e) ?: return e
        // a lone number is just that number
        return if (e.all { it.isDigit() || it == '.' } || e == r) r else "$e = $r"
    }

    /** "−" may come in as the ASCII minus, "×"/"÷" as * and /; Arabic digits are read as digits. */
    private fun normalize(e: String) = buildString {
        for (c in e) when (c) {
            '-' -> append('−'); '*', 'x' -> append('×'); '/' -> append('÷'); ',', '٫' -> append('.'); ' ' -> {}
            in '٠'..'٩' -> append('0' + (c - '٠'))
            else -> append(c)
        }
    }

    private class Parser(val s: String) {
        var i = 0
        fun peek() = if (i < s.length) s[i] else '\u0000'

        fun sum(): BigDecimal {
            var v = product()
            while (peek() == '+' || peek() == '−') {
                val op = s[i++]
                val (r, pct) = productWithPercent()
                val rhs = if (pct) v.multiply(r, MC) else r   // 200+10% = 200 + 200×10%
                v = if (op == '+') v.add(rhs, MC) else v.subtract(rhs, MC)
            }
            return v
        }

        /** A product, and whether it was a single "n%" (a share of what is before the + or −). */
        fun productWithPercent(): Pair<BigDecimal, Boolean> {
            val start = i
            val v = product()
            val lone = s.substring(start, i).let { it.endsWith("%") && it.dropLast(1).none { c -> c in "×÷(" } }
            return v to lone
        }

        fun product(): BigDecimal {
            var v = unary()
            while (true) {
                val c = peek()
                v = when {
                    c == '×' -> { i++; v.multiply(unary(), MC) }
                    c == '÷' -> { i++; val d = unary(); require(d.signum() != 0); v.divide(d, MC) }
                    c == '(' -> v.multiply(unary(), MC)                          // 2(3) = 6
                    else -> return v
                }
            }
        }

        fun unary(): BigDecimal = if (peek() == '−') { i++; unary().negate() } else if (peek() == '+') { i++; unary() } else postfix()

        fun postfix(): BigDecimal {
            var v = atom()
            while (peek() == '%') { i++; v = v.divide(BigDecimal(100), MC) }
            // (2)3 = 6
            if (peek().isDigit() || peek() == '.') v = v.multiply(postfix(), MC)
            return v
        }

        fun atom(): BigDecimal {
            if (peek() == '(') {
                i++
                val v = sum()
                require(peek() == ')'); i++
                return v
            }
            val start = i
            while (peek().isDigit() || peek() == '.') i++
            require(i > start)
            return BigDecimal(s.substring(start, i).let { if (it.startsWith(".")) "0$it" else it })
        }
    }

    // ---------------------------------------------------------------- editing what is typed

    /** The expression after a key: a digit, ".", an operator, "%", "()", "±", "⌫" or "C". */
    fun press(expr: String, key: String): String {
        val last = expr.lastOrNull()
        return when (key) {
            "C" -> ""
            "⌫" -> expr.dropLast(1)
            "." -> {
                val num = expr.takeLastWhile { it.isDigit() || it == '.' }
                when { num.contains('.') -> expr; num.isEmpty() -> expr + (if (last == ')' || last == '%') "×" else "") + "0."; else -> "$expr." }
            }
            "+", "−", "×", "÷" -> when {
                expr.isEmpty() -> if (key == "−") "−" else ""
                last == '(' -> if (key == "−") "$expr−" else expr
                last != null && last in OPS -> if (expr.length == 1) expr else expr.dropLast(1) + key   // a second operator replaces the first
                last == '.' -> expr.dropLast(1) + key
                else -> expr + key
            }
            "%" -> if (last != null && (last.isDigit() || last == ')')) "$expr%" else expr
            "()" -> {
                val open = expr.count { it == '(' } - expr.count { it == ')' }
                if (open > 0 && last != null && (last.isDigit() || last == ')' || last == '%')) "$expr)"
                else expr + (if (last != null && (last.isDigit() || last == ')' || last == '%')) "×" else "") + "("
            }
            "±" -> {
                // the sign of the number being typed
                val num = expr.takeLastWhile { it.isDigit() || it == '.' }
                val head = expr.dropLast(num.length)
                when {
                    head.endsWith("(−") -> head.dropLast(2) + num
                    else -> head + "(−" + num
                }
            }
            else -> if (key.length == 1 && key[0].isDigit()) {
                if (last == ')' || last == '%') "$expr×$key" else expr + key
            } else expr
        }
    }
}
