package com.glass.keyboard

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

/**
 * Per-app modes: what the keyboard does in one app. Each app can have
 *  - a language it always opens in (WhatsApp in Arabic, Gmail in English),
 *  - incognito by itself (nothing learned, nothing sent anywhere),
 *  - auto-correct off (a code editor, a terminal, a game chat).
 * With "remember the language in each app" on, an app without a fixed language opens in the one you last used there.
 *
 * All of it is kept in the keyboard's own settings, on the phone. The list of apps to choose from is the apps you typed
 * in lately; nothing else about them is kept.
 */
object AppModes {
    class Mode(val lang: String = "", val incognito: Boolean = false, val noCorrect: Boolean = false) {
        val isDefault get() = lang.isEmpty() && !incognito && !noCorrect
        fun json(): JSONObject = JSONObject().apply { if (lang.isNotEmpty()) put("l", lang); if (incognito) put("i", true); if (noCorrect) put("c", true) }
        fun copy(lang: String = this.lang, incognito: Boolean = this.incognito, noCorrect: Boolean = this.noCorrect) = Mode(lang, incognito, noCorrect)
    }

    const val KEY = "app_modes"            // {"com.whatsapp": {"l":"ar","i":true,"c":true}, …}
    const val RECENT = "recent_apps"       // the apps typed in lately, newest first
    const val LAST_LANG = "app_last_lang"  // {"com.whatsapp":"ar", …}: the language you last used in each app
    const val REMEMBER = "app_remember_lang"
    const val MAX_RECENT = 24

    private fun obj(p: SharedPreferences, key: String) = runCatching { JSONObject(p.getString(key, null) ?: "{}") }.getOrElse { JSONObject() }

    fun get(p: SharedPreferences, pkg: String?): Mode {
        if (pkg.isNullOrEmpty()) return Mode()
        val o = obj(p, KEY).optJSONObject(pkg) ?: return Mode()
        return Mode(o.optString("l", "").takeIf { it in Prefs.ALL_LANGS } ?: "", o.optBoolean("i", false), o.optBoolean("c", false))
    }

    fun set(p: SharedPreferences, pkg: String, m: Mode) {
        val o = obj(p, KEY)
        if (m.isDefault) o.remove(pkg) else o.put(pkg, m.json())
        p.edit().putString(KEY, o.toString()).apply()
    }

    /** Apps that have a mode set, by package name. */
    fun configured(p: SharedPreferences): Map<String, Mode> {
        val o = obj(p, KEY)
        return o.keys().asSequence().associateWith { get(p, it) }.filterValues { !it.isDefault }
    }

    /**
     * The language to open in for [pkg]: its own fixed one, else (with remembering on) the last one used there; null keeps
     * the keyboard's current language. Only languages in [enabled] count.
     */
    fun startLang(p: SharedPreferences, pkg: String?, enabled: List<String>): String? {
        if (pkg.isNullOrEmpty()) return null
        get(p, pkg).lang.takeIf { it in enabled }?.let { return it }
        if (!p.getBoolean(REMEMBER, false)) return null
        return obj(p, LAST_LANG).optString(pkg, "").takeIf { it in enabled }
    }

    /** You switched to [lang] in [pkg]: remembered for next time (only when remembering is on). */
    fun usedLang(p: SharedPreferences, pkg: String?, lang: String) {
        if (pkg.isNullOrEmpty() || !p.getBoolean(REMEMBER, false)) return
        val o = obj(p, LAST_LANG)
        if (o.optString(pkg) == lang) return
        o.put(pkg, lang)
        p.edit().putString(LAST_LANG, o.toString()).apply()
    }

    /** [pkg] was typed in: it goes to the front of the list of apps the settings offer. */
    fun seen(p: SharedPreferences, pkg: String?) {
        if (pkg.isNullOrEmpty()) return
        val l = recent(p)
        if (l.firstOrNull() == pkg) return
        p.edit().putString(RECENT, (listOf(pkg) + l.filter { it != pkg }).take(MAX_RECENT).joinToString(",")).apply()
    }

    fun recent(p: SharedPreferences): List<String> = (p.getString(RECENT, "") ?: "").split(',').filter { it.isNotEmpty() }

    /** Everything about apps forgotten (part of "delete all my data"). */
    fun clear(p: SharedPreferences) { p.edit().remove(KEY).remove(RECENT).remove(LAST_LANG).apply() }

    /** The app's name as the launcher shows it, or its package name when the app can't be looked up. */
    fun label(ctx: Context, pkg: String): String = runCatching {
        val pm = ctx.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrNull() ?: pkg

    fun icon(ctx: Context, pkg: String): android.graphics.drawable.Drawable? = runCatching { ctx.packageManager.getApplicationIcon(pkg) }.getOrNull()
}
