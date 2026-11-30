package com.glass.keyboard

import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Google Translate's free web endpoint (the one its own web page uses): no key, no account. It is not an official API,
 * so it can stop working or refuse when asked too often; the caller then falls back to the on-device model.
 * Microsoft's equivalent (Edge's free token) was tried too: its token address answers 404 now, so it is not used.
 */
object OnlineTranslate {
    /** The translation, or null when Google can't be reached or refused. */
    fun google(from: String, to: String, text: String): String? {
        val url = "https://translate.googleapis.com/translate_a/single?client=gtx&dt=t&sl=$from&tl=$to&q=" + URLEncoder.encode(text, "UTF-8")
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 3000; c.readTimeout = 4000
        try {
            if (c.responseCode != 200) return null
            return parse(c.inputStream.bufferedReader().use { it.readText() })
        } finally { c.disconnect() }
    }

    /** The answer is [[["translated part", "source part", ...], ...], ...]: the parts joined, in order. */
    fun parse(json: String): String? {
        val parts = runCatching { JSONArray(json).getJSONArray(0) }.getOrNull() ?: return null
        val sb = StringBuilder()
        for (i in 0 until parts.length()) parts.optJSONArray(i)?.let { p -> if (!p.isNull(0)) sb.append(p.optString(0)) }
        return sb.toString().trim().ifEmpty { null }
    }
}
