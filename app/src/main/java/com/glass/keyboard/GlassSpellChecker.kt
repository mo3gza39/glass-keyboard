package com.glass.keyboard

import android.service.textservice.SpellCheckerService
import android.view.textservice.SuggestionsInfo
import android.view.textservice.TextInfo

/**
 * The keyboard's own spell checker. Phones whose spell checker has no Arabic check Arabic text with the phone's language,
 * and every word gets a red line. Chosen once in the phone's settings (Spell checker -> Glass Keyboard), this one checks
 * with the keyboard's dictionaries: Egyptian and standard Arabic words, prefixes and suffixes, and the words you typed are
 * right. A word is underlined only when it is not known and a word one letter away is: a likely typo, with suggestions.
 */
class GlassSpellChecker : SpellCheckerService() {
    companion object {
        /** True for a word with any Arabic-script letter in it: such words are never marked. */
        fun hasArabic(w: String) = w.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.ARABIC }
    }

    override fun createSession(): Session = object : Session() {
        private var dict: Dictionary? = null

        override fun onCreate() {
            val l = (locale ?: "").substringBefore('_').lowercase()
            dict = Lexicon.get(this@GlassSpellChecker, if (l in Prefs.ALL_LANGS) l else "en")
        }

        override fun onGetSuggestions(textInfo: TextInfo?, suggestionsLimit: Int): SuggestionsInfo {
            val w = textInfo?.text?.trim().orEmpty()
            val d = dict
            // Arabic is never marked: the word list can't hold every dialect word and a red line under a correct word is worse
            // than a missed typo. Only Latin-script languages (English, French, Spanish, German) get typo marks.
            val ok = hasArabic(w) || d == null || d.looksRight(w)
            val sugg = if (ok) emptyList() else d!!.spellSuggestions(w, suggestionsLimit.coerceIn(1, 5))
            // no suggestion: a name or a word we don't know, not a typo we can fix, so no line under it
            val attrs = if (ok || sugg.isEmpty()) SuggestionsInfo.RESULT_ATTR_IN_THE_DICTIONARY else SuggestionsInfo.RESULT_ATTR_LOOKS_LIKE_TYPO
            return SuggestionsInfo(attrs, sugg.toTypedArray(), textInfo?.cookie ?: 0, textInfo?.sequence ?: 0)
        }
    }
}
