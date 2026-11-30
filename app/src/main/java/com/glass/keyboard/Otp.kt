package com.glass.keyboard

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony

/** Finds the verification code in an SMS ("Your code is 482913"). Pure text work: nothing is read or kept from the message. */
object Otp {
    private val KEYWORDS = Regex(
        "code|otp|pin|passcode|password|verification|verify|one[- ]time|2fa|security|confirm|" +
            "رمز|كود|الكود|تحقق|التحقق|تفعيل|سري|كلمة المرور|تأكيد|التأكيد",
        RegexOption.IGNORE_CASE)
    private val NUMBER = Regex("(?<![\\d.])(\\d{3}[- ]\\d{3}|\\d{4,8})(?!\\d)")

    fun normalizeDigits(s: String): String = buildString(s.length) {
        for (c in s) append(when (c) { in '٠'..'٩' -> '0' + (c - '٠'); in '۰'..'۹' -> '0' + (c - '۰'); else -> c })
    }

    /** The code in [message], or null when it doesn't look like a verification message. */
    fun extract(message: String): String? {
        val text = normalizeDigits(message)
        val keywords = KEYWORDS.findAll(text).map { it.range.first }.toList()
        if (keywords.isEmpty()) return null
        val numbers = NUMBER.findAll(text).toList()
        if (numbers.isEmpty()) return null
        // the number nearest to a keyword ("code: 1234", "1234 is your code")
        val best = numbers.minByOrNull { n -> keywords.minOf { k -> kotlin.math.abs(n.range.first - k) } } ?: return null
        return best.value.replace(Regex("[- ]"), "")
    }
}

/**
 * The latest code, held in memory only: never written to a file or the clipboard, forgotten after 10 minutes,
 * after you use it, or when the app process ends.
 */
object OtpHolder {
    private const val SHOW_MS = 10 * 60_000L
    private const val REMEMBER_MS = 30 * 60_000L
    private var code: String? = null
    private var at = 0L
    private val seen = HashMap<String, Long>()
    @Volatile var onChange: (() -> Unit)? = null

    @Synchronized fun offer(c: String) { code = c; at = System.currentTimeMillis(); seen[c] = at; onChange?.invoke() }
    @Synchronized fun current(): String? = code?.takeIf { System.currentTimeMillis() - at < SHOW_MS }
    @Synchronized fun consume() { code = null }

    /** True for a code that came in lately: the keyboard must not learn it as a number you type. */
    @Synchronized fun isRecent(token: String): Boolean {
        val now = System.currentTimeMillis()
        seen.entries.removeAll { now - it.value > REMEMBER_MS }
        return token in seen
    }
}

class OtpReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        if (!Prefs.of(context).getBoolean(Prefs.OTP, false)) return
        val body = Telephony.Sms.Intents.getMessagesFromIntent(intent).joinToString("") { it.messageBody ?: "" }
        Otp.extract(body)?.let { OtpHolder.offer(it) }
    }
}
