package com.glass.keyboard

/**
 * The release notes are written once per language in BUILD_NOTES.md, each part under a `<!--lang:xx-->` line (invisible
 * on GitHub, which shows all of them). The app shows the part for the phone's language, English when it has none, and
 * the whole text for older releases that were written in a single language.
 */
object Notes {
    private val marker = Regex("""(?m)^<!--lang:([a-z]{2})-->\s*$""")

    fun forLang(md: String, lang: String): String {
        val body = md.substringBefore("\n---\n")           // the fingerprints under the notes are not notes
        val marks = marker.findAll(body).toList()
        if (marks.isEmpty()) return body.trim()
        val parts = marks.mapIndexed { i, m -> m.groupValues[1] to body.substring(m.range.last + 1, marks.getOrNull(i + 1)?.range?.first ?: body.length).trim() }.toMap()
        return (parts[lang] ?: parts["en"] ?: parts.values.first()).trim()
    }

    /** The APK's SHA-256 the release lists (the last 64-digit hash in code quotes; the one before it is the signing key's). */
    fun fileSha(md: String): String =
        Regex("""`([0-9a-f]{64})`""").findAll(md).lastOrNull()?.groupValues?.get(1) ?: ""
}
