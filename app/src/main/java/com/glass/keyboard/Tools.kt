package com.glass.keyboard

import android.content.SharedPreferences

/** [label]: the button's name (a string resource), shown in the ⋯ panel and on a long press in the toolbar. */
class Tool(val id: String, val icon: Int, val label: Int)

/** Everything the top bar and the ⋯ panel can hold. The bar shows the user's chosen tools, then ⋯. */
object Tools {
    val ALL = listOf(
        Tool("settings", R.drawable.ic_settings, R.string.quick_settings),
        Tool("clip", R.drawable.ic_clipboard, R.string.clipboard),
        Tool("translate", R.drawable.ic_translate, R.string.translation),
        Tool("incognito", R.drawable.ic_incognito, R.string.incognito),
        Tool("emoji", R.drawable.ic_emoji, R.string.emoji_2),
        Tool("switch", R.drawable.ic_keyboard, R.string.switch_keyboard),
        Tool("select_all", R.drawable.ic_select_all, R.string.select_all),
        Tool("copy", R.drawable.ic_copy, R.string.copy),
        Tool("cut", R.drawable.ic_cut, R.string.cut),
        Tool("paste", R.drawable.ic_paste, R.string.paste),
        Tool("undo", R.drawable.ic_undo, R.string.undo),
        Tool("redo", R.drawable.ic_redo, R.string.redo),
        Tool("home", R.drawable.ic_line_start, R.string.line_start),
        Tool("left", R.drawable.ic_left, R.string.character_back),
        Tool("right", R.drawable.ic_right, R.string.character_forward),
        Tool("end", R.drawable.ic_line_end, R.string.line_end),
        Tool("gif", R.drawable.ic_gif, R.string.tool_gif),
        Tool("size", R.drawable.ic_size, R.string.keyboard_size),
        Tool("theme", R.drawable.ic_theme, R.string.change_theme),
        Tool("app_settings", R.drawable.ic_sliders, R.string.all_settings_2),
        Tool("hide", R.drawable.ic_hide, R.string.hide_keyboard),
        Tool("toggle_sugg", R.drawable.ic_chevron, R.string.hide_show_the_suggestion_bar),
        Tool("one_hand", R.drawable.ic_one_hand, R.string.one_handed_mode),
        Tool("calc", R.drawable.ic_calc, R.string.calculator),
        Tool("voice", R.drawable.ic_mic, R.string.voice_typing),
    )
    val MORE = Tool("more", R.drawable.ic_more, R.string.more)
    /** Tools that move the cursor along the text: in right-to-left writing their arrows and effects are the other way round. */
    val DIRECTIONAL = setOf("left", "right", "home", "end")
    val DEFAULT = listOf("settings", "clip", "translate", "left", "emoji", "switch")
    /** The bar before "one letter back" took incognito's place: kept for phones that had the keyboard before, so their bar doesn't change. */
    val OLD_DEFAULT = listOf("settings", "clip", "translate", "incognito", "emoji", "switch")
    const val MAX = 6
    private val byId = ALL.associateBy { it.id }

    fun get(id: String) = byId[id]

    /** Tools that can't work in this build are not offered at all: GIF needs a GIPHY key. */
    fun usable(ctx: android.content.Context, id: String) = when (id) {
        "gif" -> GifKey.get(ctx).isNotEmpty()
        "voice" -> android.speech.SpeechRecognizer.isRecognitionAvailable(ctx)
        else -> true
    }

    fun bar(p: SharedPreferences): List<String> =
        p.getString("toolbar", null)?.split(",")?.filter { it in byId }?.take(MAX) ?: DEFAULT

    /** The order you gave the tools in the ⋯ panel (those not on the bar). */
    fun more(p: SharedPreferences): List<String> = p.getString("more_order", null)?.split(",")?.filter { it in byId } ?: emptyList()

    fun setMore(p: SharedPreferences, ids: List<String>) = p.edit().putString("more_order", ids.joinToString(",")).commit()

    /** An update over an older version that never changed its bar keeps the bar it had. */
    fun keepOldDefault(ctx: android.content.Context, p: SharedPreferences) {
        if (p.contains("toolbar") || p.getBoolean("toolbar_checked", false)) return
        val info = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0) }.getOrNull()
        val updated = info != null && info.lastUpdateTime > info.firstInstallTime + 60_000
        p.edit().putBoolean("toolbar_checked", true).apply { if (updated) putString("toolbar", OLD_DEFAULT.joinToString(",")) }.commit()
    }

    fun setBar(p: SharedPreferences, ids: List<String>) = p.edit().putString("toolbar", ids.joinToString(",")).commit()   // written at once: an update right after must not lose it
}
