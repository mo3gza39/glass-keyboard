package com.glass.keyboard

import android.app.DownloadManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Updates of the Build edition, straight from the project's GitHub releases: once a day (and about a minute after the
 * keyboard first starts) the latest release is read; a newer Build is announced with a notification. Tapping it shows
 * the size, and the APK downloads into Downloads with the phone's own download manager (no browser, no GitHub page);
 * when it is done the Downloads folder opens on it. The request is listed in the network activity log.
 * The personal edition (V) is never published, so it never checks.
 */
object Updates {
    const val REPO = "mo3gza39/glass-keyboard"
    const val LATEST = "https://api.github.com/repos/$REPO/releases/latest"
    const val PAGE = "https://github.com/$REPO"
    private const val JOB_DAILY = 7301
    private const val JOB_SOON = 7302
    const val NOTIFY_ID = 7303
    private const val CHANNEL = "updates"
    const val DAY = 24 * 60 * 60 * 1000L

    const val AUTO = "update_auto"          // check once a day (on unless turned off)
    const val NOTIFY = "update_notify"      // notify about a new Build
    const val LAST = "update_last"          // when it last checked
    const val FOUND = "update_found"        // the latest release seen, as JSON (shown on the About page)
    const val NOTIFIED = "update_notified"  // the Build already announced, so it is announced once
    const val DOWNLOAD = "update_download"  // the download manager's id of the APK being fetched
    const val NOTIF_ASKED = "notif_asked"   // the notification permission was asked once
    const val SKIPPED = "update_skipped"    // the newest Build the user chose to skip (not announced again)

    /** Only the Build edition is published on GitHub. */
    val supported get() = BuildConfig.UPDATES
    /** This app's Build number, as in the release tag build-<n> (not the versionCode, which runs 100 ahead). */
    fun current(): Int = BuildConfig.BUILD

    /** A release: its Build number, the APK's address and size, and its notes. */
    data class Release(val build: Int, val name: String, val apk: String, val size: Long, val notes: String) {
        /** The APK's SHA-256 as the release lists it (empty on a release that doesn't). */
        val sha get() = Notes.fileSha(notes)
        fun json(): String = JSONObject().put("build", build).put("name", name).put("apk", apk).put("size", size).put("notes", notes).toString()
        val fileName get() = apk.substringAfterLast('/').ifEmpty { "Glass-Keyboard-Build-$build.apk" }
        companion object {
            fun fromJson(s: String?): Release? = runCatching {
                val o = JSONObject(s ?: return null)
                Release(o.getInt("build"), o.getString("name"), o.getString("apk"), o.getLong("size"), o.optString("notes"))
            }.getOrNull()
        }
    }

    /** GitHub's answer for the latest release → a [Release], or null if it is not a Build with an APK. */
    fun parse(json: String): Release? = runCatching {
        val o = JSONObject(json)
        if (o.optBoolean("draft") || o.optBoolean("prerelease")) return null
        val build = Regex("""^build-(\d+)$""").find(o.getString("tag_name"))?.groupValues?.get(1)?.toInt() ?: return null
        val assets = o.getJSONArray("assets")
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.getString("name").endsWith(".apk")) return Release(build, o.optString("name", "Build $build"), a.getString("browser_download_url"), a.getLong("size"), o.optString("body"))
        }
        null
    }.getOrNull()

    /** Reads the latest release from GitHub (blocking: call it off the main thread). */
    fun fetch(): Release? {
        var ok = false
        return try {
            val c = URL(LATEST).openConnection() as HttpURLConnection
            c.connectTimeout = 15_000; c.readTimeout = 15_000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("User-Agent", "GlassKeyboard")
            val body = c.inputStream.bufferedReader().use { it.readText() }
            ok = c.responseCode == 200
            parse(body)
        } catch (_: Exception) { null } finally { NetLog.log(LATEST, NetLog.Kind.UPDATE_CHECK, ok) }
    }

    fun auto(c: Context) = Prefs.of(c).getBoolean(AUTO, true)
    fun notifyOn(c: Context) = Prefs.of(c).getBoolean(NOTIFY, true)
    fun skipped(c: Context) = Prefs.of(c).getInt(SKIPPED, 0)
    fun skip(c: Context, build: Int) { Prefs.of(c).edit().putInt(SKIPPED, build).apply(); runCatching { c.getSystemService(NotificationManager::class.java).cancel(NOTIFY_ID) } }
    fun unskip(c: Context) = Prefs.of(c).edit().remove(SKIPPED).apply()
    fun found(c: Context): Release? = Release.fromJson(Prefs.of(c).getString(FOUND, null))?.takeIf { it.build > current() }

    /** Checks now; saves what it found and announces a newer Build once. Returns the newer release, if any. */
    fun check(c: Context, announce: Boolean): Release? {
        NetLog.init(c)
        val r = fetch() ?: return null
        val p = Prefs.of(c)
        p.edit().putLong(LAST, System.currentTimeMillis()).putString(FOUND, r.json()).apply()
        if (r.build <= current()) return null
        if (announce && notifyOn(c) && p.getInt(NOTIFIED, 0) < r.build && skipped(c) < r.build) { notifyNew(c, r); p.edit().putInt(NOTIFIED, r.build).apply() }
        return r
    }

    /** Keeps the daily check booked (and one about a minute from now if the last check is a day old); cancels it when off. */
    fun schedule(c: Context) {
        if (!supported) return
        val js = c.getSystemService(JobScheduler::class.java) ?: return
        if (!auto(c)) { js.cancel(JOB_DAILY); js.cancel(JOB_SOON); return }
        val comp = ComponentName(c, UpdateJob::class.java)
        runCatching {
            if (js.getPendingJob(JOB_DAILY) == null)
                js.schedule(JobInfo.Builder(JOB_DAILY, comp).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(DAY).setPersisted(true).build())
            if (System.currentTimeMillis() - Prefs.of(c).getLong(LAST, 0) > DAY && js.getPendingJob(JOB_SOON) == null)
                js.schedule(JobInfo.Builder(JOB_SOON, comp).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setMinimumLatency(60_000).build())
        }
    }

    private fun channel(c: Context): NotificationManager {
        val nm = c.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, c.getString(R.string.update_channel), NotificationManager.IMPORTANCE_DEFAULT))
        return nm
    }

    @Suppress("DEPRECATION")
    private fun builder(c: Context) = if (Build.VERSION.SDK_INT >= 26) android.app.Notification.Builder(c, CHANNEL) else android.app.Notification.Builder(c)

    /** "Build N is out": opens the About page with the update sheet. */
    fun notifyNew(c: Context, r: Release) {
        val open = PendingIntent.getActivity(c, 1, Intent(c, SettingsActivity::class.java)
            .putExtra(SettingsActivity.EXTRA_PAGE, SettingsPage.ABOUT.name).putExtra(SettingsActivity.EXTRA_UPDATE, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        fun act(code: Int, what: String) = PendingIntent.getBroadcast(c, code, Intent(c, UpdateActionReceiver::class.java).setAction(what),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = builder(c).setSmallIcon(R.drawable.ic_keyboard)
            .setContentTitle(c.getString(R.string.update_ready_title, r.build.toString()))
            .setContentText(c.getString(R.string.update_ready_text, size(c, r.size)))
            .addAction(android.app.Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(c, R.drawable.ic_download), c.getString(R.string.update_download_now), act(3, UpdateActionReceiver.DOWNLOAD)).build())
            .addAction(android.app.Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(c, R.drawable.ic_keyboard), c.getString(R.string.update_skip_short), act(4, UpdateActionReceiver.SKIP)).build())
            .setContentIntent(open).setAutoCancel(true).build()
        runCatching { channel(c).notify(NOTIFY_ID, n) }
    }

    fun size(c: Context, bytes: Long): String = android.text.format.Formatter.formatShortFileSize(c, bytes)

    /** Starts the download into Downloads; returns its id. */
    fun download(c: Context, r: Release): Long {
        val req = DownloadManager.Request(Uri.parse(r.apk))
            .setTitle(c.getString(R.string.update_downloading_title, r.build.toString()))
            .setMimeType("application/vnd.android.package-archive")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
        // Android 10+ writes to Downloads freely; older phones would need the storage permission, so the file goes to the
        // app's own download folder there (still listed in the phone's Downloads)
        if (Build.VERSION.SDK_INT >= 29) req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, r.fileName)
        else req.setDestinationInExternalFilesDir(c, Environment.DIRECTORY_DOWNLOADS, r.fileName)
        val id = c.getSystemService(DownloadManager::class.java).enqueue(req)
        Prefs.of(c).edit().putLong(DOWNLOAD, id).apply()
        NetLog.log(r.apk, NetLog.Kind.UPDATE_DOWNLOAD, true)
        return id
    }

    /** Progress of download [id]: bytes so far, total, and the download manager's status. */
    fun progress(c: Context, id: Long): Triple<Long, Long, Int>? = runCatching {
        c.getSystemService(DownloadManager::class.java).query(DownloadManager.Query().setFilterById(id))?.use { q ->
            if (!q.moveToFirst()) return null
            Triple(q.getLong(q.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                q.getLong(q.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)),
                q.getInt(q.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)))
        }
    }.getOrNull()

    /** The phone's Downloads list, where the APK now is. */
    fun downloadsIntent() = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    enum class Verdict { OK, BAD, UNKNOWN }

    /** Compares the downloaded file's SHA-256 with the one in the release notes (blocking: call it off the main thread). */
    fun verify(c: Context, id: Long, r: Release): Verdict {
        val want = r.sha
        if (want.isEmpty()) return Verdict.UNKNOWN
        return runCatching {
            val uri = c.getSystemService(DownloadManager::class.java).getUriForDownloadedFile(id) ?: return Verdict.BAD
            val md = java.security.MessageDigest.getInstance("SHA-256")
            c.contentResolver.openInputStream(uri)?.use { s -> val buf = ByteArray(64 * 1024); while (true) { val n = s.read(buf); if (n < 0) break; md.update(buf, 0, n) } } ?: return Verdict.BAD
            if (md.digest().joinToString("") { "%02x".format(it) } == want) Verdict.OK else Verdict.BAD
        }.getOrDefault(Verdict.BAD)
    }

    /** Deletes a download that failed the check, so a damaged file is never offered to the installer. */
    fun discard(c: Context, id: Long) { runCatching { c.getSystemService(DownloadManager::class.java).remove(id) } }

    /** Opens the phone's installer on the downloaded file (it asks the user to confirm); null when the file isn't there. */
    fun installIntent(c: Context, id: Long): Intent? {
        val uri = runCatching { c.getSystemService(DownloadManager::class.java).getUriForDownloadedFile(id) }.getOrNull() ?: return null
        return Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /** The download finished and checked out while the settings were closed: a notification that opens the installer. */
    fun notifyDone(c: Context, build: Int?, id: Long, verified: Boolean) {
        val go = installIntent(c, id) ?: downloadsIntent()
        val open = PendingIntent.getActivity(c, 2, go, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = builder(c).setSmallIcon(R.drawable.ic_keyboard)
            .setContentTitle(c.getString(R.string.update_done_title))
            .setContentText(c.getString(if (verified) R.string.update_done_text_verified else R.string.update_done_text, (build ?: 0).toString()))
            .setContentIntent(open).setAutoCancel(true).build()
        runCatching { channel(c).notify(NOTIFY_ID, n) }
    }

    /** The downloaded file did not match the release: it was deleted, and the user is told. */
    fun notifyBad(c: Context) {
        val n = builder(c).setSmallIcon(R.drawable.ic_keyboard)
            .setContentTitle(c.getString(R.string.update_bad_title)).setContentText(c.getString(R.string.update_bad)).setAutoCancel(true).build()
        runCatching { channel(c).notify(NOTIFY_ID, n) }
    }
}

/** The daily (and first) update check. */
class UpdateJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Background.run(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { Updates.check(applicationContext, announce = true) }
            jobFinished(params, false)
        }
        return true
    }
    override fun onStopJob(params: JobParameters) = true
}

/** The APK finished downloading: it is checked against the release's SHA-256; if the settings are not showing it, a notification leads to the installer. */
class UpdateDoneReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
        val id = i.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1)
        val p = Prefs.of(c)
        if (id < 0 || id != p.getLong(Updates.DOWNLOAD, -2)) return
        if (Updates.progress(c, id)?.third != DownloadManager.STATUS_SUCCESSFUL || SettingsActivity.showingUpdate) return
        val r = Updates.Release.fromJson(p.getString(Updates.FOUND, null)) ?: return
        val pending = goAsync()
        Background.run(kotlinx.coroutines.Dispatchers.IO) {
            try {
                when (Updates.verify(c, id, r)) {
                    Updates.Verdict.BAD -> { Updates.discard(c, id); Updates.notifyBad(c) }
                    Updates.Verdict.OK -> Updates.notifyDone(c, r.build, id, true)
                    Updates.Verdict.UNKNOWN -> Updates.notifyDone(c, r.build, id, false)
                }
            } finally { pending.finish() }
        }
    }
}

/** The buttons on the update notification: download straight away, or skip this Build. */
class UpdateActionReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val r = Updates.Release.fromJson(Prefs.of(c).getString(Updates.FOUND, null)) ?: return
        when (i.action) {
            DOWNLOAD -> runCatching { Updates.download(c, r) }
            SKIP -> Updates.skip(c, r.build)
        }
        runCatching { c.getSystemService(NotificationManager::class.java).cancel(Updates.NOTIFY_ID) }
    }
    companion object { const val DOWNLOAD = "com.glass.keyboard.UPDATE_DOWNLOAD"; const val SKIP = "com.glass.keyboard.UPDATE_SKIP" }
}
