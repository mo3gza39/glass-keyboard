package com.glass.keyboard

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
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
 * Voice typing with the phone's own speech recognition (on most phones Google's). The 🎤 tool opens a panel in place of
 * the letters; what you say shows there as you speak, and goes into the field when you stop (or tap ✓).
 * Egyptian Arabic is asked for as ar-EG. In incognito the recogniser is asked to stay on the phone (it works without the
 * internet when the phone has that language downloaded for speech).
 *
 * "Voice on the phone only" (settings, Android 12+) uses the phone's on-device recogniser: what you say never leaves
 * the phone, and it works without the internet. Spoken marks and commands ("فاصلة", "امسح") are handled by
 * [VoiceCommands]; the recogniser's other guesses are offered in the suggestion strip afterwards.
 */
internal class VoiceInput(private val ime: GlassIME) {
    private var rec: SpeechRecognizer? = null
    private var panel: VoicePanel? = null
    /** What was heard so far in this session (shown while you speak). */
    private var partial = ""

    fun available() = SpeechRecognizer.isRecognitionAvailable(ime)

    /** "Voice on the phone only" is switched on (it needs Android 12's on-device recogniser). */
    private fun onDeviceOnly() = ime.prefs.getBoolean(Prefs.VOICE_OFFLINE, false)

    fun hasMic() = ime.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** The 🎤 tool: listens, or first asks for the microphone (in a small screen of the app: a keyboard can't ask). */
    fun toggle() {
        if (ime.mode == Mode.VOICE) { stop(); return }
        // a password is never said out loud to the speech service (the keyboard doesn't learn or send what is typed there either)
        if (ime.password() && !ime.boxOn) { Toast.makeText(ime, R.string.voice_not_in_password, Toast.LENGTH_SHORT).show(); return }
        if (onDeviceOnly()) {
            if (Build.VERSION.SDK_INT < 31 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(ime)) {
                Toast.makeText(ime, R.string.voice_offline_unavailable, Toast.LENGTH_LONG).show(); return
            }
        } else if (!available()) { Toast.makeText(ime, R.string.voice_no_service, Toast.LENGTH_LONG).show(); return }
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
        val onDevice = onDeviceOnly() && Build.VERSION.SDK_INT >= 31
        val r = runCatching {
            if (onDevice) SpeechRecognizer.createOnDeviceSpeechRecognizer(ime) else SpeechRecognizer.createSpeechRecognizer(ime)
        }.getOrNull()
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
                if (partial.isNotBlank()) { finish(partial, emptyList()); return }
                // on the phone only, a language that isn't downloaded yet: the phone is asked to download it (Android 13+)
                val missing = error == 12 || error == 13
                if (onDevice && missing && Build.VERSION.SDK_INT >= 33) {
                    runCatching { r.triggerModelDownload(intent()) }
                    panel?.status(ime.getString(R.string.voice_offline_downloading), true)
                } else panel?.status(ime.getString(if (onDevice && missing) R.string.voice_offline_lang_missing else message(error)), true)
                panel?.level(0f)
                destroy()
            }
            override fun onResults(results: Bundle?) {
                val all = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty().map { it.trim() }.filter { it.isNotEmpty() }
                val best = all.firstOrNull() ?: partial
                finish(best, all.drop(1).filter { it != best })
            }
            override fun onPartialResults(partialResults: Bundle?) {
                val p = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: return
                if (p.isNotBlank()) { partial = p; panel?.heard(p) }
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        runCatching { r.startListening(intent()) }.onFailure { panel?.status(ime.getString(R.string.voice_not_working), true); destroy() }
    }

    /** What the recogniser is asked for: the language, what was heard so far, and up to 4 guesses (the others are offered after). */
    private fun intent(): Intent {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale(ime.lang))
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 4)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ime.packageName)
        if (ime.privateMode() || onDeviceOnly()) i.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        return i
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

    private fun finish(text: String, others: List<String>) {
        destroy()
        val t = text.trim()
        ime.showMode(Mode.KEYS)
        if (t.isNotEmpty()) ime.commitSpoken(t, others)
    }

    companion object {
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
            var s = spoken.trim(' ')
            if (capital && s.isNotEmpty() && s[0].isLowerCase()) s = s[0].uppercaseChar() + s.substring(1)
            // a mark or a line break said first sticks to what is already there
            val needSpace = s.isNotEmpty() && s[0] !in ",.?!:;،؛؟\n" &&
                before.isNotEmpty() && !before.last().isWhitespace() && before.last() !in "([{«\"'"
            return (if (needSpace) " " else "") + s
        }
    }
}

/** What voice wrote last: kept so the recogniser's other guesses can take its place from the suggestion strip. */
internal class VoiceWritten(val text: String, val others: List<String>, val before: String, val capital: Boolean, val lang: String)

/**
 * Writes what was said where the keys type (the field, or the translation box when it is open), with spoken marks
 * turned into marks. "امسح" alone deletes what voice wrote last (or else the last word). The words are learned.
 */
internal fun GlassIME.commitSpoken(said: String, others: List<String> = emptyList()) {
    val commands = prefs.getBoolean(Prefs.VOICE_COMMANDS, true)
    if (commands && VoiceCommands.isDelete(said, lang)) {
        val last = voiceLast
        if (last != null && textBefore(last.text.length) == last.text) replaceBefore(last.text.length, "") else deleteWordBack()
        voiceLast = null
        updateShiftAuto(); updateSuggestions(); return
    }
    val before = textBefore(48)
    val capital = isLatin && shift == 1
    val out = spokenText(said, before, capital, commands)
    commit(out)
    learnSpoken(out, before)
    voiceLast = VoiceWritten(out, others.filter { it.isNotBlank() && it != said }.distinct().take(3), before, capital, lang)
    updateShiftAuto(); updateSuggestions()
}

internal fun GlassIME.spokenText(said: String, before: String, capital: Boolean, commands: Boolean = prefs.getBoolean(Prefs.VOICE_COMMANDS, true)) =
    VoiceInput.spaced(if (commands) VoiceCommands.apply(said, lang) else said, before.takeLast(2), capital)

/** The words that were said, learned like typed ones (never in incognito or with learning off). */
internal fun GlassIME.learnSpoken(text: String, before: String) {
    if (!learning()) return
    val d = dict(lang)
    val ctx = before.split(Regex("[^\\p{L}\\p{M}'’]+")).filter { it.isNotEmpty() }
    var prev2 = ctx.getOrNull(ctx.size - 2); var prev = ctx.lastOrNull()
    // a mark ends the sentence: the next word doesn't follow the one before it
    for (part in Regex("[\\p{L}\\p{M}'’]+|[.?!؟\n]").findAll(text).map { it.value }) {
        if (!part[0].isLetter()) { prev = null; prev2 = null; continue }
        d.learn(part, prev, 1, prev2); Stats.word()
        prev2 = prev; prev = part
    }
}

/** The strip offers the recogniser's other guesses right after voice wrote something; a tap puts one in its place. */
internal fun GlassIME.voiceAlternatives(): List<String>? {
    val v = voiceLast ?: return null
    if (v.lang != lang || textBefore(v.text.length) != v.text) { voiceLast = null; return null }
    // kept with no guesses left too: "امسح" still takes the whole of what voice wrote
    return v.others.ifEmpty { null }
}

internal fun GlassIME.useVoiceAlternative(alt: String) {
    val v = voiceLast ?: return
    if (textBefore(v.text.length) != v.text) { voiceLast = null; return }
    val out = spokenText(alt, v.before, v.capital)
    replaceBefore(v.text.length, out)
    // the guess that was picked is the right one: learned a little more firmly
    learnSpoken(out, v.before); learnSpoken(out, v.before)
    val said = v.others.toMutableList().apply { remove(alt) }
    voiceLast = VoiceWritten(out, said, v.before, v.capital, v.lang)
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
