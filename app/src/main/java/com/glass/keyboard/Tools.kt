package com.glass.keyboard

import android.content.SharedPreferences

class Tool(val id: String, val icon: Int, val label: String)

/** Everything the top bar and the ⋯ panel can hold. The bar shows the user's chosen tools, then ⋯. */
object Tools {
    val ALL = listOf(
        Tool("settings", R.drawable.ic_settings, "إعدادات سريعة"),
        Tool("clip", R.drawable.ic_clipboard, "الحافظة"),
        Tool("translate", R.drawable.ic_translate, "الترجمة"),
        Tool("incognito", R.drawable.ic_incognito, "التخفي"),
        Tool("emoji", R.drawable.ic_emoji, "إيموجي"),
        Tool("switch", R.drawable.ic_keyboard, "تغيير الكيبورد"),
        Tool("select_all", R.drawable.ic_select_all, "تحديد الكل"),
        Tool("copy", R.drawable.ic_copy, "نسخ"),
        Tool("cut", R.drawable.ic_cut, "قص"),
        Tool("paste", R.drawable.ic_paste, "لصق"),
        Tool("undo", R.drawable.ic_undo, "تراجع"),
        Tool("redo", R.drawable.ic_redo, "إعادة"),
        Tool("home", R.drawable.ic_line_start, "أول السطر"),
        Tool("left", R.drawable.ic_left, "حرف لورا"),
        Tool("right", R.drawable.ic_right, "حرف لقدام"),
        Tool("end", R.drawable.ic_line_end, "آخر السطر"),
        Tool("gif", R.drawable.ic_gif, "GIF"),
        Tool("size", R.drawable.ic_size, "حجم الكيبورد"),
        Tool("theme", R.drawable.ic_theme, "غيّر الثيم"),
        Tool("app_settings", R.drawable.ic_sliders, "كل الإعدادات"),
        Tool("hide", R.drawable.ic_hide, "إخفاء الكيبورد"),
        Tool("toggle_sugg", R.drawable.ic_chevron, "إخفاء/إظهار شريط الاقتراحات"),
    )
    val MORE = Tool("more", R.drawable.ic_more, "المزيد")
    /** Tools that move the cursor along the text: in right-to-left writing their arrows and effects are the other way round. */
    val DIRECTIONAL = setOf("left", "right", "home", "end")
    val DEFAULT = listOf("settings", "clip", "translate", "incognito", "emoji", "switch")
    const val MAX = 6
    private val byId = ALL.associateBy { it.id }

    fun get(id: String) = byId[id]

    /** Tools that can't work in this build are not offered at all: GIF needs a GIPHY key. */
    fun usable(ctx: android.content.Context, id: String) = id != "gif" || GifKey.get(ctx).isNotEmpty()

    fun bar(p: SharedPreferences): List<String> =
        p.getString("toolbar", null)?.split(",")?.filter { it in byId }?.take(MAX) ?: DEFAULT

    fun setBar(p: SharedPreferences, ids: List<String>) = p.edit().putString("toolbar", ids.joinToString(",")).apply()
}
