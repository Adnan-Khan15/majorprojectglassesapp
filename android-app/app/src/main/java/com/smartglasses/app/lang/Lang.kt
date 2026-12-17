package com.smartglasses.app.lang

/** The wearer's preferred language, in the order it is offered. [locale] is used for speech in and out. */
enum class Lang(val code: String, val locale: String, val english: String, val native: String) {
    EN("en", "en-IN", "English", "English"),
    HI("hi", "hi-IN", "Hindi", "हिंदी"),
    MR("mr", "mr-IN", "Marathi", "मराठी");

    val usesDevanagari get() = this != EN
}

/** A piece of speech that one voice reads. */
data class SpeechPart(val text: String, val lang: Lang)

/** What the wearer hears: one or more parts, each in its own voice. */
data class Utterance(val parts: List<SpeechPart>) {
    constructor(text: String, lang: Lang) : this(listOf(SpeechPart(text, lang)))

    /** For the screen, History and the board's log. */
    val text: String get() = parts.joinToString(" ") { it.text.trim() }.replace(Regex("\\s+"), " ").trim()

    operator fun plus(o: Utterance) = Utterance(parts + o.parts)

    /** Neighbouring parts for the same voice become one, so there is no pause between them. */
    fun merged(): Utterance {
        val out = mutableListOf<SpeechPart>()
        for (p in parts) {
            if (p.text.isBlank()) continue
            val last = out.lastOrNull()
            if (last != null && last.lang == p.lang) out[out.size - 1] = SpeechPart(last.text.trim() + " " + p.text.trim(), p.lang)
            else out += p
        }
        return Utterance(out)
    }

    companion object { val EMPTY = Utterance(emptyList()) }
}

/** Which script and which language a piece of text is in. Pure. */
object Script {
    fun isDevanagari(c: Char) = c in 'ऀ'..'ॿ'
    /** Letters and vowel signs, not digits or the danda. */
    fun devanagariLetters(s: String) = s.count { isDevanagari(it) && it !in '।'..'॰' }
    fun latinLetters(s: String) = s.count { it in 'a'..'z' || it in 'A'..'Z' }
    fun mostlyDevanagari(s: String) = devanagariLetters(s) > latinLetters(s)

    private val MARATHI_WORDS = setOf("आहे", "आहेत", "आणि", "नाही", "किंवा", "मध्ये", "हे", "ही", "होते", "झाले", "करा", "घ्या", "यांनी", "दिवस", "व")
    private val HINDI_WORDS = setOf("है", "हैं", "और", "नहीं", "के", "की", "का", "में", "से", "को", "लिए", "करें", "लें", "यह", "था", "थी", "पर")

    /**
     * Language of a line or block: script first (language detection is unreliable on a few words),
     * then [detected] (ML Kit's code, or null / "und"), then telltale words, then [preferred].
     */
    fun tag(text: String, detected: String?, preferred: Lang): Lang {
        if (!mostlyDevanagari(text)) return Lang.EN
        when (detected) { "mr" -> return Lang.MR; "hi" -> return Lang.HI }
        val words = text.split(Regex("[^\\p{L}\\p{M}]+"))
        val mr = words.count { it in MARATHI_WORDS } + text.count { it == 'ळ' }
        val hi = words.count { it in HINDI_WORDS }
        return when {
            mr > hi -> Lang.MR
            hi > mr -> Lang.HI
            preferred.usesDevanagari -> preferred
            else -> Lang.HI
        }
    }

    /**
     * Printed text, cut where the script changes, so that English words are read by the English
     * voice and Devanagari by [devanagari]'s. Numbers and punctuation stay with what precedes them.
     */
    fun split(text: String, devanagari: Lang): List<SpeechPart> {
        val out = mutableListOf<SpeechPart>()
        val run = StringBuilder()
        var lang: Lang? = null
        for (word in text.split(Regex("\\s+")).filter { it.isNotEmpty() }) {
            val w = when {
                devanagariLetters(word) > 0 -> devanagari
                latinLetters(word) > 0 -> Lang.EN
                else -> null
            }
            if (w != null) {
                if (lang != null && w != lang) { out += SpeechPart(run.toString(), lang); run.clear() }
                lang = w
            }
            if (run.isNotEmpty()) run.append(' ')
            run.append(word)
        }
        if (run.isNotEmpty()) out += SpeechPart(run.toString(), lang ?: Lang.EN)
        return out
    }
}

/** Is a model reply really in the language it was asked for? Pure; checked before anything is spoken. */
object OutputLanguage {
    private const val ENOUGH_FOR_DETECTION = 20

    /**
     * Quoted text is print copied as it is (never translated): an English label quoted in a Marathi
     * sentence is right, so it doesn't count. Double quotes only: an apostrophe is not a quote.
     */
    private val QUOTED = Regex("\"[^\"]*\"|“[^”]*”|«[^»]*»")

    fun ok(text: String, want: Lang, detected: String?): Boolean {
        val own = if (want == Lang.EN) text else text.replace(QUOTED, " ")
        val deva = Script.devanagariLetters(own)
        val letters = deva + Script.latinLetters(own)
        if (letters < 2 || garbled(text)) return false
        val share = deva.toFloat() / letters
        if (want == Lang.EN) return share < 0.2f
        if (share < 0.6f) return false  // a few English words (brand names) are fine
        // Hindi and Marathi share a script; detection is only trusted on longer text.
        val other = if (want == Lang.HI) "mr" else "hi"
        return !(detected == other && letters >= ENOUGH_FOR_DETECTION)
    }

    /** Replacement characters, other scripts, or the same word over and over. */
    fun garbled(text: String): Boolean {
        if (text.contains('�')) return true
        if (text.count { it.isLetter() && !Script.isDevanagari(it) && it.code > 0x24F } > 2) return true
        val words = text.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return words.windowed(4).any { w -> w.all { it == w[0] } }
    }
}
