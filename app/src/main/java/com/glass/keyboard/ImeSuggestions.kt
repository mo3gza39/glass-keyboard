package com.glass.keyboard

import android.os.SystemClock
import android.widget.Toast

/* The suggestion strip and auto-correct: what the three slots show, what a tap on one writes, what space corrects, and the quick commands. */

internal fun GlassIME.computeSuggestions() = withTextContext { computeSuggestionsNow() }

internal fun GlassIME.computeSuggestionsNow() {
    if (root == null) return
    lastComputeAt = SystemClock.uptimeMillis()
    tokenSugg = emptySet(); restoreAround = false
    spacePreview = null; bar.autoSlot = -1
    val d = dict(lang)
    val corr = lastCorrection
    val corrShown = lastDeleted == null && corr != null && textBefore(corr.second.length + 1) == corr.second + " "
    bar.undoWord = if (lastDeleted != null) this.getString(R.string.undo) else if (corrShown) corr!!.first else null
    bar.undoRight = lastDeleted != null
    // after a correction: what you typed (↶) in the first slot, and the two words closest to it beside it
    bar.undoAlts = if (corrShown && corr!!.second.none { it == ' ' }) d.candidates(corr.first, null, 5)
        .filter { !it.equals(corr.first, true) && !it.equals(corr.second, true) }.take(2) else emptyList()
    val cw = currentWord()
    if (taps.size > cw.length) while (taps.size > cw.length) taps.removeAt(taps.size - 1)
    else if (taps.size < cw.length) taps.clear()
    bar.clipOffer = if (clip.offer != null && !boxOn && mode == Mode.KEYS && currentWord().isEmpty() && lastDeleted == null) clip.offer else null
    // a new screenshot: shown when the keyboard opens (and while the field is empty) until it is sent, unless something more
    // pressing is there (an undo, a copied text). Once you type, the strip is the suggestions' again.
    bar.shot = shotOffer != null && bar.clipOffer == null && !boxOn && mode == Mode.KEYS && currentWord().isEmpty() && lastDeleted == null &&
        !privateMode() && (!shotTyped || textBefore(1).isEmpty())
    if (!bar.showSuggestions) return
    if (field == FieldKind.EMAIL && !boxOn) {
        // your addresses first (saved in the settings, then typed before), then the mail domains
        val tail = textBefore(64).takeLastWhile { !it.isWhitespace() }
        val own = EmailSuggest.saved(prefs.getString(Prefs.MY_EMAILS, "")) + (if (privateMode()) emptyList() else tokens.emails(tail, 3))
        val l = EmailSuggest.build(tail, own)
        tokenSugg = l.filter { !it.startsWith("@") }.toSet()
        bar.suggestions = EmailSuggest.slots(l)
        return
    }
    // Fields marked "no suggestions" (browser/search bars) still get word suggestions; only auto-correct is off there.
    if (password() && !boxOn) { bar.suggestions = listOf("", "", ""); return }
    shortcutSugg = emptyMap()
    if (!boxOn && field == FieldKind.TEXT) {
        // a quick command being typed ("/e" → /en)
        val raw = textBefore(64).takeLastWhile { !it.isWhitespace() }
        val cm = if (raw.startsWith("/") && prefs.getBoolean(Prefs.COMMANDS, true))
            (listOf("/fix") + Prefs.ALL_LANGS.map { "/$it" }).filter { it.startsWith(raw.lowercase()) && it != raw.lowercase() }.take(3).associateWith { it }
        else emptyMap()
        val all = cm.entries.take(3).toList()
        if (all.isNotEmpty()) {
            shortcutSugg = all.associate { it.key to it.value }
            bar.suggestions = EmailSuggest.slots(all.map { it.key })
            return
        }
    }
    // Something with digits or symbols in it (a number, a code, an email…): offer what was typed like it before.
    val tok = if (boxOn || privateMode()) "" else currentToken()
    if (tok.isNotEmpty() && !TokenStore.isPlainWord(tok)) {
        val m = tokens.matches(tok, 3)
        if (m.isNotEmpty()) {
            tokenSugg = m.toSet()
            bar.suggestions = listOf(m.getOrElse(1) { "" }, m[0], m.getOrElse(2) { "" })
            return
        }
        // a number with no match: nothing to offer (no next-word guesses in the middle of digits)
        if (currentWord().isEmpty() && tok.any { it.isDigit() }) { bar.suggestions = listOf("", "", ""); return }
    }
    val w = currentWord(); val prev = previousWord(); val prev2 = previousWord2()
    val kw = emojiFor(lang)
    var list: List<String>
    var split: Dictionary.SpaceSplit? = null   // computed once per update: it is a search over the whole word
    // Cursor on (or inside) a word the keyboard corrected earlier, even a sentence ago: look at the whole word.
    // text after the cursor is only read when the cursor could be inside a word the keyboard corrected earlier
    val after = if (boxOn || w.isEmpty() || recentCorrections.isEmpty() || recentCorrections.keys.none { it.startsWith(w) }) ""
        else currentInputConnection?.getTextAfterCursor(32, 0)?.toString()?.takeWhile { isWordChar(it) } ?: ""
    val full = w + after
    val earlier = if (full.isNotEmpty()) recentCorrections[full] else null
    if (earlier != null) restoreAround = true
    if (w.isEmpty() && earlier == null) {
        // Nothing typed yet: what usually comes next, then your most used words, plus your most used emoji.
        val p = d.predictions(prev, 3, prev2).map { d.extend(it) }.toMutableList()   // habits like "شاء الله" come as one suggestion
        if (p.size < 3) p += d.topWords(3 - p.size, p)
        // all three slots are next-word guesses; one becomes an emoji only when the last word has one ("حب" → ❤️)
        val emoji = prev?.let { kw.find(it).firstOrNull() }
        // best in the middle, second where the language starts reading (right for Arabic), third (or the emoji) on the other side
        val third = emoji ?: p.getOrElse(2) { "" }
        // something was just deleted: ↶ takes the first slot only, and the two best guesses stay beside it
        if (lastDeleted != null) bar.undoAlts = p.filter { it.isNotBlank() }.take(2)
        list = if (layoutLang == "ar") listOf(third, p.getOrElse(0) { "" }, p.getOrElse(1) { "" })
        else listOf(p.getOrElse(1) { "" }, p.getOrElse(0) { "" }, third)
    } else {
        val typedWord = if (earlier != null) full else w
        var c = d.candidates(typedWord, prev, 3, prev2, if (earlier == null) taps else emptyList())
        // merged languages: their suggestions are mixed in, one after another, so the best of each language shows
        val others = mergedDicts()
        if (others.isNotEmpty()) {
            val extra = others.map { it.candidates(typedWord, null, 2) }
            val mixed = ArrayList<String>()
            for (i in 0 until 3) { c.getOrNull(i)?.let { mixed += it }; for (e in extra) e.getOrNull(i)?.let { mixed += it } }
            c = mixed.distinctBy { it.lowercase() }.take(3)
        }
        val original = earlier
        val emoji = kw.find(if (earlier != null) full else w).firstOrNull()
        val sc = if (earlier != null) null else correctionFor(w, prev, prev2)
        // a missing space is only looked for when there is no spelling fix, and never on a word corrected earlier
        split = if (earlier == null) splitFor(w) else null
        val sp = if (sc != null && sc != w) null else split
        if (earlier == null) {
            // what space will write, remembered with the touches it came from: space writes exactly this
            val out = if (sc != null && sc != w) sc else sp?.takeIf { it.auto }?.text
            spacePreview = SpacePreview(w, out, if (out != null && out == sp?.text) sp else null, taps.size)
            if (out != null) bar.autoSlot = 1   // the middle is marked: space will change the word to it
        }
        list = when {
            // the middle is what space will write: the word with its space put in
            sp != null && sp.auto -> listOf("\"$w\"", sp.text, emoji ?: c.firstOrNull { it != w } ?: "")
            // the middle is always what space will write
            original == null && sc != null && sc != w -> listOf("\"$w\"", sc, emoji ?: c.firstOrNull { it != sc && it != w } ?: "")
            // back on a word the keyboard corrected: offer what you originally typed, in the middle
            original != null -> listOf(c.firstOrNull { it != full && it != original } ?: "", "\"$original\"", emoji ?: full)
            c.isEmpty() -> listOf("", w, emoji ?: "")
            // sc is that same correction when auto-correct is on; only with it off is it asked for here (once per update)
            c[0] != w && c.none { it == w } && (if (autoCorrectOn()) sc == null else d.correction(w, prev, prev2) == null) ->
                // a word that only continues what was typed ("hel" → "hello") stays in the middle; a different word is only
                // offered beside it, because space keeps the word as typed and the middle showed something space doesn't write
                if (c[0].startsWith(w, ignoreCase = true)) listOf("\"$w\"", c[0], emoji ?: c.getOrElse(1) { "" })
                else listOf(c[0], "\"$w\"", emoji ?: c.getOrElse(1) { "" })
            else -> listOf(c.getOrElse(1) { "" }, d.extend(c[0]), emoji ?: c.getOrElse(2) { "" })
        }
    }
    // letters that start something saved with symbols in it ("c++", "abc123"): it takes the emoji slot
    val spOnly = split?.takeIf { !it.auto }
    if (spOnly != null && spOnly.text !in list) {
        list = when {
            list[0].isEmpty() -> listOf(spOnly.text, list[1], list[2])
            list[2].isEmpty() -> listOf(list[0], list[1], spOnly.text)
            else -> listOf(spOnly.text, list[1], list[2])
        }
    }
    val tm = if (tok.isNotEmpty() && w == tok) tokens.matches(w, 1).firstOrNull() else null
    if (tm != null && w.isNotEmpty() && !restoreAround) { tokenSugg = setOf(tm); bar.suggestions = listOf(list[0], list[1], tm) }
    else bar.suggestions = list
}

internal fun GlassIME.handleSuggestion(index: Int, word: String) {
    if (word.isBlank()) return
    sounds.play('k')
    lastKeyAt = SystemClock.uptimeMillis(); lastSpaceTime = 0L   // the "word " it writes has its own space: the next space is not a double space
    val verbatim = word.length > 2 && word.startsWith("\"") && word.endsWith("\"")
    val w = if (verbatim) word.substring(1, word.length - 1) else word
    val lc = lastCorrection
    if (lc != null && word in bar.undoAlts && textBefore(lc.second.length + 1) == lc.second + " ") {
        // one of the words offered beside what you typed: it takes the corrected word's place
        replaceBefore(lc.second.length + 1, "$w ")
        recentCorrections.remove(lc.second); recentCorrections[w] = lc.first
        if (learning()) withTextContext { dict(lang).learn(w, previousWord2(), 2) }
        lastCorrection = null; taps.clear(); lastAutoSpace = true
        updateShiftAuto(); updateSuggestions(); return
    }
    if (w in tokenSugg) { acceptToken(w); return }
    shortcutSugg[word]?.let { k ->
        // the trigger or command is completed, then run as if space was pressed
        val raw = textBefore(64).takeLastWhile { !it.isWhitespace() }
        replaceBefore(raw.length, k)
        if (!runShortcut()) commit(" ")
        updateShiftAuto(); updateSuggestions(); return
    }
    val isEmoji = Character.isSurrogate(w[0]) || Character.getType(w.codePointAt(0)) == Character.OTHER_SYMBOL.toInt()
    if (isEmoji) {
        // no space typed yet: the emoji takes the word's place; after a space the word stays and the emoji follows it
        val typed = currentWord()
        if (typed.isNotEmpty()) { replaceBefore(typed.length, w); taps.clear(); lastCorrection = null }
        else commit(w)
        EmojiHistory.used(prefs, w, learning()); if (learning()) Stats.emoji(); updateShiftAuto(); updateSuggestions(); return
    }
    if (field == FieldKind.EMAIL && w.startsWith("@")) {
        // the domain replaces whatever was typed after the @ ("ali@gm" → "ali@gmail.com")
        val tail = textBefore(64).takeLastWhile { !it.isWhitespace() }
        val at = tail.lastIndexOf('@')
        if (at >= 0) replaceBefore(tail.length - at, w) else commit(w)
        updateSuggestions(); return
    }
    val cur = currentWord(); val prev = previousWord(); val prev2 = previousWord2()
    if (restoreAround) {
        // on an earlier corrected word: replace all of it (letters after the cursor too), no extra space
        val tail = currentInputConnection?.getTextAfterCursor(32, 0)?.toString()?.takeWhile { isWordChar(it) } ?: ""
        recentCorrections.remove(cur + tail)
        currentInputConnection?.let { it.beginBatchEdit(); it.deleteSurroundingText(cur.length, tail.length); it.commitText(w, 1); it.endBatchEdit() }
        taps.clear(); lastDeleted = null; lastCorrection = null; lastAutoSpace = false
        if (learning()) dict(lang).learn(w, prev, 2, prev2)
        updateShiftAuto(); updateSuggestions(); return
    }
    val ic = if (boxOn) null else currentInputConnection
    val afterText = ic?.getTextAfterCursor(32, 0)?.toString().orEmpty()
    // Always write "word ". If a space already follows, delete that one: the cursor ends up after the space with no
    // arrow-key event, which moves the wrong way in right-to-left text and threw the cursor into the middle of the text.
    // the space after the word can be turned off in the settings (a space already there is then kept as it is)
    val addSpace = prefs.getBoolean(Prefs.SPACE_AFTER_PICK, true)
    val out = if (addSpace) "$w " else w
    if (ic != null && afterText.isNotEmpty()) {
        // in the middle of the text: the whole word is replaced (its letters after the cursor too) and the cursor is put
        // right after it, where you were, whatever the app does with the cursor on its own
        val tail = afterText.takeWhile { isWordChar(it) }
        val start = liveCursor(ic) - cur.length
        ic.beginBatchEdit()
        ic.deleteSurroundingText(cur.length, tail.length + if (addSpace && afterText.drop(tail.length).startsWith(" ")) 1 else 0)
        ic.commitText(out, 1)
        if (start >= 0) ic.setSelection(start + out.length, start + out.length)
        ic.endBatchEdit()
    } else replaceBefore(cur.length, out)
    recentCorrections.remove(cur)
    if (learning()) { Stats.picked(w.length - cur.length); Stats.word() }
    taps.clear(); lastDeleted = null
    if (learning()) {
        // a phrase suggestion ("شاء الله") teaches each of its words, in order
        var p1 = prev; var p2 = prev2
        for (part in w.split(' ').filter { it.isNotEmpty() }) { dict(lang).learn(part, p1, if (verbatim) 2 else 1, p2); p2 = p1; p1 = part }
    }
    lastCorrection = null; lastAutoSpace = addSpace
    updateShiftAuto(); updateSuggestions()
}

/** The word a held-down suggestion stands for, or null when it is not a word that can be removed (emoji, a shortcut, a number…). */
internal fun GlassIME.removableWord(shown: String): String? {
    if (shown.isBlank() || shown in shortcutSugg || shown in tokenSugg) return null
    val c = shown.codePointAt(0)
    if (Character.isSurrogate(shown[0]) || Character.getType(c) == Character.OTHER_SYMBOL.toInt()) return null
    val w = shown.removeSurrounding("\"").trim()
    // a phrase ("شاء الله") is removed by its first word, the one that was predicted
    return w.split(' ').firstOrNull()?.takeIf { it.any { ch -> ch.isLetter() } }
}

/** A suggestion was held down: the strip asks whether to remove it (like SwiftKey). */
internal fun GlassIME.askRemoveSuggestion(shown: String) {
    val w = removableWord(shown) ?: return
    pendingRemove = w
    bar.removeAsk = w
}

/** Remove: never suggested again in this language (and forgotten if it was learned). ✕: nothing changes. */
internal fun GlassIME.answerRemoveSuggestion(remove: Boolean) {
    val w = pendingRemove
    pendingRemove = null; bar.removeAsk = null
    if (remove && w != null) {
        dict(lang).hide(w)
        Toast.makeText(this, getString(R.string.suggestion_removed, w), Toast.LENGTH_SHORT).show()
    }
    updateSuggestions()
}

internal fun GlassIME.acceptToken(t: String) {
    lastSpaceTime = 0L
    val cur = currentToken()
    // number and web fields: no trailing space after a number or address
    val space = field == FieldKind.TEXT && !isNumberField()
    replaceBefore(cur.length, if (space) "$t " else t)
    if (learning()) tokens.learn(t)
    taps.clear(); lastDeleted = null; lastCorrection = null; lastAutoSpace = space
    updateShiftAuto(); updateSuggestions()
}

internal fun GlassIME.undoCorrection() {
    lastDeleted?.let { commit(it); lastDeleted = null; taps.clear(); updateSuggestions(); return }
    val c = lastCorrection ?: return
    replaceBefore(c.second.length + 1, c.first)
    if (learning()) Stats.undone()
    // the words before it, not null: null teaches the word as the first one of a sentence
    if (learning()) withTextContext { dict(lang).learn(c.first, previousWord(), 2, previousWord2()) }
    recentCorrections.remove(c.second)
    lastCorrection = null; updateSuggestions()
}

/** A missing space inside [w] ("howare" -> "how are"), when the keyboard is allowed to correct here. */
internal fun GlassIME.autoCorrectOn() = !(page != 0 || noCorrect || !prefs.getBoolean(Prefs.AUTOCORRECT, true) || !prefs.getBoolean(Prefs.autocorrectKey(lang), true))

/**
 * The second language merged with English (settings: Eng/Español, Eng/Deutsch, Eng/Français), while typing English: its words
 * are suggested too and are never "corrected". Empty otherwise.
 */
internal fun GlassIME.mergedDicts(): List<Dictionary> {
    val second = Prefs.second(prefs)
    return if (lang == "en" && second.isNotEmpty()) listOf(dict(second)) else emptyList()
}

/** True when [w] is a real word of one of the merged languages. */
internal fun GlassIME.knownElsewhere(w: String) = mergedDicts().any { it.knows(w) }

internal fun GlassIME.splitFor(w: String): Dictionary.SpaceSplit? {
    if (!autoCorrectOn() || 'ـ' in w || knownElsewhere(w)) return null
    return dict(lang).spaceSplit(w)
}

/** What space would turn [w] into: touch-aware first, then spelling edits. */
internal fun GlassIME.correctionFor(w: String, prev: String?, prev2: String? = null): String? {
    // a word stretched on purpose (تـــمام) is left as typed
    if (!autoCorrectOn() || 'ـ' in w || knownElsewhere(w)) return null
    val d = dict(lang)
    if (taps.size == w.length && taps.isNotEmpty()) d.spatialCorrection(w, taps, prev)?.let { return it }
    return d.correction(w, prev, prev2)
}

internal fun GlassIME.autocorrectCurrent() = withTextContext { autocorrectNow() }

/**
 * Enter finishes the last word like space does: it is corrected (in ordinary text) and learned. In a search or address field,
 * and inside a word, nothing is changed: what is there is exactly what is searched for. The keyboard's own boxes are left alone.
 */
internal fun GlassIME.finishLastWord() {
    if (boxOn) return
    val info = currentInputEditorInfo ?: return
    if (currentInputConnection?.getTextAfterCursor(1, 0)?.firstOrNull()?.let { isWordChar(it) } == true) { taps.clear(); return }
    val action = info.imeOptions and android.view.inputmethod.EditorInfo.IME_MASK_ACTION
    val lookup = action == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH || action == android.view.inputmethod.EditorInfo.IME_ACTION_GO
    withTextContext { autocorrectNow(change = field == FieldKind.TEXT && !lookup) }
}

/** [change] false: the word is only counted and learned as typed. */
internal fun GlassIME.autocorrectNow(change: Boolean = true) {
    val w = currentWord()
    if (w.isEmpty()) return
    val d = dict(lang); val prev = previousWord(); val prev2 = previousWord2()
    // the strip already worked out what space does to this word: the same answer is used (see SpacePreview)
    val pv = spacePreview?.takeIf { it.word == w && it.taps == taps.size }
    spacePreview = null
    val c = if (!change) null else if (pv != null) pv.out?.takeIf { pv.split == null } else correctionFor(w, prev, prev2)
    taps.clear()
    if (learning()) Stats.word()
    if (c != null && c != w) {
        if (learning()) Stats.correction()
        replaceBefore(w.length, c)
        lastCorrection = w to c
        firstCorrectionTip()
        recentCorrections[c] = w
        if (learning()) d.learn(c, prev, 1, prev2)
    } else {
        val sp = if (!change) null else if (pv != null) pv.split else splitFor(w)?.takeIf { it.auto }
        if (sp != null) {
            if (learning()) Stats.correction()
            // "howare" + space -> "how are ": the missing space is put in; the delete key brings the original back
            replaceBefore(w.length, sp.text)
            lastCorrection = w to sp.text
            recentCorrections[sp.text] = w
            if (learning()) { var p1 = prev; var p2 = prev2; for (part in sp.words) { d.learn(part, p1, 1, p2); p2 = p1; p1 = part } }
        } else {
            lastCorrection = null
            recentCorrections.remove(w)   // typed on purpose now: it is not a word the keyboard changed, so no "restore" offer for it
            if (learning()) d.learn(w, prev, 1, prev2)
        }
    }
}

/** Remember the chunk just typed if it is a number or has digits/symbols in it (letters-only words go to the dictionary). */
internal fun GlassIME.learnToken() = withTextContext { learnTokenNow() }

internal fun GlassIME.learnTokenNow() {
    if (!learning() || password()) return
    val t = TokenStore.clean(textBefore(64).takeLastWhile { !it.isWhitespace() })
    if (TokenStore.learnable(t)) tokens.learn(t)
}

/**
 * Space after a quick command (/en /ar /fix …) runs it on the line before it.
 * Returns true when it handled the space.
 */
internal fun GlassIME.runShortcut(): Boolean {
    if (password()) return false
    val tok = textBefore(64).takeLastWhile { !it.isWhitespace() }
    if (tok.length < 2) return false
    if (boxOn || field != FieldKind.TEXT || !prefs.getBoolean(Prefs.COMMANDS, true)) return false
    val cmd = QuickCommands.parse(tok) ?: return false
    val before = textBefore(4000).dropLast(tok.length)
    val target = QuickCommands.target(before)
    if (target.isBlank()) return false
    // what gets replaced: the line, its trailing spaces and the command
    val seg = before.substringAfterLast('\n') + tok
    val latin = if (lang == "ar") langs.firstOrNull { it != "ar" } ?: "en" else lang
    val src = if (QuickCommands.hasArabic(target)) "ar" else latin
    taps.clear(); lastCorrection = null
    when (cmd) {
        is QuickCommands.Cmd.Fix -> {
            val d = dict(src)
            val fixed = QuickCommands.fixWords(target, ::isWordChar) { w, p -> if ('ـ' in w || d.knows(w)) null else d.correction(w, p) }
            replaceBefore(seg.length, "$fixed ")
        }
        is QuickCommands.Cmd.To -> {
            if (cmd.lang == src) { replaceBefore(seg.length, "$target "); return true }
            Toast.makeText(this, this.getString(R.string.translating), Toast.LENGTH_SHORT).show()
            // the space waits for the translation; if the text changed meanwhile, nothing is touched
            Translate.translate(this, src, cmd.lang, target, prefs.getBoolean(Prefs.TR_ONLINE, Prefs.TR_ONLINE_DEFAULT) && !privateMode()) { res, needsModel ->
                val now = currentInputConnection?.getTextBeforeCursor(seg.length, 0)?.toString()
                if (res.isNullOrBlank() || now != seg) {
                    if (res.isNullOrBlank()) Toast.makeText(this, this.getString(if (needsModel) R.string.language_not_downloaded_yet_it_downloads else R.string.translation_isn_t_working_right_now), Toast.LENGTH_SHORT).show()
                    return@translate
                }
                replaceBefore(seg.length, "$res ")
                updateShiftAuto(); updateSuggestions()
            }
        }
    }
    return true
}

/**
 * The first correction ever: the strip explains "one letter back" for a few seconds (a ring glows around it on the bar),
 * then the suggestions come back. Shown once.
 */
internal fun GlassIME.firstCorrectionTip() {
    if (prefs.getBoolean(Prefs.TIP_LEFT, false) || privateMode()) return
    prefs.edit().putBoolean(Prefs.TIP_LEFT, true).apply()
    val onBar = bar.tools.any { it.id == "left" }
    bar.tip = getString(if (onBar) R.string.tip_left_bar else R.string.tip_left_more)
    bar.ringTool = if (onBar) "left" else null
    bar.postDelayed({ endTip() }, 6000)
}

/** The tip goes (time's up, or you typed on). */
internal fun GlassIME.endTip() {
    if (bar.tip == null && bar.ringTool == null) return
    bar.tip = null; bar.ringTool = null
}
