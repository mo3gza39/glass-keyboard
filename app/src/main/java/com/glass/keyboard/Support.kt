package com.glass.keyboard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Key sounds: standard, delete and space for the Modern and Classic sets. */
class Sounds(private val ctx: Context) {
    private val pool = SoundPool.Builder().setMaxStreams(6).setAudioAttributes(
        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    ).build()
    private val ids = mapOf(
        "modern_k" to pool.load(ctx, R.raw.tone_modern_k, 1), "modern_d" to pool.load(ctx, R.raw.tone_modern_d, 1), "modern_s" to pool.load(ctx, R.raw.tone_modern_s, 1),
        "modern_m" to pool.load(ctx, R.raw.tone_modern_m, 1), "modern_v" to pool.load(ctx, R.raw.tone_modern_v, 1), "modern_e" to pool.load(ctx, R.raw.tone_modern_e, 1),
        "classic_k" to pool.load(ctx, R.raw.tone_classic_k, 1), "classic_d" to pool.load(ctx, R.raw.tone_classic_d, 1), "classic_s" to pool.load(ctx, R.raw.tone_classic_s, 1)
    )
    private val am = ctx.getSystemService(AudioManager::class.java)

    /** kind: 'k' key, 'd' delete, 's' space, 'm' toolbar and ⋯ panel, 'v' / 'e' voice typing starts / ends. A set without its own sound for a kind plays its key sound ('v' and 'e': nothing). */
    fun play(kind: Char) {
        val p = Prefs.of(ctx)
        val set = p.getString(Prefs.SOUND, "modern") ?: "modern"
        if (set == "off" || am?.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        val v = p.getInt(Prefs.VOLUME, 60) / 100f
        val id = ids["${set}_$kind"] ?: if (kind == 'v' || kind == 'e') return else ids["${set}_k"]
        id?.let { pool.play(it, v, v, 1, 0, 1f) }
    }

    fun release() = pool.release()
}

/**
 * The first [n] characters of a text with "…" after them when it is longer (never cuts a surrogate pair in half).
 * Long copied texts are only ever shown like this: laying out or measuring the whole text freezes the keyboard.
 */
fun String.preview(n: Int): String {
    if (length <= n) return this
    var e = n
    if (e > 0 && Character.isHighSurrogate(this[e - 1])) e--
    return substring(0, e).trimEnd() + "…"
}

/** What a copied text looks like, for the clipboard's tabs. */
object ClipKind {
    private val LINK = Regex("^(https?://|www\\.)\\S+$", RegexOption.IGNORE_CASE)
    private val EMAIL = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]{2,}$")
    private val PHONE = Regex("^[+]?[0-9٠-٩][0-9٠-٩ ()\\-.]{2,}$")

    /** "link", "email", "phone" (numbers, codes, phone numbers) or "text". */
    fun of(text: String): String {
        val t = text.trim()
        return when {
            LINK.matches(t) -> "link"
            EMAIL.matches(t) -> "email"
            PHONE.matches(t) -> "phone"
            else -> "text"
        }
    }
}

/**
 * Clipboard history, shared by the keyboard and the settings (one instance: [shared]). Items that are neither pinned
 * nor in a section of yours are removed after the time chosen in the settings. A text longer than [MAX_CHARS] is not kept.
 */
class ClipStore(ctx: Context) {
    /** [cat]: the section you put it in ("" = none). */
    class Clip(val text: String, val time: Long, var pinned: Boolean, var cat: String = "") {
        /** Kept until you delete it: pinned, or filed in a section. */
        val kept get() = pinned || cat.isNotEmpty()
        val kind get() = ClipKind.of(text)
    }
    private val file = File(ctx.filesDir, "clips.json")
    val items = ArrayList<Clip>()
    private val prefs = Prefs.of(ctx)
    /** Declared before init: the first purge() already compares against it. */
    private var seenEpoch = epoch

    init {
        var tooBig = false
        runCatching {
            val a = JSONArray(file.readText())
            for (i in 0 until a.length()) a.getJSONObject(i).let {
                val t = it.getString("t")
                if (t.length <= MAX_CHARS) items += Clip(t, it.getLong("d"), it.optBoolean("p"), it.optString("c", "")) else tooBig = true
            }
        }
        if (tooBig) save()
        purge()
    }

    /** Drops unpinned items older than the time chosen in the settings (a week unless changed; 0 keeps them). */
    fun purge() {
        checkWiped()
        val hours = prefs.getInt(Prefs.CLIP_KEEP, 168)
        if (hours <= 0) return
        val now = System.currentTimeMillis()
        if (items.removeAll { !it.kept && now - it.time > hours * 3600_000L }) save()
    }

    /** Removes everything, pinned items too. */
    fun clearAll() { if (items.isNotEmpty()) { items.clear(); save() } }

    /** [time]: when it was copied (the system's clip time when known). */
    fun add(text: String, time: Long = System.currentTimeMillis()) {
        checkWiped()
        if (text.isBlank() || text.length > MAX_CHARS) return
        val old = items.firstOrNull { it.text == text }
        items.remove(old)
        items.add(0, Clip(text, time, old?.pinned ?: false, old?.cat ?: ""))
        while (items.count { !it.kept } > 60) items.remove(items.last { !it.kept })
        save(); purge()
    }

    fun remove(c: Clip) { items.remove(c); save() }

    /** Removes everything that is not pinned. Returns how many were removed. */
    fun clearUnpinned(): Int {
        val n = items.count { !it.kept }
        if (n > 0) { items.removeAll { !it.kept }; save() }
        return n
    }
    fun togglePin(c: Clip) { c.pinned = !c.pinned; save() }

    /** Files [c] in section [cat] ("" takes it out of its section). */
    fun setCat(c: Clip, cat: String) { c.cat = cat; save() }

    /** A text written by hand in the settings (a note): added at the top, in section [cat]. */
    fun addNote(text: String, cat: String) {
        if (text.isBlank() || text.length > MAX_CHARS) return
        add(text); items.firstOrNull { it.text == text }?.let { if (cat.isNotEmpty()) it.cat = cat }; save()
    }

    /** How many items there are (after a wipe from the settings: none). */
    fun count(): Int { checkWiped(); return items.size }

    /** Newest first; a pinned item stays where its time puts it (the Pinned tab gathers them). */
    fun sorted(): List<Clip> { checkWiped(); return items.sortedByDescending { it.time } }

    /** Your sections, in the order you made them (kept even while empty). */
    fun cats(): List<String> = (prefs.getString(CATS, "") ?: "").split('\n').filter { it.isNotBlank() }
    fun addCat(name: String) {
        val n = name.trim().take(24)
        if (n.isEmpty() || n in cats()) return
        prefs.edit().putString(CATS, (cats() + n).joinToString("\n")).apply()
    }
    /** Deletes a section; its items stay in the history, out of any section. */
    fun removeCat(name: String) {
        prefs.edit().putString(CATS, cats().filter { it != name }.joinToString("\n")).apply()
        items.filter { it.cat == name }.forEach { it.cat = "" }; save()
    }

    /**
     * Items for one tab: "all", "pinned", a [ClipKind] ("link", "email", "phone", "text") or "cat:<section>",
     * with [query] (if any) found anywhere in the text.
     */
    fun filtered(tab: String, query: String = ""): List<Clip> = sorted().filter { c ->
        when {
            tab == "all" -> true
            tab == "pinned" -> c.pinned
            tab.startsWith("cat:") -> c.cat == tab.substring(4)
            else -> c.kind == tab
        } && (query.isBlank() || c.text.contains(query.trim(), ignoreCase = true))
    }

    /** The list is copied here (cheap: the texts are shared); the JSON is built and written in the background. */
    private fun save() {
        val snap = items.map { listOf(it.text, it.time, it.pinned, it.cat) }
        Background.run(writer) {
            runCatching {
                val a = JSONArray()
                snap.forEach { (t, d, p, c) -> a.put(JSONObject().put("t", t).put("d", d).put("p", p).also { o -> if ((c as String).isNotEmpty()) o.put("c", c) }) }
                val tmp = File(file.parentFile, file.name + ".tmp")
                tmp.writeText(a.toString())
                if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
            }
        }
    }

    companion object {
        private const val CATS = "clip_cats"
        @Volatile private var instance: ClipStore? = null
        /** The one store of the app: the keyboard and the settings see the same items. */
        fun shared(ctx: Context): ClipStore = instance ?: synchronized(this) { instance ?: ClipStore(ctx.applicationContext).also { instance = it } }
        /** Longest text kept in the history. A copy above this stays on the phone's clipboard but is not stored here. */
        const val MAX_CHARS = 50_000
        /** Writes happen one after the other on this thread, never on the keyboard's main thread. */
        private val writer = Background.serial()
        /** Bumped by [wipeAll]: a store already open in the keyboard drops its items the next time it is used. */
        @Volatile private var epoch = 0

        /** Deletes the whole history, pinned items too (from the privacy settings). */
        fun wipeAll(ctx: Context) {
            epoch++
            Background.run(writer) { runCatching { File(ctx.filesDir, "clips.json").delete() } }
        }
    }

    /** The history was wiped from the settings since this store was opened: forget what it holds. */
    private fun checkWiped() { if (seenEpoch != epoch) { seenEpoch = epoch; items.clear() } }

    fun ageLabel(ctx: Context, c: Clip): String {
        if (c.pinned) return ctx.getString(R.string.pinned)
        if (c.cat.isNotEmpty()) return c.cat
        val m = (System.currentTimeMillis() - c.time) / 60000
        val keep = Prefs.of(ctx).getInt(Prefs.CLIP_KEEP, 168)
        val left = if (keep >= 48) keep / 24 - (m / 1440) else 99
        return when {
            m < 1 -> ctx.getString(R.string.now)
            m < 60 -> ctx.resources.getQuantityString(R.plurals.minutes_ago, m.toInt(), m)
            m < 1440 -> ctx.resources.getQuantityString(R.plurals.hours_ago, (m / 60).toInt(), m / 60)
            left <= 1 -> ctx.getString(R.string.deleted_tomorrow)
            else -> ctx.resources.getQuantityString(R.plurals.days_ago, (m / 1440).toInt(), m / 1440)
        }
    }
}

/** On-device translation (ML Kit). Models download once per language. */
object Translate {
    private val code = mapOf("ar" to TranslateLanguage.ARABIC, "en" to TranslateLanguage.ENGLISH, "fr" to TranslateLanguage.FRENCH,
        "es" to TranslateLanguage.SPANISH, "de" to TranslateLanguage.GERMAN)
    private val cache = HashMap<String, Translator>()

    private fun get(from: String, to: String): Translator = cache.getOrPut("$from>$to") {
        Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(code[from]!!).setTargetLanguage(code[to]!!).build())
    }

    private val net = Background.serial()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    /** After the online translation fails, it is left alone for a short while (on-device only meanwhile). */
    @Volatile private var onlineOffUntil = 0L
    /** The on-device languages known to be on the phone (English is always there). Filled by [refreshModels]. */
    @Volatile private var onPhone: Set<String> = setOf("en")
    @Volatile private var modelsChecked = false
    /** Languages being downloaded right now (with who waits for each), so a download is not started again on every key. */
    private val downloading = HashMap<String, MutableList<(Boolean) -> Unit>>()

    /** An answer never takes longer than this: past it the box says translation isn't working instead of waiting forever. */
    const val TIMEOUT_MS = 10_000L
    /** How long the online translation is skipped after it failed. It was a minute: one slow answer left the box on the phone model for that long. */
    const val ONLINE_PAUSE_MS = 15_000L
    /** How long the online translation is skipped once its free allowance for the day is used up. */
    const val QUOTA_PAUSE_MS = 30 * 60_000L

    /**
     * MyMemory first when [online] (it gets the text as typed), then the on-device model
     * (which gets the Egyptian words put into standard Arabic). [onReady] runs once, on the main thread: the text, or
     * null with true when a language still has to be downloaded, or null with false when it failed.
     *
     * It used to wait for the on-device model to download "on Wi-Fi only": away from Wi-Fi that wait never ended, and the
     * box said "translating…" for good. Now a missing language is reported at once (and fetched in the background on
     * Wi-Fi), and every answer has a time limit.
     */
    fun translate(ctx: Context, from: String, to: String, text: String, online: Boolean, onReady: (String?, Boolean) -> Unit) {
        if (from == to) { onReady(text, false); return }
        val done = java.util.concurrent.atomic.AtomicBoolean(false)
        val finish = { res: String?, needsModel: Boolean -> main.post { if (done.compareAndSet(false, true)) onReady(res, needsModel) }; Unit }
        main.postDelayed({ finish(null, false) }, TIMEOUT_MS)
        if (!online || android.os.SystemClock.uptimeMillis() < onlineOffUntil) { onDevice(ctx, from, to, text, finish); return }
        Background.run(net) {
            val email = Prefs.of(ctx).getString(Prefs.MM_EMAIL, "")
            val res = runCatching { OnlineTranslate.translate(from, to, text, email) }.getOrNull()
            if (res != null) { finish(res, false); return@run }
            // the day's free allowance used up: no point asking on every key, the phone translates for the next half hour
            onlineOffUntil = android.os.SystemClock.uptimeMillis() + if (OnlineTranslate.quotaFinished) QUOTA_PAUSE_MS else ONLINE_PAUSE_MS
            main.post { onDevice(ctx, from, to, text, finish) }
        }
    }

    /** The phone's own model; answers at once when a language is missing instead of waiting for its download. */
    private fun onDevice(ctx: Context, from: String, to: String, text: String, finish: (String?, Boolean) -> Unit) {
        val missing = missing(from, to)
        if (missing.isNotEmpty()) {
            // on Wi-Fi the missing languages are fetched in the background; the next try finds them
            if (!Net.metered(ctx)) missing.forEach { fetch(it, wifiOnly = true) }
            refreshModels()
            finish(null, true); return
        }
        val src = if (from == "ar") Dialect.toMsa(text) else text   // the model only knows standard Arabic
        runCatching {
            get(from, to).translate(src).addOnSuccessListener { finish(it, false) }.addOnFailureListener {
                // a model deleted behind our back: look again, so the next try says what is missing
                modelsChecked = false; refreshModels(); finish(null, false)
            }
        }.onFailure { finish(null, false) }
    }

    /** The languages of [from] → [to] that are not on the phone yet. Before the first check, nothing is assumed missing. */
    fun missing(from: String, to: String): List<String> {
        if (!modelsChecked) { refreshModels(); return emptyList() }
        return listOf(from, to).filter { it !in onPhone }
    }

    /** Asks ML Kit which languages are downloaded (cheap; runs in the background). */
    fun refreshModels() {
        runCatching {
            com.google.mlkit.common.model.RemoteModelManager.getInstance()
                .getDownloadedModels(com.google.mlkit.nl.translate.TranslateRemoteModel::class.java)
                .addOnSuccessListener { models ->
                    onPhone = models.mapNotNull { m -> code.entries.firstOrNull { it.value == m.language }?.key }.toSet() + "en"
                    modelsChecked = true
                }
        }
    }

    /** Downloads one language's model. [done] gets true when it is on the phone; a second ask while it downloads waits for the same download. */
    private fun fetch(lang: String, wifiOnly: Boolean, done: ((Boolean) -> Unit)? = null) {
        if (lang == "en" || code[lang] == null) { done?.invoke(true); return }
        // a Wi-Fi-only download can wait for Wi-Fi a long time: a download asked for from the settings never joins one
        val key = "$lang:$wifiOnly"
        synchronized(downloading) {
            val wait = downloading[key]
            if (wait != null) { done?.let { wait += it }; return }
            downloading[key] = ArrayList<(Boolean) -> Unit>().also { l -> done?.let { l += it } }
        }
        fun end(ok: Boolean) {
            val waiting = synchronized(downloading) { downloading.remove(key) } ?: emptyList()
            if (ok) onPhone = onPhone + lang
            NetLog.log("https://dl.google.com/", NetLog.Kind.TRANSLATE_MODEL, ok)
            waiting.forEach { it(ok) }
        }
        val model = com.google.mlkit.nl.translate.TranslateRemoteModel.Builder(code[lang]!!).build()
        val cond = DownloadConditions.Builder().apply { if (wifiOnly) requireWifi() }.build()
        runCatching {
            com.google.mlkit.common.model.RemoteModelManager.getInstance().download(model, cond)
                .addOnSuccessListener { end(true) }.addOnFailureListener { end(false) }
        }.onFailure { end(false) }
    }

    /** The settings button: every language in [langs], on any connection. */
    fun downloadAll(langs: List<String>, done: (Int, Int) -> Unit) {
        var ok = 0; var fail = 0
        val others = langs.filter { it != "en" }
        if (others.isEmpty()) { done(0, 0); return }
        others.forEach { l ->
            fetch(l, wifiOnly = false) { good -> main.post { if (good) ok++ else fail++; if (ok + fail == others.size) done(ok, fail) } }
        }
    }

    fun close() { cache.values.forEach { it.close() }; cache.clear() }
}

object Glass {
    fun bgFile(c: Context) = File(c.filesDir, "glass_bg.png")
    /** Imported emoji fonts (any .ttf emoji font). The chosen one is stored in prefs; empty = the phone's own emoji. */
    fun emojiDir(c: Context) = File(c.filesDir, "emoji_fonts").apply { mkdirs() }
    fun emojiFonts(c: Context): List<File> = emojiDir(c).listFiles()?.filter { it.isFile }?.sortedBy { it.name } ?: emptyList()
    fun activeEmojiFont(c: Context): File? =
        Prefs.of(c).getString("emoji_font", "")?.takeIf { it.isNotEmpty() }?.let { File(emojiDir(c), it) }?.takeIf { it.exists() }

    /**
     * The chosen emoji font, prepared once. Building it from the file (up to ~45 MB) on every show of the keyboard delayed
     * the keyboard and left another copy for the memory to clean up each time; it is made again only when the font changes.
     */
    fun emojiTypeface(c: Context): Typeface? {
        val f = activeEmojiFont(c) ?: return null
        val stamp = f.path + ":" + f.lastModified() + ":" + f.length()
        faceCache?.let { (k, tf) -> if (k == stamp) return tf }
        val tf = runCatching { Typeface.createFromFile(f) }.getOrNull()?.takeIf { it !== Typeface.DEFAULT } ?: return null
        faceCache = stamp to tf
        return tf
    }
    @Volatile private var faceCache: Pair<String, Typeface>? = null

    private var bgCache: Bitmap? = null
    private var bgStamp = 0L

    /** Background for the glass theme: the user's blurred picture, or a default colour field. */
    fun background(c: Context, w: Int, h: Int, dark: Boolean = true): Bitmap {
        val f = bgFile(c)
        if (f.exists()) {
            // decoded once per picture: the keyboard asks for it on every show
            val stamp = f.lastModified()
            bgCache?.takeIf { bgStamp == stamp && !it.isRecycled }?.let { return it }
            android.graphics.BitmapFactory.decodeFile(f.path)?.let { bgCache = it; bgStamp = stamp; return it }
        }
        val bw = 270; val bh = maxOf(160, (bw.toFloat() * h / maxOf(1, w)).toInt())
        val b = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val cv = Canvas(b)
        cv.drawColor(if (dark) Color.rgb(18, 20, 40) else Color.rgb(226, 230, 245))
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        fun blob(x: Float, y: Float, r: Float, col: Int) {
            p.shader = RadialGradient(x * bw, y * bh, r * bw, col, col and 0x00FFFFFF, Shader.TileMode.CLAMP)
            cv.drawRect(0f, 0f, bw.toFloat(), bh.toFloat(), p)
        }
        if (dark) { blob(0.18f, 0.3f, 0.55f, 0xFF3B2A8C.toInt()); blob(0.82f, 0.25f, 0.55f, 0xFF0E5A73.toInt()); blob(0.55f, 0.95f, 0.6f, 0xFF5A1E5E.toInt()) }
        else { blob(0.18f, 0.3f, 0.55f, 0xFFFFC7A8.toInt()); blob(0.82f, 0.2f, 0.6f, 0xFFC9B8FF.toInt()); blob(0.6f, 0.95f, 0.6f, 0xFFA8EDE4.toInt()) }
        return b
    }

    /** Scales the picture down and blurs it (box blur, 3 passes ≈ gaussian). */
    fun makeBlurred(src: Bitmap): Bitmap {
        val w = 360; val h = maxOf(1, (src.height * w.toFloat() / src.width).toInt())
        val s = Bitmap.createScaledBitmap(src, w, h, true).copy(Bitmap.Config.ARGB_8888, true)
        val px = IntArray(w * h); s.getPixels(px, 0, w, 0, 0, w, h)
        repeat(3) { boxBlur(px, w, h, 16) }
        // a little more colour; the day/night scrim is added on top when the keyboard draws
        for (i in px.indices) {
            val c = px[i]
            var r = (c shr 16 and 255).toFloat(); var g = (c shr 8 and 255).toFloat(); var b = (c and 255).toFloat()
            val l = 0.3f * r + 0.59f * g + 0.11f * b
            r = l + (r - l) * 1.2f; g = l + (g - l) * 1.2f; b = l + (b - l) * 1.2f
            val rr = r.toInt().coerceIn(0, 255); val gg = g.toInt().coerceIn(0, 255); val bb = b.toInt().coerceIn(0, 255)
            px[i] = (0xFF shl 24) or (rr shl 16) or (gg shl 8) or bb
        }
        s.setPixels(px, 0, w, 0, 0, w, h)
        return s
    }

    private fun boxBlur(px: IntArray, w: Int, h: Int, r: Int) {
        val tmp = IntArray(px.size)
        fun pass(src: IntArray, dst: IntArray, len: Int, lines: Int, step: Int, lineStep: Int) {
            for (l in 0 until lines) {
                var sr = 0; var sg = 0; var sb = 0
                val base = l * lineStep
                for (i in -r..r) { val c = src[base + i.coerceIn(0, len - 1) * step]; sr += c shr 16 and 255; sg += c shr 8 and 255; sb += c and 255 }
                val d = 2 * r + 1
                for (i in 0 until len) {
                    dst[base + i * step] = (0xFF shl 24) or ((sr / d) shl 16) or ((sg / d) shl 8) or (sb / d)
                    val a = src[base + (i + r + 1).coerceAtMost(len - 1) * step]; val b = src[base + (i - r).coerceAtLeast(0) * step]
                    sr += (a shr 16 and 255) - (b shr 16 and 255); sg += (a shr 8 and 255) - (b shr 8 and 255); sb += (a and 255) - (b and 255)
                }
            }
        }
        pass(px, tmp, w, h, 1, w)
        pass(tmp, px, h, w, w, 1)
    }
}

/** Emoji by name: "حب" → ❤️, "love" → ❤️ (Unicode CLDR keywords + Egyptian additions). */
class EmojiKeywords(private val ctx: Context, private val lang: String) {
    private val map = HashMap<String, List<String>>()
    @Volatile private var ready = false

    private fun key(s: String): String {
        val b = StringBuilder()
        for (ch in s.lowercase()) when (ch) {
            'أ', 'إ', 'آ', 'ٱ' -> b.append('ا'); 'ة' -> b.append('ه'); 'ى', 'ئ' -> b.append('ي'); 'ؤ' -> b.append('و')
            in '\u064B'..'\u0652', in '\u0653'..'\u0655', '\u0670', 'ـ' -> {}
            else -> b.append(ch)
        }
        return b.toString()
    }

    private var keys: Array<String> = emptyArray()

    fun load() {
        runCatching {
            ctx.assets.open("emoji_kw_$lang.tsv").bufferedReader().useLines { lines ->
                lines.forEach { l -> val t = l.indexOf('\t'); if (t > 0) map[key(l.substring(0, t))] = l.substring(t + 1).split(' ') }
            }
        }
        keys = map.keys.sorted().toTypedArray()
        ready = true
    }

    /** Exact name first; otherwise the best emoji whose name starts with what you typed so far ("ضح" → 😂). */
    fun find(word: String): List<String> {
        if (!ready || word.length < 2) return emptyList()
        val k = key(word)
        map[k]?.let { return it }
        if (k.length < 3) return emptyList()
        var lo = 0; var hi = keys.size
        while (lo < hi) { val m = (lo + hi) ushr 1; if (keys[m] < k) lo = m + 1 else hi = m }
        var best: String? = null
        var i = lo
        while (i < keys.size && keys[i].startsWith(k) && i - lo < 200) { if (best == null || keys[i].length < best.length) best = keys[i]; i++ }
        return best?.let { map[it] } ?: emptyList()
    }
}
