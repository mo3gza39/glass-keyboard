package com.glass.keyboard

/**
 * A small text field the keyboard types into itself (the translation box): the text and a cursor. Everything typed,
 * deleted or replaced happens at the cursor, so a letter in the middle can be fixed without wiping what comes after it.
 */
class TextEdit {
    private val sb = StringBuilder()
    /** Cursor position, 0..length. */
    var cursor = 0
        private set

    val length get() = sb.length
    fun isEmpty() = sb.isEmpty()
    override fun toString() = sb.toString()
    /** The text before the cursor. */
    fun before(): String = sb.substring(0, cursor)
    fun after(): String = sb.substring(cursor)

    fun clear() { sb.setLength(0); cursor = 0 }

    fun insert(s: String) { sb.insert(cursor, s); cursor += s.length }

    /** Replaces the [len] characters before the cursor with [s]. */
    fun replaceBefore(len: Int, s: String) {
        val from = (cursor - len).coerceAtLeast(0)
        sb.replace(from, cursor, s); cursor = from + s.length
    }

    /** Deletes [n] characters before the cursor. */
    fun deleteBefore(n: Int) { replaceBefore(n.coerceAtMost(cursor), "") }

    /** Deletes one character (a whole emoji / surrogate pair) before the cursor. */
    fun deleteChar() {
        if (cursor == 0) return
        val cp = sb.codePointBefore(cursor)
        deleteBefore(Character.charCount(cp))
    }

    fun setCursor(at: Int) {
        var c = at.coerceIn(0, sb.length)
        // never between the two halves of an emoji
        if (c in 1 until sb.length && Character.isLowSurrogate(sb[c]) && Character.isHighSurrogate(sb[c - 1])) c++
        cursor = c
    }

    /** Moves [n] characters towards the end (negative: towards the start), stepping over emoji as one character. */
    fun moveBy(n: Int) {
        var c = cursor
        repeat(kotlin.math.abs(n)) {
            c = if (n > 0) { if (c < sb.length) c + Character.charCount(sb.codePointAt(c)) else c }
            else { if (c > 0) c - Character.charCount(sb.codePointBefore(c)) else c }
        }
        cursor = c
    }
}
