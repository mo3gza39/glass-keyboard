package com.glass.keyboard

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * Voice typing, stage 1: the phone's own speech recognition (on most phones Google's). The 🎤 tool opens a panel in
 * place of the letters; what you say shows there as you speak, and goes into the field when you stop (or tap ✓).
 * Egyptian Arabic is asked for as ar-EG. In incognito the recogniser is asked to stay on the phone (it works without the
 * internet when the phone has that language downloaded for speech).
 */
internal class VoiceInput(private val ime: GlassIME) {
    private var rec: SpeechRecognizer? = null
    private var panel: VoicePanel? = null
    /** What was heard so far in this session (shown while you speak). */
    private var partial = ""

    fun available() = SpeechRecognizer.isRecognitionAvailable(ime)

    fun hasMic() = ime.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** The 🎤 tool: listens, or first asks for the microphone (in a small screen of the app: a keyboard can't ask). */
    fun toggle() {
        if (ime.mode == Mode.VOICE) { stop(); return }
        if (!available()) { Toast.makeText(ime, R.string.voice_no_service, Toast.LENGTH_LONG).show(); return }
        if (!hasMic()) {
            ime.startActivity(Intent(ime, MicPermissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        ime.showMode(Mode.VOICE)
    }

    fun attach(p: VoicePanel) { panel = p; start() }

    private fun start() {
        cancel()
        partial = ""
        val r = runCatching { SpeechRecognizer.createSpeechRecognizer(ime) }.getOrNull()
            ?: run { panel?.status(ime.getString(R.string.voice_no_service), true); return }
        rec = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { panel?.status(ime.getString(R.string.voice_listening)) }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) { panel?.level(rmsdB) }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { panel?.level(0f) }
            override fun onError(error: Int) {
                // with words already heard, a late error (timeout at the end) still writes them
                if (partial.isNotBlank()) { finish(partial); return }
                // "not allowed" while the keyboard has the microphone: the speech service itself is refused (it has no
                // microphone permission, or won't record for a keyboard in the background). Its own screen still works.
                if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS && hasMic()) { destroy(); viaScreen(); return }
                panel?.status(ime.getString(message(error)), true)
                panel?.level(0f)
                destroy()
            }
            override fun onResults(results: Bundle?) {
                val best = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                finish(best.ifBlank { partial })
            }
            override fun onPartialResults(partialResults: Bundle?) {
                val p = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: return
                if (p.isNotBlank()) { partial = p; panel?.heard(p) }
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale(ime.lang))
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ime.packageName)
        if (ime.privateMode()) i.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        runCatching { r.startListening(i) }.onFailure { panel?.status(ime.getString(R.string.voice_not_working), true); destroy() }
    }

    /**
     * The other way: the speech service's own listening screen (an app in front may record where a keyboard may not, and
     * that screen asks for its own microphone permission). What it hears is written when the field comes back.
     */
    private fun viaScreen() {
        ime.showMode(Mode.KEYS)
        pendingFor = ime.currentInputEditorInfo?.packageName
        runCatching {
            ime.startActivity(Intent(ime, VoiceActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(VoiceActivity.LANG, locale(ime.lang)).putExtra(VoiceActivity.OFFLINE, ime.privateMode()))
        }.onFailure { serviceRefused(ime) }
    }

    /** Writes what the listening screen heard, once the field it was meant for has the keyboard again. */
    fun deliverPending(info: android.view.inputmethod.EditorInfo) {
        val p = pending ?: return
        pending = null
        if (System.currentTimeMillis() - p.second > 120_000 || info.packageName != pendingFor) return
        ime.commitSpoken(p.first)
    }

    /** ✓: stop listening; what was heard is written when the recogniser hands in its last result. */
    fun stop() {
        val r = rec
        if (r == null) { ime.showMode(Mode.KEYS); return }
        panel?.status(ime.getString(R.string.voice_finishing))
        runCatching { r.stopListening() }
    }

    /** Leaves without writing anything (✕, another panel, the keyboard closed). */
    fun cancel() { runCatching { rec?.cancel() }; destroy() }

    private fun destroy() { runCatching { rec?.destroy() }; rec = null }

    fun detached(p: VoicePanel) { if (panel === p) { panel = null; cancel() } }

    private fun finish(text: String) {
        destroy()
        val t = text.trim()
        if (t.isNotEmpty()) ime.commitSpoken(t)
        ime.showMode(Mode.KEYS)
    }

    companion object {
        /** Heard by [VoiceActivity], with when: written by [deliverPending]. */
        @Volatile internal var pending: Pair<String, Long>? = null
        /** The app whose field the listening screen was opened for. */
        @Volatile private var pendingFor: String? = null

        /** The package of the phone's speech service (Settings → voice input), or null. */
        fun servicePackage(c: Context): String? =
            runCatching { android.provider.Settings.Secure.getString(c.contentResolver, "voice_recognition_service") }.getOrNull()
                ?.let { android.content.ComponentName.unflattenFromString(it)?.packageName }

        /** The speech service can't use the microphone: says which app it is and opens its settings to allow it. */
        fun serviceRefused(c: Context) {
            val pkg = servicePackage(c)
            val name = pkg?.let { p -> runCatching { c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(p, 0)).toString() }.getOrNull() ?: p }
            Toast.makeText(c, c.getString(R.string.voice_service_no_mic, name ?: "Google"), Toast.LENGTH_LONG).show()
            if (pkg != null) runCatching {
                c.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", pkg, null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }

        /** The language the recogniser listens for: Egyptian Arabic, and the usual country for the others. */
        fun locale(lang: String) = when (lang) {
            "ar" -> "ar-EG"; "en" -> "en-US"; "fr" -> "fr-FR"; "es" -> "es-ES"; "de" -> "de-DE"; else -> lang
        }

        fun message(error: Int) = when (error) {
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> R.string.voice_heard_nothing
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER -> R.string.voice_needs_network
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> R.string.voice_allow_mic
            12, 13 -> R.string.voice_lang_missing   // ERROR_LANGUAGE_NOT_SUPPORTED, ERROR_LANGUAGE_UNAVAILABLE (Android 12+)
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> R.string.voice_busy
            else -> R.string.voice_not_working
        }

        /** Spoken text as it goes into the field: a space before it when it follows a word, a capital at a sentence start. */
        fun spaced(spoken: String, before: String, capital: Boolean): String {
            var s = spoken.trim()
            if (capital && s.isNotEmpty() && s[0].isLowerCase()) s = s[0].uppercaseChar() + s.substring(1)
            val needSpace = before.isNotEmpty() && !before.last().isWhitespace() && before.last() !in "([{«\"'"
            return (if (needSpace) " " else "") + s
        }
    }
}

/** Writes what was said where the keys type (the field, or the translation box when it is open). */
internal fun GlassIME.commitSpoken(text: String) {
    val before = textBefore(2)
    commit(VoiceInput.spaced(text, before, capital = isLatin && shift == 1))
    if (learning()) Stats.word()
    updateShiftAuto(); updateSuggestions()
}

/** The listening panel: the language, a circle that grows with your voice, what was heard so far, ✕ and ✓. */
@SuppressLint("ViewConstructor")
internal class VoicePanel(ctx: Context, private val t: KbTheme, langLabel: String, note: String,
                          onDone: () -> Unit, onCancel: () -> Unit, private val onGone: (VoicePanel) -> Unit) : LinearLayout(ctx) {
    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)
    private val text = TextView(ctx).apply {
        textSize = 18f; setTextColor(t.fg); gravity = Gravity.CENTER; maxLines = 3; textDirection = TEXT_DIRECTION_FIRST_STRONG
    }
    private val orb = Orb(ctx, t.acc).apply { setOnClickListener { onDone() } }

    init {
        orientation = VERTICAL; gravity = Gravity.CENTER; layoutDirection = L.dir(context)
        val pad = dp(14f).toInt(); setPadding(pad, pad / 2, pad, pad / 2)
        addView(TextView(ctx).apply { text = "🎤 $langLabel"; textSize = 13f; setTextColor(t.hint); gravity = Gravity.CENTER })
        addView(orb, LayoutParams(dp(110f).toInt(), dp(110f).toInt()).apply { topMargin = pad / 2 })
        addView(text, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = pad / 2 })
        addView(TextView(ctx).apply { this.text = note; textSize = 11f; setTextColor(t.hint); gravity = Gravity.CENTER }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = pad / 2 })
        val row = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER }
        row.addView(ctx.pill("✕  " + context.getString(R.string.cancel), t) { onCancel() }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginEnd = pad })
        row.addView(ctx.pill(context.getString(R.string.voice_write), t, on = true) { onDone() })
        addView(row, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = pad })
    }

    /** A status line; it doesn't cover what was heard unless it is an [error]. */
    fun status(s: String, error: Boolean = false) { if (error || text.tag != "heard") { text.tag = null; text.text = s } }
    fun heard(s: String) { text.tag = "heard"; text.text = s }
    fun level(db: Float) { orb.level = ((db + 2f) / 12f).coerceIn(0f, 1f) }

    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); onGone(this) }

    /** A circle in the accent colour with a soft ring that follows how loud you speak. */
    private class Orb(ctx: Context, private val color: Int) : View(ctx) {
        var level = 0f; set(v) { field = field * 0.6f + v * 0.4f; invalidate() }
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) {
            val cx = width / 2f; val cy = height / 2f; val r = minOf(cx, cy)
            p.color = (0x33 shl 24) or (color and 0xFFFFFF)
            c.drawCircle(cx, cy, r * (0.62f + 0.38f * level), p)
            p.color = color
            c.drawCircle(cx, cy, r * 0.55f, p)
            // the microphone, drawn in white
            p.color = 0xFFFFFFFF.toInt(); p.style = Paint.Style.STROKE; p.strokeWidth = r * 0.07f; p.strokeCap = Paint.Cap.ROUND
            val w = r * 0.13f; val h = r * 0.22f
            c.drawRoundRect(cx - w, cy - h - r * 0.05f, cx + w, cy + h * 0.55f, w, w, p)
            c.drawArc(cx - r * 0.22f, cy - r * 0.25f, cx + r * 0.22f, cy + r * 0.2f, 20f, 140f, false, p)
            c.drawLine(cx, cy + r * 0.2f, cx, cy + r * 0.3f, p)
            p.style = Paint.Style.FILL
        }
    }
}

/** A see-through screen that only asks for the microphone, then closes: the keyboard itself can't show the question. */
class MicPermissionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { finish(); return }
        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val ok = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
        Toast.makeText(this, if (ok) R.string.voice_mic_allowed else R.string.voice_allow_mic, Toast.LENGTH_LONG).show()
        finish()
    }
}

/**
 * The speech service's own listening screen, opened when it won't listen for the keyboard directly ([VoiceInput]).
 * See-through: only the service's screen shows. What it hears waits in [VoiceInput.pending] for the field.
 */
class VoiceActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return   // turned: the request is already open
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, intent.getStringExtra(LANG))
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        if (intent.getBooleanExtra(OFFLINE, false)) i.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        try { @Suppress("DEPRECATION") startActivityForResult(i, 1) }
        catch (e: android.content.ActivityNotFoundException) { VoiceInput.serviceRefused(this); finish() }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        val heard = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim().orEmpty()
        if (resultCode == RESULT_OK && heard.isNotEmpty()) VoiceInput.pending = heard to System.currentTimeMillis()
        finish()
    }

    companion object {
        const val LANG = "lang"
        const val OFFLINE = "offline"
    }
}
