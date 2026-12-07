package com.glass.keyboard

import android.text.InputType
import android.view.KeyEvent

/* Reading and changing the text around the cursor (in the app's field, or in the keyboard's own box — translation or clipboard search — when one is open). */

internal inline fun <T> GlassIME.withTextContext(block: () -> T): T {
    if (ctxCache != null) return block()
    ctxCache = if (boxOn) null else currentInputConnection?.getTextBeforeCursor(160, 0)?.toString() ?: ""
    try { return block() } finally { ctxCache = null }
}

internal fun GlassIME.textBefore(n: Int): String =
    if (boxOn) bx.ed.before().takeLast(n) else ctxCache?.takeLast(n) ?: currentInputConnection?.getTextBeforeCursor(n, 0)?.toString() ?: ""

internal fun GlassIME.isWordChar(c: Char) = c.isLetter() || c == '\'' || c == '’' || c in 'ً'..'ْ' || c in '\u0653'..'\u0655' || c == '\u0670'

internal fun GlassIME.currentWord(): String = textBefore(48).takeLastWhile { isWordChar(it) }.trimStart('\'', '’')

internal fun GlassIME.previousWord(): String? {
    val t = textBefore(96).dropLastWhile { isWordChar(it) }
    val before = t.dropLastWhile { it == ' ' }
    if (before.length == t.length && t.isNotEmpty()) return null // punctuation right before
    if (before.isNotEmpty() && !isWordChar(before.last())) return null
    return before.takeLastWhile { isWordChar(it) }.ifEmpty { null }
}

/** The whitespace-free chunk before the cursor with quotes/brackets trimmed off the front: "(0100123" → "0100123". */
internal fun GlassIME.currentToken(): String = textBefore(64).takeLastWhile { !it.isWhitespace() }.trimStart(*TOKEN_OPEN)

/** The word before the one in [previousWord] (null when there is punctuation or nothing between them). */
internal fun GlassIME.previousWord2(): String? {
    var t = textBefore(160).dropLastWhile { isWordChar(it) }
    fun take(): String? {
        val before = t.dropLastWhile { it == ' ' }
        if (before.length == t.length && t.isNotEmpty()) return null
        if (before.isNotEmpty() && !isWordChar(before.last())) return null
        val w = before.takeLastWhile { isWordChar(it) }
        t = before.dropLast(w.length)
        return w.ifEmpty { null }
    }
    return if (take() != null) take() else null
}

internal fun GlassIME.commit(s: String) {
    if (boxOn) { bx.ed.insert(s); bx.refresh() } else currentInputConnection?.commitText(s, 1)
}

internal fun GlassIME.replaceBefore(len: Int, s: String) {
    if (boxOn) { bx.ed.replaceBefore(len, s); bx.refresh(); return }
    currentInputConnection?.let { it.beginBatchEdit(); it.deleteSurroundingText(len, 0); it.commitText(s, 1); it.endBatchEdit() }
}

internal fun GlassIME.deleteBack() {
    if (boxOn) {
        bx.ed.deleteChar(); bx.refresh(); return
    }
    val ic = currentInputConnection ?: return
    if (!ic.getSelectedText(0).isNullOrEmpty()) ic.commitText("", 1) else sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
}

/** Length of the last [n] words (with the spaces/punctuation after them) at the end of [t]. */
internal fun GlassIME.tailWords(t: String, n: Int): Int {
    var i = t.length
    repeat(n) {
        while (i > 0 && t[i - 1].isWhitespace()) i--
        if (i > 0 && !isWordChar(t[i - 1])) { while (i > 0 && !isWordChar(t[i - 1]) && !t[i - 1].isWhitespace()) i-- }
        else while (i > 0 && isWordChar(t[i - 1])) i--
    }
    return t.length - i
}

internal fun GlassIME.deleteWordBack() {
    val t = textBefore(64)
    val n = tailWords(t, 1).coerceAtLeast(1)
    if (boxOn) { bx.ed.deleteBefore(n); bx.refresh() } else currentInputConnection?.deleteSurroundingText(n, 0)
}

/**
 * Where the cursor is right now, asked from the editor. The position from onUpdateSelection can be a few
 * keystrokes old (editors report late), and selecting from a stale spot lands in the middle of the sentence.
 * With a selection already there, the text before the cursor ends at its start, so that is the anchor.
 */
internal fun GlassIME.liveCursor(ic: android.view.inputmethod.InputConnection): Int {
    val et = runCatching { ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0) }.getOrNull()
    return if (et != null && et.selectionStart >= 0) et.startOffset + minOf(et.selectionStart, et.selectionEnd) else minOf(selStart, selEnd)
}

/**
 * Moves the cursor [n] characters in the order the text is written: -1 is back (towards the start), +1 forward. Done by
 * position, not with the arrow keys, which move to the left or right on screen and so go the wrong way in Arabic.
 */
internal fun GlassIME.moveCursorBy(n: Int) {
    if (boxOn) { bx.ed.moveBy(n); bx.refreshCaret(); return }
    val ic = currentInputConnection ?: return
    lastCorrection = null
    val at = liveCursor(ic)
    // one character is one code point: an emoji is two UTF-16 units, and the cursor must never stop between them
    val step = if (n > 0) {
        val after = ic.getTextAfterCursor(2, 0)?.toString().orEmpty()
        if (after.isEmpty()) return
        Character.charCount(after.codePointAt(0))
    } else {
        val before = ic.getTextBeforeCursor(2, 0)?.toString().orEmpty()
        if (before.isEmpty()) return
        -Character.charCount(before.codePointBefore(before.length))
    }
    val to = (at + step).coerceAtLeast(0)
    ic.setSelection(to, to)
}

internal fun GlassIME.isNumberField(): Boolean {
    val cls = (currentInputEditorInfo?.inputType ?: 0) and InputType.TYPE_MASK_CLASS
    return cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE
}

internal fun GlassIME.password(): Boolean {
    val t = currentInputEditorInfo?.inputType ?: return false
    return isPasswordType(t)
}

/** Text passwords and numeric PINs: nothing typed there is learned or suggested. */
internal fun GlassIME.isPasswordType(t: Int): Boolean {
    val v = t and InputType.TYPE_MASK_VARIATION
    return when (t and InputType.TYPE_MASK_CLASS) {
        InputType.TYPE_CLASS_TEXT -> v in setOf(InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)
        InputType.TYPE_CLASS_NUMBER -> v == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        else -> false
    }
}

/** Incognito (by hand, or a private field): nothing learned, nothing sent anywhere. */
internal fun GlassIME.privateMode() = incognito || autoIncognito

/** Words, numbers and emoji habits are learned unless private, or learning is switched off in the privacy settings. */
internal fun GlassIME.learning() = !privateMode() && !noLearnField && prefs.getBoolean(Prefs.LEARN, true)

/**
 * Arabic ١٢٣ or English 123 on the number row and pad, as chosen. Number, phone and date fields always get 0-9: many
 * apps and their servers refuse Arabic-Indic digits in a phone number, a code or an amount.
 */
internal fun GlassIME.digitsStyle(): String {
    val cls = (currentInputEditorInfo?.inputType ?: 0) and InputType.TYPE_MASK_CLASS
    if (cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE || cls == InputType.TYPE_CLASS_DATETIME) return "en"
    return prefs.getString(Prefs.DIGITS, "ar") ?: "ar"
}
