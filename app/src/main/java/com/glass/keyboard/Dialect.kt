package com.glass.keyboard

/**
 * Egyptian Arabic -> Modern Standard Arabic, word by word, before translating. The on-device translator only knows
 * MSA: "هشوف وارد عليك" came out as "Hashov Ward on you"; after this it gets "سأرى وأرد عليك".
 * Only common words and the first-person verbs are covered, so a sentence can still come out partly literal.
 */
object Dialect {
    /** Matching form: no diacritics or tatweel, alef forms as ا, ة as ه, ى as ي. */
    fun key(s: String): String = buildString(s.length) {
        for (c in s) when (c) {
            'أ', 'إ', 'آ', 'ٱ' -> append('ا'); 'ة' -> append('ه'); 'ى' -> append('ي')
            in 'ً'..'ْ', 'ٰ', 'ـ' -> {}
            else -> append(c)
        }
    }

    private fun map(vararg pairs: Pair<String, String>): Map<String, String> = pairs.associate { key(it.first) to it.second }

    private val PHRASES = map(
        "مش عارف" to "لا أعرف", "مش عارفة" to "لا أعرف", "مش فاهم" to "لا أفهم", "مش فاهمة" to "لا أفهم",
        "عامل ايه" to "كيف حالك", "عاملة ايه" to "كيف حالك", "على فكرة" to "بالمناسبة", "ولا يهمك" to "لا تهتم",
        "مش مشكلة" to "لا مشكلة", "عشان كده" to "لذلك", "علشان كده" to "لذلك", "يعني ايه" to "ماذا يعني", "مش كده" to "أليس كذلك"
    )

    private val WORDS = map(
        "عايز" to "أريد", "عاوز" to "أريد", "عايزة" to "أريد", "عاوزة" to "أريد", "عايزين" to "نريد", "عاوزين" to "نريد",
        // left out on purpose: words that are also common in standard Arabic with another meaning (قوي strong, حد limit, بارد cold)
        "مش" to "ليس", "مفيش" to "لا يوجد", "ايه" to "ماذا", "ليه" to "لماذا", "فين" to "أين", "امتى" to "متى",
        "ازاي" to "كيف", "ازيك" to "كيف حالك", "ازيكم" to "كيف حالكم", "مين" to "من", "كده" to "هكذا", "كدا" to "هكذا",
        "دلوقتي" to "الآن", "دلوقت" to "الآن", "بكرة" to "غدا", "النهاردة" to "اليوم", "امبارح" to "أمس",
        "عشان" to "لأن", "علشان" to "لأن", "اوي" to "جدا", "كويس" to "جيد", "كويسة" to "جيدة", "وحش" to "سيء",
        "حاجة" to "شيء", "حاجات" to "أشياء", "كتير" to "كثير", "كتيرة" to "كثيرة", "شوية" to "قليلا", "خالص" to "تماما",
        "دي" to "هذه", "ده" to "هذا", "دا" to "هذا", "دول" to "هؤلاء", "اللي" to "الذي", "احنا" to "نحن", "انتو" to "أنتم",
        "انتوا" to "أنتم", "هما" to "هم", "انتي" to "أنتِ", "معلش" to "آسف", "ماشي" to "حسنا", "زي" to "مثل",
        "ايوه" to "نعم", "ايوة" to "نعم", "ايوا" to "نعم", "برضو" to "أيضا", "برضه" to "أيضا", "برده" to "أيضا",
        "لسه" to "ما زال", "لسة" to "ما زال", "كمان" to "أيضا", "تاني" to "مرة أخرى", "فلوس" to "مال", "عيل" to "طفل",
        "عيال" to "أطفال", "شغل" to "عمل", "الشغل" to "العمل", "يلا" to "هيا", "ليا" to "لي", "عليا" to "علي",
        "معايا" to "معي", "معاك" to "معك", "معاكي" to "معك", "وحشتني" to "اشتقت إليك", "وحشتيني" to "اشتقت إليك",
        "عارف" to "أعرف", "عارفة" to "أعرف", "فاكر" to "أتذكر", "محدش" to "لا أحد", "بس" to "لكن",
        "بتاعي" to "الخاص بي", "بتاعك" to "الخاص بك", "بتاعه" to "الخاص به", "اهو" to "ها هو", "جامد" to "رائع"
    )

    /** First-person verbs as said (أشوف = I see) -> MSA. With ب in front it is the present, with ه / ح the future. */
    private val VERBS = map(
        "اشوف" to "أرى", "اروح" to "أذهب", "اعمل" to "أعمل", "اقول" to "أقول", "اكلم" to "أكلم", "اجي" to "آتي", "ارد" to "أرد",
        "اكتب" to "أكتب", "اقرا" to "أقرأ", "اكل" to "آكل", "اشرب" to "أشرب", "انام" to "أنام", "اصحى" to "أستيقظ",
        "اخلص" to "أنهي", "ابعت" to "أرسل", "اتصل" to "أتصل", "اسال" to "أسأل", "استنى" to "أنتظر", "اقعد" to "أجلس",
        "انزل" to "أنزل", "اطلع" to "أخرج", "ادفع" to "أدفع", "اجيب" to "أحضر", "اخد" to "آخذ", "ادي" to "أعطي",
        "اعرف" to "أعرف", "افهم" to "أفهم", "احب" to "أحب", "اكره" to "أكره", "اسيب" to "أترك", "الاقي" to "أجد",
        "ادور" to "أبحث", "افتكر" to "أتذكر", "انسى" to "أنسى", "اشتغل" to "أعمل", "اذاكر" to "أذاكر", "العب" to "ألعب",
        "اركب" to "أركب", "امشي" to "أمشي", "اتكلم" to "أتكلم", "اقابل" to "أقابل", "اساعد" to "أساعد", "اوصل" to "أصل"
    )
    private val SUFFIXES = listOf("", "ك", "كي", "كم", "ه", "ها", "هم", "ني", "نا", "لك", "لي", "له", "لها", "لكم")

    /** [k] (matching form) as a first-person verb, maybe with an object pronoun after it: the MSA form, or null. */
    private fun verb(k: String): String? {
        for (suf in SUFFIXES) {
            if (!k.endsWith(suf) || k.length - suf.length < 2) continue
            val v = VERBS[k.substring(0, k.length - suf.length)] ?: continue
            return if (suf.isNotEmpty() && v.endsWith('ى')) v.dropLast(1) + "ا" + suf else v + suf   // أرى + ك = أراك
        }
        return null
    }

    /** One word in MSA, or null to keep it as it is. */
    fun word(w: String): String? {
        val k = key(w)
        WORDS[k]?.let { return it }
        verb(k)?.let { return it }
        if (k.length >= 3) {
            val rest = k.substring(1)
            when (k[0]) {
                'ه', 'ح' -> (verb("ا$rest") ?: verb(rest))?.let { return "س$it" }          // هشوف -> سأرى
                'ب' -> verb("ا$rest")?.let { return it }   // بشوف -> أرى (only this form: "بارد" is "cold", not "I reply")
                'و', 'ف' -> word(w.substring(1))?.let { return k[0] + it }                  // وارد -> وأرد
            }
        }
        return null
    }

    fun toMsa(text: String): String {
        val parts = Regex("[\\p{L}\\p{M}]+|[^\\p{L}\\p{M}]+").findAll(text).map { it.value }.toList()
        val out = StringBuilder(text.length + 16)
        var i = 0
        while (i < parts.size) {
            val p = parts[i]
            if (!p[0].isLetter()) { out.append(p); i++; continue }
            // two words with only spaces between them: a set phrase?
            if (i + 2 < parts.size && parts[i + 1].isBlank()) {
                val ph = PHRASES[key(p) + " " + key(parts[i + 2])]
                if (ph != null) { out.append(ph); i += 3; continue }
            }
            out.append(word(p) ?: p); i++
        }
        return out.toString()
    }
}
