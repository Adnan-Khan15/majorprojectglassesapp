package com.smartglasses.app.ai

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.smartglasses.app.ble.TofReading
import com.smartglasses.app.lang.Lang
import com.smartglasses.app.lang.Phrases
import com.smartglasses.app.settings.AnswerLength
import com.smartglasses.app.settings.DistanceRegion
import com.smartglasses.app.settings.Units
import kotlin.math.roundToInt

enum class Found { YES, NO, UNSURE }
enum class Confidence { HIGH, MEDIUM, LOW }
enum class Position(val wire: String, val col: Int, val row: Int) {
    TOP_LEFT("top-left", 0, 0), TOP("top", 1, 0), TOP_RIGHT("top-right", 2, 0),
    LEFT("left", 0, 1), CENTER("center", 1, 1), RIGHT("right", 2, 1),
    BOTTOM_LEFT("bottom-left", 0, 2), BOTTOM("bottom", 1, 2), BOTTOM_RIGHT("bottom-right", 2, 2);

    companion object {
        fun parse(s: String?): Position? {
            val k = s?.trim()?.lowercase()?.replace('_', '-')?.replace(' ', '-')?.replace("centre", "center") ?: return null
            return entries.firstOrNull { it.wire == k } ?: if (k == "middle") CENTER else null
        }
    }
}

/** The model's reply in question mode (the JSON contract in Prompts.questionJson). */
data class AiAnswer(
    val heard: String,
    val target: String,
    val found: Found,
    val position: Position?,
    val answer: String,
    val confidence: Confidence,
) {
    companion object {
        /**
         * Validates the model's JSON. Tolerates code fences or chatter around the object
         * and unknown extra keys; returns null if there's no usable answer.
         */
        fun parse(raw: String): AiAnswer? {
            val start = raw.indexOf('{')
            val end = raw.lastIndexOf('}')
            if (start < 0 || end <= start) return null
            val o: JsonObject = runCatching { JsonParser.parseString(raw.substring(start, end + 1)).asJsonObject }.getOrNull() ?: return null
            fun str(k: String) = o.get(k)?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
            val answer = str("answer")
            if (answer.isBlank()) return null
            return AiAnswer(
                heard = str("heard"),
                target = str("target"),
                found = when (str("found").lowercase()) { "yes", "true" -> Found.YES; "no", "false" -> Found.NO; else -> Found.UNSURE },
                position = Position.parse(str("position")),
                answer = answer,
                confidence = when (str("confidence").lowercase()) { "high" -> Confidence.HIGH; "low" -> Confidence.LOW; else -> Confidence.MEDIUM },
            )
        }
    }
}

/** Settings the composer needs (a plain snapshot, so it stays a pure function). */
data class ComposeSettings(
    val units: Units = Units.METRIC,
    val region: DistanceRegion = DistanceRegion.CENTER_ONLY,
    val tofOffsetMm: Int = 0,
    val tofScale: Float = 1f,
    val length: AnswerLength = AnswerLength.BRIEF,
    /** Language of the sentence, which is also the language the model answered in. */
    val lang: Lang = Lang.EN,
)

/**
 * Builds the sentence the wearer hears. Every number in it comes from the distance
 * sensor, never from the model, and the safety rules are enforced here even if the
 * model ignores its instructions. All wording is in [Phrases]. Read-out text (labels,
 * prescriptions) is built by reading/ReadingComposer under its own rules.
 */
object AnswerComposer {
    /** The VL53L0X's dependable range in default mode (datasheet: ~50 mm to 1.2 m). */
    const val MAX_RELIABLE_MM = 1200

    /** Tap / describe mode: the ToF points straight ahead, i.e. at the thing in the middle of the view. */
    fun composeDescribe(phrase: String, tof: TofReading?, s: ComposeSettings = ComposeSettings()): String {
        val p = phrase.trim().trimEnd('.', ',')
        if (tof == null) return p  // gallery photo: there is no distance sensor
        val mm = calibrated(tof, s) ?: return "${ensurePeriod(capitalize(p), s.lang)} ${Phrases.NO_DISTANCE(s.lang)}"
        return "$p, ${formatDistance(mm, s.units, s.lang)}"
    }

    /** Question mode. */
    fun composeAnswer(a: AiAnswer, tof: TofReading?, s: ComposeSettings = ComposeSettings()): String {
        val target = a.target.trim().ifBlank { null }
        if (a.found == Found.NO && target != null) return Phrases.CANT_SEE(s.lang, withArticle(target, s.lang))

        var answer = enforceSafety(stripModelDistances(a.answer), s.lang)
        answer = limitSentences(answer, if (s.length == AnswerLength.BRIEF) 2 else 4)
        if (answer.isBlank()) answer = if (target != null) Phrases.CAN_SEE(s.lang, withArticle(target, s.lang)) else Phrases.NOT_SURE(s.lang)
        if ((a.confidence == Confidence.LOW || a.found == Found.UNSURE) && !isHedged(answer)) {
            answer = Phrases.I_THINK(s.lang, if (s.lang == Lang.EN) lowerFirst(answer) else answer)
        }
        answer = ensurePeriod(answer, s.lang)

        // Distance only for a target the ToF is actually pointing at.
        if (target == null || tof == null || a.found == Found.NO) return answer
        val pos = a.position ?: return answer
        return if (inToFRegion(pos, s.region)) {
            val mm = calibrated(tof, s)
            if (mm == null) "$answer ${Phrases.NO_DISTANCE(s.lang)}" else "$answer ${Phrases.ITS_AWAY(s.lang, formatDistance(mm, s.units, s.lang))}"
        } else {
            "$answer ${directionHint(pos, s.lang)}"
        }
    }

    fun inToFRegion(p: Position, region: DistanceRegion) = when (region) {
        DistanceRegion.CENTER_ONLY -> p == Position.CENTER
        DistanceRegion.CENTER_COLUMN -> p.col == 1
    }

    /** Never a distance for an off-axis object: tell the wearer where to turn instead. */
    fun directionHint(p: Position, lang: Lang = Lang.EN): String = when (p.col) {
        0 -> Phrases.ON_LEFT(lang)
        2 -> Phrases.ON_RIGHT(lang)
        else -> if (p.row == 0) Phrases.ABOVE(lang) else Phrases.BELOW(lang)
    }

    /** Calibrated distance in mm, or null if the reading isn't trustworthy. */
    fun calibrated(tof: TofReading, s: ComposeSettings): Int? {
        if (!tof.isValid) return null
        val mm = (tof.medianMm * s.tofScale + s.tofOffsetMm).roundToInt()
        return if (mm in 1..MAX_RELIABLE_MM) mm else null
    }

    /** "about 35 centimetres": nearest 5 cm under 1 m, nearest 10 cm above; imperial: inches, then half feet. */
    fun formatDistance(mm: Int, units: Units, lang: Lang = Lang.EN): String = when (units) {
        Units.METRIC -> if (mm < 1000) {
            val cm = (((mm / 10.0) / 5).roundToInt() * 5).coerceAtLeast(5)
            if (cm >= 100) Phrases.ABOUT_1_M(lang) else Phrases.ABOUT_CM(lang, cm)
        } else {
            val m = (mm / 100.0).roundToInt() / 10.0
            if (m == 1.0) Phrases.ABOUT_1_M(lang) else if (m % 1.0 == 0.0) Phrases.ABOUT_M(lang, m.toInt()) else Phrases.ABOUT_M(lang, m)
        }
        Units.IMPERIAL -> {
            val inches = mm / 25.4
            if (inches < 36) {
                val n = inches.roundToInt().coerceAtLeast(1)
                if (n == 1) Phrases.ABOUT_1_INCH(lang) else Phrases.ABOUT_INCHES(lang, n)
            } else {
                val halfFeet = (inches / 6).roundToInt()  // half-foot steps
                val whole = halfFeet / 2
                if (halfFeet % 2 == 0) Phrases.ABOUT_FEET(lang, whole) else Phrases.ABOUT_HALF_FEET(lang, whole)
            }
        }
    }

    // ---- proximity mode (Phase 4) ----

    /**
     * Spoken right after the glasses play the critical alert tone. The glasses then listen
     * for yes / no ([YesNoMatcher]); a tap also means yes.
     */
    fun criticalPrompt(lang: Lang = Lang.EN): String = Phrases.CRITICAL_PROMPT(lang)

    /** Spoken when the mode is switched by a triple tap (or from the app). */
    fun proximityToggled(on: Boolean, lang: Lang = Lang.EN): String = if (on) Phrases.PROX_ON(lang) else Phrases.PROX_OFF(lang)

    /**
     * Alert card / TalkBack text for a critical approach. The number comes from the
     * fast ranging reading (not the accurate capture path), so it is "about" and rounded
     * like every other distance; beyond the reliable range it isn't stated.
     */
    fun criticalAlertText(distanceMm: Int, units: Units = Units.METRIC, lang: Lang = Lang.EN): String =
        if (distanceMm in 1..MAX_RELIABLE_MM) Phrases.OBJECT_CLOSE_AT(lang, formatDistance(distanceMm, units, lang)) else Phrases.OBJECT_CLOSE(lang)

    // ---- safety and clean-up ----

    private val DISTANCE_NUMBER = Regex(
        """\b\d+(?:[.,]\d+)?\s*(?:cm|centimet(?:er|re)s?|mm|millimet(?:er|re)s?|m|met(?:er|re)s?|inch(?:es)?|in|feet|foot|ft)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val UNSAFE_CLAIM = Regex(
        """\b(?:it(?:'s| is)|looks|seems|appears)\s+(?:completely\s+|perfectly\s+|totally\s+)?safe\b|\bsafe to (?:cross|walk|go|use|step|climb|descend)\b|\b(?:path|way|road|street|crossing|stairs?|steps?)\s+(?:is|are|looks|seems)\s+(?:clear|safe)\b|\bclear to (?:cross|walk|go)\b""",
        RegexOption.IGNORE_CASE,
    )

    // \b doesn't work next to Devanagari vowel signs, so these words end at "no letter or mark follows".
    // Text is compared without the nukta dot, which models and keyboards write inconsistently.
    private val DISTANCE_NUMBER_DEVANAGARI = Regex(
        """[\d०-९]+(?:[.,][\d०-९]+)?\s*(?:सेमी|से\.?\s?मी|सेंटीमीटर|सेंटिमीटर|सेन्टीमीटर|मिमी|मिलीमीटर|मिलिमीटर|मीटर|मी|इंच|फुट|फीट|फूट)(?![\p{L}\p{M}])""",
    )

    /** Drops sentences in which the model stated a distance (only the sensor may). */
    fun stripModelDistances(s: String): String =
        sentences(s).filterNot { DISTANCE_NUMBER.containsMatchIn(it) || DISTANCE_NUMBER_DEVANAGARI.containsMatchIn(plain(it)) }.joinToString(" ")

    /** Decomposed, without the nukta dot. */
    private fun plain(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace("\u093C", "")

    // Hindi and Marathi. Stricter than English: a negation elsewhere in the sentence doesn't excuse the
    // claim ("the road is clear, there is no car"); only "safe" directly followed by "not" passes.
    private val UNSAFE_CLAIM_DEVANAGARI = Regex(
        """(?<![\p{L}\p{M}])(?:(?:सुरक्षित|सेफ)(?!\s*(?:नही|नाही))|""" +
            """(?:रास्ता|रास्ते|सडक|सीढी|सीढियाँ|मार्ग|रस्ता|रस्ते|जिना|पायऱ्या|पायर्या)\s+(?:\S+\s+)?(?:साफ|खाली|मोकळा|मोकळे|मोकळ्या|स्पष्ट)|""" +
            """(?:पार\s+कर|पार\s+करू|ओलांडू|जा|जाऊ|चल|चालू|उतर|उतरू|चढ|चढू|निघ|निघू)\s*(?:सकते|सकती|सकता|शकता|शकतो|शकते|शकतात)(?![\p{L}\p{M}]))""",
    )

    private val NEGATED = Regex("""\b(?:can't|cannot|can not|not|don't|isn't|aren't|unsure|no way)\b""", RegexOption.IGNORE_CASE)
    private fun claimsSafe(sentence: String) =
        (UNSAFE_CLAIM.containsMatchIn(sentence) && !NEGATED.containsMatchIn(sentence)) || UNSAFE_CLAIM_DEVANAGARI.containsMatchIn(plain(sentence))

    /** Replaces any "it's safe / clear to cross" claim with the required wording. */
    fun enforceSafety(s: String, lang: Lang = Lang.EN): String {
        val parts = sentences(s)
        if (parts.none(::claimsSafe)) return s
        val kept = parts.filterNot(::claimsSafe)
        return (kept + Phrases.CANT_TELL_SAFE(lang)).joinToString(" ")
    }

    private fun sentences(s: String) = s.trim().split(Regex("(?<=[.!?।])\\s+")).map { it.trim() }.filter { it.isNotEmpty() }
    private fun limitSentences(s: String, n: Int) = sentences(s).take(n).joinToString(" ")
    private fun isHedged(s: String) = Regex("^(i think|i believe|it might|it may|maybe|possibly|probably|it looks like|i'm not sure|i can't|शायद|मुझे लगता|लगता है|कदाचित|मला वाटत|बहुधा)", RegexOption.IGNORE_CASE).containsMatchIn(s.trim())
    private fun ensurePeriod(s: String, lang: Lang) = s.trim().let { if (it.isNotEmpty() && it.last() in ".!?।") it else if (lang == Lang.HI) "$it।" else "$it." }
    private fun lowerFirst(s: String) = if (s.startsWith("I ") || s.startsWith("I'")) s else s.replaceFirstChar { it.lowercase() }
    private fun capitalize(s: String) = s.replaceFirstChar { it.uppercase() }
    private fun withArticle(t: String, lang: Lang): String {
        if (lang != Lang.EN) return t
        val l = t.lowercase()
        if (l.startsWith("the ") || l.startsWith("a ") || l.startsWith("an ") || l.startsWith("my ") || l.startsWith("your ")) {
            return t.replaceFirst(Regex("^(?i)my "), "your ")
        }
        return "the $t"
    }
}
