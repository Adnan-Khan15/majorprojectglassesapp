package com.smartglasses.app.reading

import com.smartglasses.app.lang.Lang
import com.smartglasses.app.lang.Phrases

/**
 * The FIXED table for dosage shorthand. No model is involved: a code that isn't in here is read
 * exactly as printed. Pure.
 */
object DosageCodes {
    private val WORDS = mapOf(
        "OD" to Phrases.ONCE_A_DAY, "BD" to Phrases.TWICE_A_DAY, "TDS" to Phrases.THREE_A_DAY, "QID" to Phrases.FOUR_A_DAY,
        "HS" to Phrases.AT_BEDTIME, "SOS" to Phrases.WHEN_NEEDED, "AC" to Phrases.BEFORE_FOOD, "PC" to Phrases.AFTER_FOOD,
    )
    private const val PART = """(?:\d{0,1}½|1/2|0?\.5|\d{1,2})"""
    private val PATTERN = Regex("""(?<![\d/.\-])($PART)\s*-\s*($PART)\s*-\s*($PART)(?![\d/.\-]|\s*-\s*\d)""")
    private val DAYS = Regex("""(?<![\p{L}\d])(?:(?:x|×|\*|for)\s*)(\d{1,3})\s*days?(?![a-z])""", RegexOption.IGNORE_CASE)
    // AC and PC only as capitals: "10 pc" means ten pieces.
    private val CODE = Regex("""(?<![\p{L}\d.])(?:O\.?D|B\.?D|T\.?D\.?S|Q\.?I\.?D|H\.?S|S\.?O\.?S|o\.?d|b\.?d|t\.?d\.?s|q\.?i\.?d|h\.?s|s\.?o\.?s|A\.?C|P\.?C)(?![\p{L}\d])\.?""")

    /** Most tablets anyone is told to take at once; larger numbers mean it is a date or something else. */
    private const val MAX_PER_DOSE = 4

    private fun amount(p: String, lang: Lang): String? {
        val s = p.replace(" ", "")
        if (s == "½" || s == "1/2" || s == ".5" || s == "0.5" || s == "0½") return Phrases.DOSE_HALF(lang)
        val n = s.toIntOrNull() ?: return null  // "1½" isn't in the table
        return when {
            n == 0 -> Phrases.DOSE_NONE(lang)
            n <= MAX_PER_DOSE -> n.toString()
            else -> null
        }
    }

    /** One code, e.g. "1-0-1", "BD", "x 5 days"; null = not in the table. */
    fun expand(code: String, lang: Lang, eyeMedicine: Boolean = false): String? {
        val c = Numbers.normalise(code).trim()
        PATTERN.matchEntire(c)?.let { m ->
            val (a, b, d) = m.groupValues.drop(1).map { amount(it, lang) ?: return null }
            return "${Phrases.MORNING_N(lang, a)}, ${Phrases.AFTERNOON_N(lang, b)}, ${Phrases.NIGHT_N(lang, d)}"
        }
        DAYS.matchEntire(c)?.let { return Phrases.FOR_DAYS(lang, it.groupValues[1].toInt()) }
        val key = c.replace(".", "").uppercase()
        if (key == "OD" && eyeMedicine) return null  // there it can mean "right eye"
        return if (CODE.matches(c)) WORDS[key]?.invoke(lang) else null
    }

    fun containsCode(text: String): Boolean = Numbers.normalise(text).let { PATTERN.containsMatchIn(it) || CODE.containsMatchIn(it) || DAYS.containsMatchIn(it) }

    /** Text after a medicine's name, cut into codes and the rest, in printed order. */
    fun pieces(text: String): List<Piece> {
        val t = Numbers.normalise(text)
        val hits = (PATTERN.findAll(t) + DAYS.findAll(t) + CODE.findAll(t)).sortedBy { it.range.first }.toList()
        val out = mutableListOf<Piece>()
        var at = 0
        for (m in hits) {
            if (m.range.first < at) continue
            t.substring(at, m.range.first).trim(' ', ',', ';', '-', '.').takeIf { it.isNotEmpty() }?.let { out += Piece(it, false) }
            out += Piece(m.value.trim(), true)
            at = m.range.last + 1
        }
        t.substring(at).trim(' ', ',', ';', '-').takeIf { it.isNotEmpty() }?.let { out += Piece(it, false) }
        return out
    }

    data class Piece(val text: String, val isCode: Boolean)
}

/** One printed medicine line. [schedule] = everything after the name and strength, in printed order. */
data class MedicineLine(
    val form: String,
    val name: String,
    val strength: String?,
    val schedule: List<DosageCodes.Piece>,
    val eyeMedicine: Boolean,
    /** The numbers on this line couldn't be trusted: say the name only. */
    val doseUnclear: Boolean,
    /** The printed text it came from (for the guard). */
    val source: String,
)

data class Prescription(
    val doctor: String?,
    val clinic: String?,
    val date: String?,
    val medicines: List<MedicineLine>,
    /** Lines that start like a medicine but are too uncertain to speak at all. */
    val unreadable: Int,
    val checks: List<DoseCheck>,
)

/** Reads a printed prescription by patterns only. Pure. */
object PrescriptionParser {
    private val START = Regex(
        """^\W*(?:[0-9Il]{1,2}\s*[.)\]:]\s*)?(tablets?|tabs?|tb|capsules?|caps?|syrup|syp|syr|injection|inj|ointment|oint|eye\s*drops?|ear\s*drops?|drops?|cream|gel|lotion|suspension|susp|टैबलेट|टैब|टॅब|कैप्सूल|कैप|कॅप|सिरप|गोली|गोळी)(?![\p{L}\p{M}])\.?\s*(.*)$""",
        RegexOption.IGNORE_CASE)
    private val STRENGTH = Regex("""(?<![\d.,/A-Za-z\-])(\d+(?:[.,]\d+)?)\s*(mg|mcg|µg|μg|ug|gm|g|ml|iu|units?|%)(?![A-Za-z])(?:\s*/\s*\d*(?:\.\d+)?\s*ml)?""", RegexOption.IGNORE_CASE)
    private val EYE = Regex("""(?<![\p{L}])(?:eyes?|ophthalmic|आँख|आंख|डोळ)""", RegexOption.IGNORE_CASE)
    private val DATE_LABEL = Regex("""(?<![\p{L}])(?:date|dt|दिनांक|दिनाँक|तारीख)(?![\p{L}\p{M}])""", RegexOption.IGNORE_CASE)

    fun isMedicineLine(text: String): Boolean {
        val m = START.find(text.trim()) ?: return false
        return m.groupValues[2].count { it.isLetter() } >= 3
    }

    fun parse(page: OcrPage, strict: Boolean): Prescription {
        val checks = mutableListOf<DoseCheck>()
        val eyePage = EYE.containsMatchIn(page.text)
        var unreadable = 0
        val medicines = mutableListOf<MedicineLine>()
        val used = mutableSetOf<Int>()
        page.rows.forEachIndexed { i, row ->
            if (!isMedicineLine(row.text)) return@forEachIndexed
            used += i
            if ((row.confidence ?: 1f) < ReadingLimits.MIN_FIELD_CONFIDENCE) { unreadable++; return@forEachIndexed }
            // The schedule is sometimes printed under the name.
            val next = page.rows.getOrNull(i + 1)?.takeIf { !isMedicineLine(it.text) && DosageCodes.containsCode(it.text) && !DosageCodes.containsCode(row.text) && !LabelWords.DOCTOR.containsMatchIn(it.text) }
            if (next != null) used += i + 1
            val source = listOfNotNull(row.text, next?.text).joinToString(" ")
            val alt = listOfNotNull(row.altText, next?.altText).joinToString(" ")
            val m = START.find(Numbers.normalise(source).trim())!!
            val rest = m.groupValues[2]
            val firstStrength = STRENGTH.find(rest)
            val pieces = DosageCodes.pieces(rest)
            val firstCode = pieces.firstOrNull { it.isCode }?.let { rest.indexOf(it.text) }?.takeIf { it >= 0 } ?: rest.length
            val nameEnd = minOf(firstStrength?.range?.first ?: rest.length, firstCode)
            val name = rest.substring(0, nameEnd).trim(' ', '.', ',', '-', ':', '(')
            val strength = firstStrength?.takeIf { it.range.first <= firstCode }?.value?.trim()
            val tail = rest.substring(if (strength != null) firstStrength.range.last + 1 else nameEnd)
            if (name.count { it.isLetter() } < 3) { unreadable++; return@forEachIndexed }

            // The same rule as a label's strength, for every number on the line: 1-0-1 read as 1-1-1 is a wrong dose.
            val mine = amounts(source)
            val theirs = amounts(alt)
            val agreed = theirs == mine || (mine.isEmpty() && theirs.isEmpty())
            val conf = listOfNotNull(row.confidence, next?.confidence).minOrNull()
            val ok = mine.isEmpty() || Agreement.trusted(agreed, conf, strict)
            if (mine.isNotEmpty() || theirs.isNotEmpty()) {
                checks += DoseCheck("schedule", mine.joinToString(", "), theirs.joinToString(", ").ifEmpty { null }, conf, row.altConfidence, agreed, ok)
            }
            medicines += MedicineLine(m.groupValues[1], name, strength, DosageCodes.pieces(tail), eyePage || EYE.containsMatchIn(source), !ok, source)
        }
        val rest = page.rows.filterIndexed { i, r -> i !in used && (r.confidence ?: 1f) >= ReadingLimits.MIN_FIELD_CONFIDENCE }
        val doctor = rest.firstOrNull { LabelWords.DOCTOR.containsMatchIn(it.text) }
        val clinic = rest.firstOrNull { it !== doctor && LabelWords.CLINIC.containsMatchIn(it.text) }
        val date = (rest.filter { DATE_LABEL.containsMatchIn(it.text) } + rest).firstNotNullOfOrNull { Dates.first(it.text) }
        return Prescription(doctor?.text?.trim(), clinic?.text?.trim(), date?.printed, medicines, unreadable, checks)
    }

    /** Everything on a medicine line that is a dose: amounts, 1-0-1 patterns, codes, days. */
    private fun amounts(text: String): Set<String> {
        val body = START.find(Numbers.normalise(text).trim())?.groupValues?.get(2) ?: Numbers.normalise(text)
        return Numbers.quantities(body) + DosageCodes.pieces(body).filter { it.isCode }.map { it.text.lowercase().replace(Regex("[\\s.]"), "") }
    }
}
