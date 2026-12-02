package com.glass.keyboard

/** The settings pages, in the order of the tiles: title, tile icon, and the line under the title (Arabic, looked up for the phone's language). */
enum class SettingsPage(val title: String, val icon: Int, val sub: String) {
    LOOK("الشكل", R.drawable.ic_theme, "الثيم، الخلفية الزجاجية، معاينة الحروف"),
    LANGUAGES("اللغات", R.drawable.ic_globe, "اللغات المفعّلة، شكل الحروف، القواميس"),
    TYPING("التصحيح والتوقع", R.drawable.ic_edit, "التصحيح التلقائي، الاقتراحات، الملء التلقائي"),
    CLIPBOARD("الحافظة", R.drawable.ic_clipboard, "أقسام، بحث، تثبيت، مدة الحفظ"),
    SHORTCUTS("الاختصارات", R.drawable.ic_sliders, "اختصارات النص، إيميلاتك، الأوامر السريعة"),
    GESTURES("السحب والإيماءات", R.drawable.ic_keyboard, "السحب على المسافة، التراك باد، سحب المسح"),
    SOUND("الصوت والاهتزاز", R.drawable.ic_sound, "صوت Modern أو كلاسيك، العلو، الاهتزاز"),
    EMOJI("الإيموجي", R.drawable.ic_emoji, "خطوط الإيموجي"),
    TRANSLATION("الترجمة", R.drawable.ic_translate, "تنزيل اللغات للترجمة من غير نت"),
    PRIVACY("الخصوصية", R.drawable.ic_shield, "التعلّم، تصدير ومسح بياناتك"),
    ABOUT("عن التطبيق", R.drawable.ic_info, "الإصدار والمصادر");

    companion object {
        /** The page saved by its name (rotation, or the keyboard opening a page); null for the main page or an unknown name. */
        fun from(name: String?) = entries.firstOrNull { it.name == name }
    }
}
