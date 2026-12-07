package com.glass.keyboard

/** What fills the area under the toolbar: the letters, or one of the panels. */
internal enum class Mode(
    /** The toolbar button that opens it (it shows as active while the panel is open); null for the letters. */
    val tool: String?
) {
    KEYS(null), EMOJI("emoji"), CLIP("clip"), QUICK_SETTINGS("settings"), GIF("gif"), SIZE("size"), MORE("more"), CALC("calc"), VOICE("voice");

    companion object {
        /** The panel a toolbar button opens, or null when the button does something else. */
        fun forTool(id: String) = entries.firstOrNull { it.tool == id }
    }
}

/** The kind of field being typed in. Email and web-address fields get the Latin letters, no auto-correct and no shortcuts. */
internal enum class FieldKind { TEXT, EMAIL, URL }

/**
 * What the field asks for, read from its input type and its enter action: the kind of field, whether auto-correct
 * belongs there, and the icon on the enter key.
 */
internal object Fields {
    fun kind(inputType: Int): FieldKind {
        val cls = inputType and android.text.InputType.TYPE_MASK_CLASS
        val v = inputType and android.text.InputType.TYPE_MASK_VARIATION
        if (cls != android.text.InputType.TYPE_CLASS_TEXT) return FieldKind.TEXT
        return when (v) {
            android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, android.text.InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS -> FieldKind.EMAIL
            android.text.InputType.TYPE_TEXT_VARIATION_URI -> FieldKind.URL
            else -> FieldKind.TEXT
        }
    }

    /**
     * Fields where a "correction" does harm: names (yours, a contact's), addresses, the field's own "no suggestions"
     * flag, and filters/search lists (an app name or a contact typed to find it). Suggestions still show there.
     */
    fun noAutoCorrect(inputType: Int): Boolean {
        val cls = inputType and android.text.InputType.TYPE_MASK_CLASS
        val v = inputType and android.text.InputType.TYPE_MASK_VARIATION
        if ((inputType and android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0) return true
        return cls == android.text.InputType.TYPE_CLASS_TEXT && v in setOf(
            android.text.InputType.TYPE_TEXT_VARIATION_PERSON_NAME, android.text.InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS,
            android.text.InputType.TYPE_TEXT_VARIATION_FILTER, android.text.InputType.TYPE_TEXT_VARIATION_PHONETIC)
    }

    /** The enter key's icon for the field's action: search, send / go, next field, done, or a new line. */
    fun enterIcon(action: Int, noAction: Boolean): Int = when {
        noAction -> R.drawable.ic_enter
        action == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH -> R.drawable.ic_search
        action == android.view.inputmethod.EditorInfo.IME_ACTION_SEND || action == android.view.inputmethod.EditorInfo.IME_ACTION_GO -> R.drawable.ic_send
        action == android.view.inputmethod.EditorInfo.IME_ACTION_NEXT -> R.drawable.ic_next
        action == android.view.inputmethod.EditorInfo.IME_ACTION_DONE -> R.drawable.ic_done
        else -> R.drawable.ic_enter
    }
}

/**
 * The word being typed and what space will turn it into, as worked out for the suggestion strip: [out] is the corrected
 * word or the words with the missing space put in, null when space keeps the word as typed. [taps] is how many touches
 * it was worked out from. Space uses this instead of working it out again, so it always writes what the strip showed;
 * the second computation could come out differently (other touches, a word learned in between) and space then wrote a
 * word that was never on the screen.
 */
internal class SpacePreview(val word: String, val out: String?, val split: Dictionary.SpaceSplit?, val taps: Int)
