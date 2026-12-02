package com.glass.keyboard

import android.content.Context
import android.view.View

/**
 * The language of the keyboard's own screens. The texts themselves are Android string resources (res/values*:
 * English as the default for any phone language the app doesn't have, plus Arabic, French, Spanish and German);
 * this only says which way the screens are laid out: right to left for Arabic.
 */
object L {
    fun lang(ctx: Context): String {
        val l = ctx.resources.configuration.locales[0].language
        return if (l in Prefs.ALL_LANGS) l else "en"
    }

    fun isRtl(ctx: Context) = lang(ctx) == "ar"
    fun dir(ctx: Context) = if (isRtl(ctx)) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
}
