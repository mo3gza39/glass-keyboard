package com.glass.keyboard

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Online translation with MyMemory (api.mymemory.translated.net): a public translation API that is free to use without
 * a key, an account or a card. Anonymous use allows about 5,000 characters a day; with an email address given in the
 * settings (sent along as "de", as MyMemory asks) about 50,000. When it can't be reached, refuses, or the day's
 * allowance is used up, the caller falls back to the on-device model.
 *
 * It replaces Google's free web endpoint, which sends Android's own client away to its "unusual traffic" page, so
 * online translation never worked on a phone.
 */
object OnlineTranslate {
    private const val BASE = "https://api.mymemory.translated.net/get"
    /** MyMemory takes at most 500 bytes of text per request; longer text goes in pieces cut at sentence or word ends. */
    const val MAX_BYTES = 450
    /** True when the last answer said the day's free allowance is used up (the caller then stops asking for a while). */
    @Volatile var quotaFinished = false
        private set

    /** The translation, or null when MyMemory can't be reached, refused, or the day's allowance is used up. */
    fun translate(from: String, to: String, text: String, email: String? = null): String? {
        val parts = chunks(text)
        if (parts.isEmpty()) return null
        val out = ArrayList<String>()
        for (p in parts) out += request(from, to, p, email) ?: return null
        return out.joinToString(" ").trim().ifEmpty { null }
    }

    private fun request(from: String, to: String, text: String, email: String?): String? {
        var url = "$BASE?langpair=$from%7C$to&q=" + URLEncoder.encode(text, "UTF-8")
        if (!email.isNullOrBlank() && '@' in email) url += "&de=" + URLEncoder.encode(email.trim(), "UTF-8")
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 4000; c.readTimeout = 6000
        var res: String? = null
        try {
            if (c.responseCode == 429) { quotaFinished = true; return null }
            if (c.responseCode != 200) return null
            val body = c.inputStream.bufferedReader().use { it.readText() }
            quotaFinished = isQuotaAnswer(body)
            res = parse(body)
            return res
        } finally {
            c.disconnect()
            // the log keeps where it went and how long the text was; never the text, never the email
            NetLog.log(BASE, NetLog.Kind.TRANSLATE, res != null, text.length)
        }
    }

    /**
     * The answer is {"responseData": {"translatedText": "…"}, "responseStatus": 200, "quotaFinished": false, …}. An
     * error comes back the same way, with its message (in capitals) in place of the translation and another status, so
     * only a 200 with the allowance not used up counts.
     */
    fun parse(json: String): String? {
        val o = runCatching { JSONObject(json) }.getOrNull() ?: return null
        if (o.optString("responseStatus") != "200") return null
        if (o.optBoolean("quotaFinished", false)) return null
        val t = o.optJSONObject("responseData")?.optString("translatedText").orEmpty().trim()
        if (t.isEmpty() || t.startsWith("MYMEMORY WARNING", ignoreCase = true)) return null
        return unescape(t)
    }

    /** The answer that says the day's free translations are used up (status 429, or its "MYMEMORY WARNING"). */
    fun isQuotaAnswer(json: String): Boolean {
        val o = runCatching { JSONObject(json) }.getOrNull() ?: return false
        return o.optString("responseStatus") == "429" || o.optBoolean("quotaFinished", false) ||
            o.optJSONObject("responseData")?.optString("translatedText").orEmpty().startsWith("MYMEMORY WARNING", ignoreCase = true)
    }

    /** MyMemory sometimes answers with HTML escapes in the text (&#39; &quot; &amp;): they are turned back into characters. */
    fun unescape(s: String): String {
        if ('&' !in s) return s
        return Regex("&(#\\d+|#x[0-9a-fA-F]+|quot|amp|lt|gt|apos);").replace(s) { m ->
            when (val e = m.groupValues[1]) {
                "quot" -> "\""; "amp" -> "&"; "lt" -> "<"; "gt" -> ">"; "apos" -> "'"
                else -> {
                    val cp = if (e.startsWith("#x")) e.substring(2).toIntOrNull(16) else e.substring(1).toIntOrNull()
                    cp?.takeIf { Character.isValidCodePoint(it) }?.let { String(Character.toChars(it)) } ?: m.value
                }
            }
        }
    }

    /** [text] in pieces of at most [max] bytes (UTF-8), cut after a sentence end, else at a space, else anywhere. */
    fun chunks(text: String, max: Int = MAX_BYTES): List<String> {
        val out = ArrayList<String>()
        var rest = text.trim()
        while (rest.isNotEmpty()) {
            if (rest.toByteArray(Charsets.UTF_8).size <= max) { out += rest; break }
            // the longest start that fits
            var n = 0; var bytes = 0
            while (n < rest.length) {
                val cp = rest.codePointAt(n)
                val b = String(Character.toChars(cp)).toByteArray(Charsets.UTF_8).size
                if (bytes + b > max) break
                bytes += b; n += Character.charCount(cp)
            }
            val head = rest.substring(0, n)
            val cut = head.indexOfLast { it in ".!?؟\n" }.takeIf { it > n / 3 }?.plus(1)
                ?: head.lastIndexOf(' ').takeIf { it > n / 3 }
                ?: n
            out += rest.substring(0, cut).trim()
            rest = rest.substring(cut).trim()
        }
        return out.filter { it.isNotEmpty() }
    }
}
