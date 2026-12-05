package com.glass.keyboard

/** The settings pages, in the order of the tiles: title, tile icon, and the line under the title (string resources). */
enum class SettingsPage(val title: Int, val icon: Int, val sub: Int, val tile: Boolean = true) {
    LOOK(R.string.look, R.drawable.ic_theme, R.string.theme_glass_background_key_preview),
    LANGUAGES(R.string.languages, R.drawable.ic_globe, R.string.active_languages_letter_layout_dictionaries),
    TYPING(R.string.correction_prediction, R.drawable.ic_edit, R.string.auto_correct_suggestions_autofill),
    CLIPBOARD(R.string.clipboard, R.drawable.ic_clipboard, R.string.sections_search_pinning_keep_time),
    SHORTCUTS(R.string.shortcuts, R.drawable.ic_sliders, R.string.text_shortcuts_your_emails_quick_commands),
    GESTURES(R.string.swipes_gestures, R.drawable.ic_keyboard, R.string.space_swipe_trackpad_backspace_swipe),
    SOUND(R.string.sound_vibration, R.drawable.ic_sound, R.string.modern_or_classic_sound_volume_vibration),
    EMOJI(R.string.emoji, R.drawable.ic_emoji, R.string.emoji_fonts),
    TRANSLATION(R.string.translation, R.drawable.ic_translate, R.string.download_languages_to_translate_offline),
    APP_MODES(R.string.app_modes, R.drawable.ic_apps, R.string.app_modes_sub),
    STATS(R.string.typing_stats, R.drawable.ic_stats, R.string.typing_stats_sub),
    PRIVACY(R.string.privacy, R.drawable.ic_shield, R.string.learning_export_and_delete_your_data),
    ABOUT(R.string.about, R.drawable.ic_info, R.string.version_and_sources),
    // inner pages, reached from a row of another page (no tile of their own)
    LEARNED(R.string.learned_words, R.drawable.ic_edit, R.string.learned_words_sub, tile = false),
    NETLOG(R.string.network_activity, R.drawable.ic_shield, R.string.network_activity_sub, tile = false);

    /** Where back goes from this page: the page its row is on, or the main page (null). */
    val parent: SettingsPage? get() = when (this) { LEARNED -> TYPING; NETLOG -> PRIVACY; else -> null }

    companion object {
        /** The page saved by its name (rotation, or the keyboard opening a page); null for the main page or an unknown name. */
        fun from(name: String?) = entries.firstOrNull { it.name == name }
    }
}
