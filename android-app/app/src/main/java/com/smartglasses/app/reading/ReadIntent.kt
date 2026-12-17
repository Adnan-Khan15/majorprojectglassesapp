package com.smartglasses.app.reading

import com.smartglasses.app.lang.Lang
import java.text.Normalizer

/** What a spoken request wants from the reader. NONE = an ordinary question for the model. */
enum class ReadIntent { NONE, READ, READ_ALL, MEDICINE, EXPIRY, DOSE, CHANGE_LANGUAGE }

/**
 * Finds reading, medicine and dose requests in a transcript: English, Hindi and Marathi, in either
 * script (recognisers write Hindi in Latin letters and English in Devanagari). English always works.
 * Pure. DOSE is deliberately greedy, because those questions must never reach the model.
 */
object IntentMatcher {
    /** Lower case, decomposed, without the nukta dot (पढ़ो = पढो), punctuation as spaces. */
    internal fun plain(s: String): String =
        " " + Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace("़", "")
            .replace(Regex("[^\\p{L}\\p{M}\\p{N}]+"), " ").trim() + " "

    private fun phrases(vararg p: String) = p.map { plain(it) }
    private fun String.hasAny(list: List<String>) = list.any { contains(it) }
    /** Word stems: match at the start of a word. */
    private fun stems(vararg p: String) = p.map { plain(it).trimEnd() }

    private val CHANGE = phrases("change language", "change the language", "change my language", "switch language", "bhasha badlo", "bhasha badalo", "bhasha badla", "bhasha badal",
        "भाषा बदलो", "भाषा बदला", "भाषा बदल", "भाषा बदलिए", "भाषा बदलें", "चेंज लैंग्वेज", "चेंज लँग्वेज")

    private val ALL = phrases("read all", "read it all", "read everything", "read the rest", "read all of it", "read the whole", "read full", "रीड ऑल", "रीड आल",
        "sab padho", "sab pado", "pura padho", "poora padho", "sara padho", "sagla vacha", "sagle vacha", "sagla wacha", "sagale vacha", "sarva vacha", "purna vacha",
        "सब पढ़ो", "सब पढ़िए", "सब कुछ पढ़ो", "सब पढ़ें", "पूरा पढ़ो", "पूरा पढ़िए", "सारा पढ़ो", "बाकी पढ़ो",
        "सगळं वाचा", "सगळे वाचा", "सगळ वाचा", "सगळा वाचा", "सर्व वाचा", "पूर्ण वाचा", "सगळं वाच")

    private val READ = phrases("read", "read this", "read it", "read that", "what is written", "what s written", "what does it say", "what does this say", "what does that say", "रीड",
        "kya likha", "kya likh", "padho", "pado", "padhiye", "padh", "padhkar", "kay lihila", "kay lihile", "kaay lihila", "kay lihla", "vacha", "wacha", "waacha", "vaacha", "vach",
        "क्या लिखा", "पढ़ो", "पढ़िए", "पढ़िये", "पढ़ें", "पढ़", "पढ़कर", "काय लिहिलं", "काय लिहिले", "काय लिहिल", "काय लिहलं", "वाचा", "वाच", "वाचून")
    /** "Read" that is about something else. */
    private val NOT_READ = phrases("read the time", "read my mind")

    private val MEDICINE_WORD = phrases("pill", "pills") + stems("medicine", "medication", "tablet", "capsule", "syrup", "drug", "dava", "dawa", "davai", "dawai", "goli", "golya", "aushadh", "oushadh",
        "मेडिसिन", "टैबलेट", "टॅबलेट", "दवा", "दवाई", "गोली", "गोलियाँ", "गोलियां", "औषध", "गोळी", "गोळ्या", "सिरप", "कैप्सूल")
    private val WHICH = phrases("what", "which", "name", "whats", "what s", "identify", "kaun", "kaunsi", "kon", "konti", "konta", "konte", "kya", "kay", "naam", "nav",
        "कौन", "कौनसी", "कौन सी", "क्या", "नाम", "कोणतं", "कोणते", "कोणती", "कोणता", "काय", "नाव", "व्हाट")

    private val EXPIRY = stems("expir", "expair", "ekspayar", "best before", "use before", "use by", "out of date", "एक्सपायर", "एक्स्पायर", "एक्सपायरी", "समाप्ति", "मुदत", "कालबाह्य")

    private val HOW_MUCH = phrases("how many", "how much", "how often", "when should", "when do i", "when to", "should i", "can i", "could i", "may i", "is it ok to", "is it safe to", "do i need",
        "kitni", "kitna", "kitne", "kab", "kiti", "kadhi", "kasa", "kaise", "kashi",
        "कितनी", "कितना", "कितने", "कब", "कैसे", "किती", "कधी", "कशी", "कसं", "कसे", "हाउ मैनी", "हाउ मच")
    private val TAKE = phrases("take", "taking", "drink", "eat", "lu", "loon", "lena", "leni", "lun", "khau") + stems("swallow", "khani", "khana hai", "pini", "peeni", "ghyaychi", "ghyaycha", "ghyayche", "ghyaycha", "gheu", "ghyavi", "khaychi",
        "लेनी", "लेना", "लूँ", "लूं", "लें", "खानी", "खाना है", "खाऊँ", "पीनी", "घ्यायच", "घ्याव", "घेऊ", "घेणे", "खायच", "टेक")
    /** Dose questions whatever else is in the sentence. */
    private val DOSE_ALWAYS = stems("dose", "dosage", "dosing", "overdose", "times a day", "times per day", "times daily", "how often", "before food", "after food", "before meal", "after meal", "before eating", "after eating",
        "khurak", "kitni baar", "kitni bar", "kiti vela", "kiti vel", "din mein kitni", "divsatun kiti",
        "डोस", "डोज", "खुराक", "मात्रा", "कितनी बार", "दिन में कितनी", "किती वेळा", "दिवसातून", "खाने से पहले", "खाने के बाद", "जेवणाआधी", "जेवणानंतर", "जेवणापूर्वी")

    /** [medicineInView]: the photo shows a medicine, so "how many?" alone is already about the dose. */
    fun match(heard: String?, medicineInView: Boolean = false): ReadIntent {
        val t = plain(heard ?: return ReadIntent.NONE)
        if (t.isBlank()) return ReadIntent.NONE
        if (t.hasAny(CHANGE)) return ReadIntent.CHANGE_LANGUAGE
        if (isDose(t, medicineInView)) return ReadIntent.DOSE
        if (t.hasAny(EXPIRY)) return ReadIntent.EXPIRY
        if (t.hasAny(ALL)) return ReadIntent.READ_ALL
        if (t.hasAny(MEDICINE_WORD) && t.hasAny(WHICH)) return ReadIntent.MEDICINE
        if (t.hasAny(READ) && !t.hasAny(NOT_READ)) return ReadIntent.READ
        return ReadIntent.NONE
    }

    private fun isDose(t: String, medicineInView: Boolean): Boolean {
        if (t.hasAny(DOSE_ALWAYS)) return true
        if (!t.hasAny(HOW_MUCH)) return false
        if (medicineInView) return true
        return t.hasAny(MEDICINE_WORD) || (t.hasAny(TAKE) && !t.contains(" photo ") && !t.contains(" picture ") && !t.contains(" bus ") && !t.contains(" train "))
    }
}

/** The language named in the answer to the language question; null if none or more than one. Pure. */
object LanguageMatcher {
    private val NAMES = mapOf(
        Lang.EN to listOf("english", "inglish", "angrezi", "angreji", "ingraji", "इंग्लिश", "इंगलिश", "अंग्रेज", "इंग्रज"),
        Lang.HI to listOf("hindi", "hindee", "हिंदी", "हिन्दी"),
        Lang.MR to listOf("marathi", "maratee", "marati", "marathee", "मराठी"),
    )

    fun match(heard: String?): Lang? {
        val t = IntentMatcher.plain(heard ?: return null)
        return NAMES.filterValues { names -> names.any { t.contains(IntentMatcher.plain(it).trim()) } }.keys.singleOrNull()
    }

    fun fromTaps(taps: Int): Lang? = Lang.entries.getOrNull(taps - 1)
}
