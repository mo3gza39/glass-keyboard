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
    /** What was heard so far in this stretch of speech (shown while you speak). */
    private var partial = ""
    /** ✓ was tapped: the next result is the last one. */
    private var stopping = false
    /** Something was written in this session (a silence then only means a pause, not "heard nothing"). */
    private var wrote = false
    /** Silences in a row: three and the keyboard stops listening by itself. */
    private var silences = 0
    /** Text before the cursor when this stretch began (the words being spoken sit after it, not yet written). */
    private var before: String? = null
    /** The words being spoken are shown in the field itself, marked as not written yet. */
    private var live = false
    /** Incognito: the on-device recogniser had no model for this language, so the usual one is asked to stay offline. */
    private var onDeviceFailed = false
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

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

    fun attach(p: VoicePanel) {
        panel = p; stopping = false; wrote = false; silences = 0; onDeviceFailed = false
        ime.sounds.play('v')
        // the start sound is over before the microphone opens, so it is not heard as speech
        main.postDelayed({ if (panel === p) start() }, 260)
    }

    /**
     * Incognito on Android 12+: the recogniser that runs on the phone itself, when it has one, so nothing said can leave
     * the phone. Otherwise the usual one (asked to prefer the phone in incognito).
     */
    private fun onDevice() = ime.privateMode() && !onDeviceFailed && android.os.Build.VERSION.SDK_INT >= 31 &&
        runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(ime) }.getOrDefault(false)

    /** Listens for one stretch of speech; [segment] then writes it and listens again, until ✓. */
    private fun start() {
        main.removeCallbacksAndMessages(null)
        destroy()
        partial = ""; before = null
        val r = runCatching {
            if (onDevice() && android.os.Build.VERSION.SDK_INT >= 31) SpeechRecognizer.createOnDeviceSpeechRecognizer(ime)
            else SpeechRecognizer.createSpeechRecognizer(ime)
        }.getOrNull() ?: run { panel?.status(ime.getString(R.string.voice_no_service), true); return }
        val device = onDevice()
        rec = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { panel?.status(ime.getString(R.string.voice_listening)) }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) { panel?.level(rmsdB) }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { panel?.level(0f) }
            override fun onError(error: Int) {
                if (rec !== r) return
                // with words already heard, a late error (timeout at the end) still writes them
                if (partial.isNotBlank()) { segment(partial); return }
                // the phone's own recogniser has no model for this language: the usual one, asked to stay offline
                if (device && (error == 12 || error == 13)) { onDeviceFailed = true; start(); return }
                // "not allowed" while the keyboard has the microphone: the speech service itself is refused (it has no
                // microphone permission, or won't record for a keyboard in the background). Its own screen still works.
                if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS && hasMic()) { clearLive(); destroy(); viaScreen(); return }
                val silence = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                // a pause between sentences: keep listening (three silences in a row and it stops)
                if (silence && stopping) { close(); return }
                if (silence && wrote && ++silences < 3) { listenAgain(); return }
                if (silence && wrote) { close(); return }
                clearLive()
                panel?.status(ime.getString(message(error)), true)
                panel?.level(0f)
                destroy()
            }
            override fun onResults(results: Bundle?) {
                if (rec !== r) return
                val best = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                segment(best.ifBlank { partial })
            }
            override fun onPartialResults(partialResults: Bundle?) {
                if (rec !== r) return
                val p = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: return
                if (p.isNotBlank()) { partial = p; panel?.heard(p); showLive(p) }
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

    private fun listenAgain() {
        destroy()
        main.postDelayed({ if (panel != null && !stopping) start() else if (stopping) close() }, 120)
    }

    /** One stretch of speech is over: it is written (spoken commands done), then the keyboard listens again unless ✓. */
    private fun segment(text: String) {
        destroy()
        write(text)
        if (stopping) close() else { silences = 0; listenAgain() }
    }

    /** Capital at a sentence start (Latin letters): after nothing, or after . ? ! */
    private fun capital(b: String) = ime.isLatin && (ime.shift == 1 || b.isBlank() || b.trimEnd().lastOrNull()?.let { it in ".?!" } == true)

    /** Shows the words being spoken in the field, marked as not written yet (the field's own underline). */
    private fun showLive(p: String) {
        if (ime.boxOn) return
        val ic = ime.currentInputConnection ?: return
        val b = before ?: ime.textBefore(2).also { before = it }
        ic.setComposingText(spaced(p, b, capital(b)), 1)
        live = true
    }

    /** Takes the unwritten words out of the field again (✕, or an error). */
    private fun clearLive() {
        if (!live) return
        live = false
        ime.currentInputConnection?.let { it.setComposingText("", 1); it.finishComposingText() }
    }

    private fun write(text: String) {
        val t = text.trim()
        if (t.isEmpty()) { clearLive(); return }
        if (isDeleteCommand(ime.lang, t)) {
            clearLive()
            val tb = ime.textBefore(96)
            val n = ime.tailWords(tb, 1)
            if (n > 0) ime.replaceBefore(n, "")
            before = null
            ime.updateShiftAuto(); ime.updateSuggestions()
            return
        }
        val said = applyCommands(ime.lang, t)
        if (said.isEmpty()) { clearLive(); return }
        val b = before ?: ime.textBefore(2)
        val out = spaced(said, b, capital(b))
        val ic = ime.currentInputConnection
        if (live && ic != null) { ic.setComposingText(out, 1); ic.finishComposingText(); live = false } else ime.commit(out)
        before = null
        wrote = true
        if (ime.learning()) Stats.spoken(said)
        ime.updateShiftAuto(); ime.updateSuggestions()
    }

    /** ✓: stop listening; what was heard is written when the recogniser hands in its last result. */
    fun stop() {
        stopping = true
        val r = rec
        if (r == null) { close(); return }
        panel?.status(ime.getString(R.string.voice_finishing))
        runCatching { r.stopListening() }
    }

    /** Done: whatever is shown in the field is kept, and the letters come back. */
    private fun close() {
        main.removeCallbacksAndMessages(null)
        ime.sounds.play('e')
        if (live) { ime.currentInputConnection?.finishComposingText(); live = false }
        destroy()
        ime.showMode(Mode.KEYS)
    }

    /** Leaves without writing what is still being heard (✕, another panel, the keyboard closed). */
    fun cancel() { main.removeCallbacksAndMessages(null); runCatching { rec?.cancel() }; clearLive(); destroy() }

    private fun destroy() { runCatching { rec?.destroy() }; rec = null }

    fun detached(p: VoicePanel) { if (panel === p) { panel = null; cancel() } }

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

        private const val PUNCT = ".,،?؟!:;\n"

        /** Spoken commands that type a mark anywhere in what was said (a phrase, so it is rarely meant as words). */
        private val MARKS = mapOf(
            "ar" to listOf("علامة استفهام" to "؟", "علامه استفهام" to "؟", "علامة تعجب" to "!", "علامه تعجب" to "!",
                "سطر جديد" to "\n", "فاصلة" to "،", "فاصله" to "،", "نقطتين" to ":"),
            "en" to listOf("question mark" to "?", "exclamation mark" to "!", "exclamation point" to "!", "new line" to "\n", "comma" to ",", "colon" to ":"),
            "fr" to listOf("point d'interrogation" to "?", "point d'exclamation" to "!", "nouvelle ligne" to "\n", "à la ligne" to "\n", "virgule" to ",", "deux points" to ":"),
            "es" to listOf("signo de interrogación" to "?", "signo de exclamación" to "!", "nueva línea" to "\n", "coma" to ",", "dos puntos" to ":"),
            "de" to listOf("Fragezeichen" to "?", "Ausrufezeichen" to "!", "neue Zeile" to "\n", "Komma" to ",", "Doppelpunkt" to ":")
        )
        /** "Full stop" only as the last word said: in the middle of a sentence it is usually just the word (نقطة مهمة). */
        private val STOP = mapOf("ar" to listOf("نقطة", "نقطه", "نقطه آخر السطر"), "en" to listOf("period", "full stop"),
            "fr" to listOf("point"), "es" to listOf("punto"), "de" to listOf("Punkt"))
        private val DELETE = mapOf("ar" to listOf("امسح", "مسح", "امسح دي", "امسح ده", "امسح دا", "امسحها", "امسحه", "امسح الكلمه دي", "امسح اخر كلمه", "امسح الكلمه"),
            "en" to listOf("delete", "delete that", "delete last word", "backspace"), "fr" to listOf("efface", "supprime", "efface le dernier mot"),
            "es" to listOf("borra", "borrar", "borra la última palabra"), "de" to listOf("lösch das", "löschen", "letztes Wort löschen"))

        /** What was said is only a delete command ("امسح"): the last word goes instead of being written. */
        fun isDeleteCommand(lang: String, said: String): Boolean {
            // recognisers spell the same words differently (اخر/آخر, كلمه/كلمة, دى/دي)
            fun plain(s: String) = if (lang == "ar") com.glass.keyboard.lex.Norm.of("ar", s) else s
            val w = plain(said.trim().trimEnd('.', '!', '،', ',').trim())
            return DELETE[lang].orEmpty().any { plain(it).equals(w, ignoreCase = true) }
        }

        /** The spoken marks typed as marks: "تمام علامة استفهام" → "تمام؟", "see you new line" → "see you\n". */
        fun applyCommands(lang: String, said: String): String {
            var s = " " + said.trim() + " "
            for ((w, m) in MARKS[lang].orEmpty()) s = Regex("(?i)(?<=\\s)" + Regex.escape(w) + "(?=\\s)").replace(s, Regex.escapeReplacement(m))
            for (w in STOP[lang].orEmpty().sortedByDescending { it.length }) {
                val r = Regex("(?i)\\s" + Regex.escape(w) + "\\s*$")
                if (r.containsMatchIn(s)) { s = r.replace(s, "."); break }
            }
            // no space before a mark, one after it (none after a new line)
            s = Regex(" +([.,،?؟!:;])").replace(s, "$1")
            s = Regex(" *\n *").replace(s, "\n")
            s = Regex("([.,،?؟!:;])(?=[^\\s.,،?؟!:;\n])").replace(s, "$1 ")
            return s.trim(' ')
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
            val needSpace = before.isNotEmpty() && !before.last().isWhitespace() && before.last() !in "([{«\"'" &&
                s.firstOrNull()?.let { it in PUNCT } != true
            return (if (needSpace) " " else "") + s
        }
    }
}

/** Writes what was said where the keys type (the field, or the translation box when it is open). */
internal fun GlassIME.commitSpoken(text: String) {
    val before = textBefore(2)
    commit(VoiceInput.spaced(text, before, capital = isLatin && shift == 1))
    if (learning()) Stats.spoken(text)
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
