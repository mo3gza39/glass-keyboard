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
 * in lately. The keyboard never lists the apps on the phone (it has no permission to): Android shows it the one app you are
 * typing in, and only then its name and icon are kept, to show them in the settings.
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

    private const val LABELS = "app_labels"   // {"com.whatsapp": "WhatsApp", …}: names kept while typing there
    private fun iconFile(ctx: Context, pkg: String) = java.io.File(java.io.File(ctx.filesDir, "app_icons"), pkg.filter { it.isLetterOrDigit() || it == '.' || it == '_' } + ".png")

    /**
     * Keeps the name and a small icon of [pkg], the app being typed in (Android lets the keyboard see that app while it
     * types there). Done once a week at most, off the main thread.
     */
    fun remember(ctx: Context, p: SharedPreferences, pkg: String?) {
        if (pkg.isNullOrEmpty()) return
        val f = iconFile(ctx, pkg)
        if (obj(p, LABELS).has(pkg) && f.exists() && System.currentTimeMillis() - f.lastModified() < 7 * 24 * 3600_000L) return
        Background.run(kotlinx.coroutines.Dispatchers.IO) {
            val pm = ctx.packageManager
            val info = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull() ?: return@run
            val name = runCatching { pm.getApplicationLabel(info).toString() }.getOrNull()
            if (!name.isNullOrBlank()) synchronized(this) { val o = obj(p, LABELS); o.put(pkg, name); p.edit().putString(LABELS, o.toString()).apply() }
            runCatching {
                val d = pm.getApplicationIcon(info)
                val px = 96
                val b = android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888)
                d.setBounds(0, 0, px, px); d.draw(android.graphics.Canvas(b))
                f.parentFile?.mkdirs()
                val part = java.io.File(f.parentFile, f.name + ".part")
                part.outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                part.renameTo(f)
            }
        }
    }

    /** Everything about apps forgotten (part of "delete all my data"). */
    fun clear(p: SharedPreferences) { p.edit().remove(KEY).remove(RECENT).remove(LAST_LANG).remove(LABELS).apply() }
    fun clearIcons(ctx: Context) { java.io.File(ctx.filesDir, "app_icons").deleteRecursively() }

    /** The app's name, as kept while you typed there; its package name if it was never kept. */
    fun label(p: SharedPreferences, pkg: String): String = obj(p, LABELS).optString(pkg, "").ifEmpty { pkg }

    /** The app's icon, as kept while you typed there (read from a small file: call off the main thread). */
    fun icon(ctx: Context, pkg: String): android.graphics.Bitmap? =
        iconFile(ctx, pkg).takeIf { it.exists() }?.let { runCatching { android.graphics.BitmapFactory.decodeFile(it.absolutePath) }.getOrNull() }
}

/**
 * The apps on the phone, for per-app modes: only after you allow it. Phones that have their own "read installed apps"
 * permission (Xiaomi, Redmi, POCO) ask through it; on others the keyboard asks you itself first. Nothing leaves the phone.
 */
object InstalledApps {
    const val ROM_PERMISSION = "com.android.permission.GET_INSTALLED_APPS"
    private const val CONSENT = "installed_apps_ok"

    /** This phone has its own permission for reading the installed apps (Xiaomi's security app adds it). */
    fun romAsks(ctx: Context): Boolean = runCatching {
        ctx.packageManager.getPermissionInfo(ROM_PERMISSION, 0).packageName == "com.lbe.security.miui"
    }.getOrDefault(false)

    fun allowed(ctx: Context, p: SharedPreferences): Boolean =
        if (romAsks(ctx)) ctx.checkSelfPermission(ROM_PERMISSION) == android.content.pm.PackageManager.PERMISSION_GRANTED && p.getBoolean(CONSENT, true)
        else p.getBoolean(CONSENT, false)

    fun setAllowed(p: SharedPreferences, on: Boolean) { p.edit().putBoolean(CONSENT, on).apply() }

    /** The apps with an icon on the home screen (package and name), by name; never the keyboard itself. Off the main thread. */
    fun list(ctx: Context): List<Pair<String, String>> {
        val pm = ctx.packageManager
        val i = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER)
        return runCatching { pm.queryIntentActivities(i, 0) }.getOrDefault(emptyList())
            .filter { it.activityInfo.packageName != ctx.packageName && !isSystem(it.activityInfo.applicationInfo) }
            .map { it.activityInfo.packageName to (runCatching { it.loadLabel(pm).toString() }.getOrNull() ?: it.activityInfo.packageName) }
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase() }
    }

    fun icon(ctx: Context, pkg: String): android.graphics.drawable.Drawable? = runCatching { ctx.packageManager.getApplicationIcon(pkg) }.getOrNull()

    /** Part of the phone itself (came with it, even if updated since), not an app you installed. */
    fun isSystem(a: android.content.pm.ApplicationInfo) = a.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0

    /**
     * Whether [pkg] (an app you typed in) is one you installed: the phone's own parts (its system screens, the dialer…)
     * are left out. When the app can't be looked up, only Android's own packages are left out.
     */
    fun userApp(ctx: Context, pkg: String): Boolean {
        if (pkg == ctx.packageName || pkg == "android" || pkg.startsWith("com.android.")) return false
        val a = runCatching { ctx.packageManager.getApplicationInfo(pkg, 0) }.getOrNull() ?: return true
        return !isSystem(a)
    }

    /** The app's name from the phone (once you allowed reading the apps), else the one kept while you typed there. */
    fun name(ctx: Context, p: SharedPreferences, pkg: String): String =
        (if (allowed(ctx, p)) runCatching { ctx.packageManager.let { pm -> pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() } }.getOrNull() else null)
            ?: AppModes.label(p, pkg)
}
