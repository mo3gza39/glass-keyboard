package com.glass.keyboard

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings

/**
 * The keyboard's own spell checker ([GlassSpellChecker]) and how it gets chosen. Why it exists: on phones whose only system
 * language is English, the phone's checker (often Gboard's) checks every text field as English and underlines Arabic words
 * red, whatever the keyboard is. A spell checker is chosen in the phone's settings, and an app may only change that
 * setting when the user has granted it once with adb ([canWrite]).
 */
object SpellSetup {
    const val ADB_COMMAND = "adb shell pm grant com.glass.keyboard android.permission.WRITE_SECURE_SETTINGS"

    fun id(ctx: Context): String = ComponentName(ctx, GlassSpellChecker::class.java).flattenToString()

    fun canWrite(ctx: Context) = ctx.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED

    /** True when the phone's current spell checker is ours. */
    fun isOurs(ctx: Context): Boolean = runCatching {
        val tsm = ctx.getSystemService(android.view.textservice.TextServicesManager::class.java)
        @Suppress("DEPRECATION") tsm?.currentSpellCheckerInfo?.packageName == ctx.packageName
    }.getOrElse { runCatching { Settings.Secure.getString(ctx.contentResolver, "selected_spell_checker")?.startsWith(ctx.packageName) == true }.getOrDefault(false) }

    /** Picks our spell checker (and switches the system's spell checking on). Needs [canWrite]; false when it did not work. */
    fun select(ctx: Context): Boolean {
        if (!canWrite(ctx)) return false
        return runCatching {
            val r = ctx.contentResolver
            Settings.Secure.putString(r, "selected_spell_checker", id(ctx))
            Settings.Secure.putInt(r, "selected_spell_checker_subtype", 0)   // "use system languages"
            Settings.Secure.putInt(r, "spell_checker_enabled", 1)
            true
        }.getOrDefault(false)
    }
}
