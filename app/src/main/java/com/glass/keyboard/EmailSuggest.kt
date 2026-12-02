package com.glass.keyboard

/**
 * Suggestions in email fields: your own addresses first (the ones saved in the settings, then ones you typed before),
 * then the common mail domains: "@gmail.com" before the @, and the rest of the domain after it ("@g" → "@gmail.com").
 */
object EmailSuggest {
    val DOMAINS = listOf("gmail.com", "yahoo.com", "hotmail.com", "outlook.com", "icloud.com")
    private val EMAIL = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]{2,}$")

    fun isEmail(s: String) = EMAIL.matches(s)

    /** The addresses saved in the settings (one per line or comma). */
    fun saved(raw: String?): List<String> = (raw ?: "").split('\n', ',', ' ').map { it.trim() }.filter { isEmail(it) }.distinct()

    /**
     * Up to three suggestions for [tail] (what is typed of the address so far), best first. Full addresses
     * replace what is typed; ones starting with "@" replace the part from the @ on.
     */
    fun build(tail: String, own: List<String>): List<String> {
        val out = ArrayList<String>()
        own.filter { it.startsWith(tail, ignoreCase = true) && !it.equals(tail, ignoreCase = true) }.forEach { if (out.none { o -> o.equals(it, true) }) out += it }
        val at = tail.indexOf('@')
        if (at < 0) { if (tail.isNotEmpty()) DOMAINS.take(3).forEach { out += "@$it" } }
        else {
            val dom = tail.substring(at + 1)
            DOMAINS.filter { it.startsWith(dom, ignoreCase = true) && !it.equals(dom, true) }.forEach { out += "@$it" }
        }
        return out.take(3)
    }

    /** Best in the middle of the strip, the next where the eye starts (left for addresses), then the other side. */
    fun slots(l: List<String>): List<String> = listOf(l.getOrElse(1) { "" }, l.getOrElse(0) { "" }, l.getOrElse(2) { "" })
}
