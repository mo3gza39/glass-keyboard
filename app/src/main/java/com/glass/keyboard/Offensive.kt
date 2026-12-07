package com.glass.keyboard

/**
 * Swear words and slurs that the keyboard never offers on its own: not as a suggestion, a next-word prediction or an
 * auto-correction (the word lists come from film subtitles, which are full of them). Typing one yourself always works,
 * and one you use often (learned twice or more) is offered again. "Block offensive words" in the settings turns this off.
 *
 * Whole words only, in lower case; Arabic is compared without diacritics and with one alef.
 */
object Offensive {
    private val EN = setOf(
        "fuck", "fucks", "fucked", "fucker", "fuckers", "fucking", "fuckin", "motherfucker", "motherfuckers", "motherfucking",
        "shit", "shits", "shitty", "shitting", "bullshit", "horseshit", "bitch", "bitches", "bitchy",
        "cunt", "cunts", "dickhead", "cocksucker", "pussy", "pussies", "twat",
        "whore", "whores", "slut", "sluts", "slutty", "skank", "bastard", "bastards", "asshole", "assholes",
        "arsehole", "jackass", "dumbass", "bollocks", "wanker", "wankers", "wank", "titties", "boobs", "jizz",
        "blowjob", "handjob", "dildo", "nigger", "niggers", "nigga", "niggas", "faggot", "faggots",
        "dyke", "dykes", "tranny", "retard", "retards", "retarded", "spic", "spics", "chink", "chinks", "kike", "kikes", "gook",
        "wetback", "coon", "coons", "raghead", "towelhead", "paki", "beaner", "honky",
    )
    private val AR = setOf(
        "كس", "كسم", "كسمك", "كسمكم", "كسك", "كسها", "كسختك", "كسامك", "زب", "زبي", "زبك", "زبر", "طيز", "طيزك", "طيزي",
        "شرموط", "شرموطه", "شرموطة", "شراميط", "شرموطا", "متناك", "متناكه", "متناكة", "متناكين", "منيك", "منيوك", "منيوكه", "نيك",
        "نيكه", "انيك", "انيكك", "ينيك", "تتناك", "اتناك", "خول", "خولات", "عرص", "عرصه", "عرصة", "معرص", "معرصين", "لبوه", "لبوة",
        "قحبه", "قحبة", "قحاب", "زانيه", "زانية", "عاهره", "عاهرة", "عاهرات", "مخنث", "لوطي", "بزاز", "بزازك",
    )
    private val FR = setOf(
        "putain", "pute", "putes", "merde", "merdes", "connard", "connards", "connasse", "salope", "salopes", "salaud", "salauds",
        "enculé", "encule", "enculés", "enculer", "couille", "couilles", "nique", "niquer",
        "pédé", "pede", "pédés", "tapette", "gouine", "bougnoule", "négro", "negro", "bâtard", "batard", "branleur",
    )
    private val ES = setOf(
        "puta", "putas", "puto", "putos", "mierda", "mierdas", "coño", "cojones", "joder", "jodido", "jodida", "cabrón", "cabron",
        "cabrones", "pendejo", "pendeja", "pendejos", "gilipollas", "verga", "vergas", "chingar", "chingada",
        "chingado", "culero", "maricón", "maricon", "marica", "zorra", "zorras", "hijoputa", "malparido", "follar", "panocha",
        "negrata", "sudaca",
    )
    private val DE = setOf(
        "scheiße", "scheisse", "scheiß", "scheiss", "fick", "ficken", "fickt", "gefickt", "ficker", "arschloch", "arschlöcher",
        "fotze", "fotzen", "hure", "huren", "hurensohn", "wichser", "wichsen", "schlampe", "schlampen", "miststück",
        "mistkerl", "titten", "neger", "schwuchtel", "kanake", "kanaken", "spast", "spasti", "missgeburt", "drecksau", "pisser", "votze",
    )

    private val byLang = mapOf("en" to EN, "ar" to AR, "fr" to FR, "es" to ES, "de" to DE)

    private fun key(lang: String, w: String): String {
        val l = w.lowercase().trim('\'', '’', '.', ',', '!', '?', '؟', '"')
        return if (lang != "ar") l else l.filter { it !in 'ً'..'ْ' && it != 'ـ' }.map { if (it in "أإآٱ") 'ا' else it }.joinToString("")
    }

    /** True when [word] is on [lang]'s list (English is always checked too: it is mixed into every language). */
    fun has(lang: String, word: String): Boolean {
        val k = key(lang, word)
        return byLang[lang]?.contains(k) == true || (lang != "en" && EN.contains(word.lowercase()))
    }
}
