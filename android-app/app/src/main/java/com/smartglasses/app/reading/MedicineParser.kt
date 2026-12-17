package com.smartglasses.app.reading

/** One comparison of the two recognisers on a number that matters, for Diagnostics and History. */
data class DoseCheck(
    val what: String,                 // "strength", "schedule", "expiry", "directions"
    val latin: String,                // what the text that would be spoken says
    val other: String?,               // what the other recogniser read there; null = nothing
    val confidence: Float?,
    val otherConfidence: Float?,
    val agreed: Boolean,
    val spoken: Boolean,
) {
    override fun toString(): String {
        fun c(f: Float?) = f?.let { "%.2f".format(java.util.Locale.US, it) } ?: "?"
        return "$what: \"$latin\" (${c(confidence)}) vs \"${other ?: "nothing"}\" (${c(otherConfidence)}): " +
            (if (agreed) "agree" else "DISAGREE") + if (spoken) "" else ", not spoken"
    }
}

/** [amount] as printed (look-alikes corrected), e.g. "500 mg" or "125 mg/5 ml". */
data class Strength(val ingredient: String?, val amount: String)

data class MedicineLabel(
    val name: String? = null,
    val nameUnclear: Boolean = false,
    val strengths: List<Strength> = emptyList(),
    /** A strength is printed but couldn't be trusted. */
    val strengthUnclear: Boolean = false,
    val form: String? = null,
    val expiry: PrintedDate? = null,
    /** An expiry label is printed but its date couldn't be trusted. */
    val expiryUnclear: Boolean = false,
    val directions: List<String> = emptyList(),
    val directionsUnclear: Boolean = false,
    val checks: List<DoseCheck> = emptyList(),
)

/** Compares the two recognisers on one row's numbers. Shared by labels, prescriptions and "read all". */
internal object Agreement {
    /** Row text is safe to speak: no amounts in it, or both recognisers read the same amounts. */
    fun amountsAgree(row: OcrRow): Boolean = Numbers.quantities(row.text).let { it.isEmpty() || Numbers.quantities(row.altText).containsAll(it) }

    fun trusted(agreed: Boolean, confidence: Float?, strict: Boolean) =
        (agreed || !strict) && (confidence == null || confidence >= ReadingLimits.MIN_FIELD_CONFIDENCE)
}

/**
 * Name, strength, form, expiry and printed directions of a medicine label, by plain patterns.
 * Anything doubtful is left out and flagged, never guessed. Pure.
 *
 * [strict] (Settings, "Strict dose check"): a strength is only accepted if both recognisers read it.
 */
object MedicineParser {
    private val FULL_STRENGTH = Regex(
        """(?<![\d.,/A-Za-z])(\d+(?:[.,]\d+)*)\s*(mg|mcg|µg|μg|ug|gm|g|iu|i\.u\.|units?|%)(?![A-Za-z])(?:\s*(?:/|per)\s*(\d+(?:[.,]\d+)?)?\s*(ml|g|tablet|capsule|dose)(?![A-Za-z]))?""",
        RegexOption.IGNORE_CASE)
    private val FILLER = setOf("each", "uncoated", "film", "coated", "enteric", "tablet", "tablets", "capsule", "capsules", "contains", "contain", "containing", "ip", "bp", "usp",
        "i.p.", "b.p.", "u.s.p.", "ip.", "equivalent", "eq", "eq.", "to", "of", "and", "with", "the", "a", "hard", "gelatin", "sustained", "release", "dispersible", "syrup", "suspension",
        "oral", "composition", "composition:", "ml", "every", "as", "for", "strip", "x", "approx", "approx.", "not", "for", "sale", "rx", "+", "&", "-", ":", ".")
    private val NOT_A_NAME = Regex(
        """(?<![A-Za-z])(?:ltd|limited|pvt|marketed|manufactured|mfg|mfd|batch|b\.?\s?no|exp(?:iry)?|m\.?r\.?p|rs|schedule|store|keep|protect|dosage|directed|physician|warning|caution|prescription|practitioner|retail|licen[cs]e|lic|address|road|phase|plot|dist|www|customer|toll|each|contains?|composition|colou?rs?|excipients|shake|only|reach|children|incl|taxes|lot|net|qty|size|regd|trade\s*mark|inclusive)(?![A-Za-z])|@|₹""",
        RegexOption.IGNORE_CASE)
    private val DIRECTIONS = Regex(
        """(?<![\p{L}\p{M}])(?:take|times?\s+(?:a|per)\s+day|times\s+daily|daily|once|twice|thrice|after\s+(?:food|meals?)|before\s+(?:food|meals?)|directions?|as\s+directed|shake\s+well|(?:दिन|दिवसातून)\s+(?:में\s+)?\S+\s*(?:बार|वेळा)|खाने\s+के\s+बाद|जेवणानंतर|चिकित्सक\s+के\s+निर्देश)""",
        RegexOption.IGNORE_CASE)

    fun parse(page: OcrPage, strict: Boolean): MedicineLabel {
        val checks = mutableListOf<DoseCheck>()
        val strengths = strengths(page, strict, checks)
        val expiry = expiry(page, checks)
        val form = page.rows.firstNotNullOfOrNull { r -> LabelWords.FORM.find(r.text)?.value?.lowercase() }
        val (name, nameUnclear) = name(page)
        val directions = directions(page, strict, checks)
        return MedicineLabel(
            name = name, nameUnclear = nameUnclear,
            strengths = strengths.first, strengthUnclear = strengths.second,
            form = form, expiry = expiry.first, expiryUnclear = expiry.second,
            directions = directions.first, directionsUnclear = directions.second, checks = checks,
        )
    }

    private data class Candidate(val ingredient: String?, val amount: String, val ok: Boolean)

    private fun strengths(page: OcrPage, strict: Boolean, checks: MutableList<DoseCheck>): Pair<List<Strength>, Boolean> {
        val found = mutableListOf<Candidate>()
        for (row in page.rows) {
            val text = Numbers.normalise(row.text)
            var from = 0
            for (m in FULL_STRENGTH.findAll(text)) {
                val before = text.substring(from, m.range.first)
                from = m.range.last + 1
                if (LabelWords.PRICE.containsMatchIn(before)) continue
                val amount = m.value.trim().replace(Regex("\\s+"), " ")
                val agreed = Numbers.quantities(row.altText).containsAll(Numbers.quantities(amount))
                val conf = row.wordConfidence(m.groupValues[1])
                val ok = Agreement.trusted(agreed, conf, strict)
                checks += DoseCheck("strength", amount, Numbers.quantities(row.altText).joinToString(", ").ifEmpty { null }, conf, row.altConfidence, agreed, ok)
                found += Candidate(ingredient(before), amount, ok)
            }
            // The other recogniser saw a strength where this one saw none: worth knowing, and not trustworthy.
            val missed = Numbers.quantities(row.altText).filter { q -> !q.endsWith(" ml") } - Numbers.quantities(row.text)
            if (missed.isNotEmpty() && FULL_STRENGTH.find(text) == null) {
                checks += DoseCheck("strength", "nothing", missed.joinToString(", "), row.confidence, row.altConfidence, agreed = false, spoken = false)
            }
        }
        if (found.isEmpty()) return emptyList<Strength>() to false
        val out = mutableListOf<Strength>()
        var unclear = false
        val disputed = mutableListOf<List<Candidate>>()
        val named = found.filter { it.ingredient != null }.groupBy { it.ingredient!!.lowercase() }
        for ((_, group) in named) {
            val good = group.filter { it.ok }.distinctBy { Numbers.quantities(it.amount) }
            when (good.size) {
                1 -> out += Strength(good[0].ingredient, good[0].amount)
                0 -> disputed += group
                else -> unclear = true  // two different ones
            }
        }
        // A bare "500 mg" (the big print next to the brand) adds nothing if a named one says the same.
        val bare = found.filter { it.ingredient == null }
        val bareGood = bare.filter { it.ok }.distinctBy { Numbers.quantities(it.amount) }
        when {
            bare.isEmpty() -> Unit
            bareGood.isEmpty() -> if (out.isEmpty()) unclear = true
            unclear -> Unit
            bareGood.size > 1 -> if (out.isEmpty()) unclear = true
            out.isEmpty() -> out += Strength(null, bareGood[0].amount)
            out.none { Numbers.quantities(it.amount) == Numbers.quantities(bareGood[0].amount) } && out.size == 1 -> { out.clear(); unclear = true }  // big print contradicts small print
        }
        // A doubtful line doesn't matter if the same strength was read reliably elsewhere on the pack.
        val accepted = out.map { Numbers.quantities(it.amount) }
        if (disputed.any { g -> g.none { Numbers.quantities(it.amount) in accepted } }) unclear = true
        // All or nothing: one strength next to "I couldn't read the dose" would be taken for the dose.
        return if (unclear) emptyList<Strength>() to true else out.take(4) to false
    }

    /** The words just before an amount, without filler: "Each tablet contains Paracetamol IP" -> "Paracetamol". */
    private fun ingredient(before: String): String? {
        val words = before.substringAfterLast(',').split(Regex("\\s+")).map { it.trim('(', ')', ':', ';', ',', '*', '.') }
            .filter { it.isNotEmpty() && it.lowercase() !in FILLER && it.any(Char::isLetter) }
        return words.takeLast(3).joinToString(" ").takeIf { w -> w.count(Char::isLetter) >= 4 }
    }

    private fun name(page: OcrPage): Pair<String?, Boolean> {
        val rows = page.rows.filter { r -> !NOT_A_NAME.containsMatchIn(r.text) && !DIRECTIONS.containsMatchIn(r.text) && r.box.height > 0 }
            .mapNotNull { r ->
                val words = FULL_STRENGTH.replace(Numbers.normalise(r.text), " ").split(Regex("\\s+"))
                    .filter { w -> w.lowercase().trim('.', ',', '(', ')') !in FILLER && !LabelWords.FORM.matches(w.trim('.', ',')) && w.any { it.isLetter() } }
                val name = words.take(4).joinToString(" ").trim(' ', '.', ',', ':', '-', '(', ')', '*')
                if (name.count { it.isLetter() } >= 4) r to name else null
            }
        val best = rows.maxByOrNull { (r, _) -> r.printHeight } ?: return null to false
        val conf = best.first.confidence
        return if (conf != null && conf < ReadingLimits.MIN_FIELD_CONFIDENCE) null to true else best.second to false
    }

    private fun expiry(page: OcrPage, checks: MutableList<DoseCheck>): Pair<PrintedDate?, Boolean> {
        var labelSeen = false
        val found = mutableListOf<PrintedDate>()
        page.rows.forEachIndexed { i, row ->
            val d = dateAfterLabel(row.text)
            if (!d.first) return@forEachIndexed
            labelSeen = true
            // Label alone on its row: the date may be the only thing on the next one.
            val next = page.rows.getOrNull(i + 1)
            val fromNext = d.second == null && next != null && onlyLabel(row.text) && onlyDate(next.text)
            val date = d.second ?: (if (fromNext) Dates.first(next!!.text) else null) ?: return@forEachIndexed
            val src = if (fromNext) next!! else row
            val other = if (fromNext) Dates.first(src.altText) else dateAfterLabel(src.altText).second
            val conf = src.wordConfidence(date.printed.takeLast(4))
            // Dates needn't be seen by both, but two different readings can't both be right.
            val agreed = other == null || other.sameAs(date)
            val ok = agreed && (conf == null || conf >= ReadingLimits.MIN_FIELD_CONFIDENCE)
            checks += DoseCheck("expiry", date.printed, other?.printed, conf, src.altConfidence, agreed, ok)
            if (ok) found += date
        }
        val distinct = found.fold(mutableListOf<PrintedDate>()) { acc, d -> if (acc.none { it.sameAs(d) }) acc += d; acc }
        return if (distinct.size == 1) distinct[0] to false else null to labelSeen
    }

    /** (an expiry label is on this row, the date that belongs to it). A Mfg date is never taken for it. */
    internal fun dateAfterLabel(raw: String): Pair<Boolean, PrintedDate?> {
        val text = Numbers.normalise(raw)
        val label = LabelWords.EXPIRY.find(text) ?: return false to null
        val rest = text.substring(label.range.last + 1)
        val stop = listOfNotNull(LabelWords.MANUFACTURED.find(rest), LabelWords.BATCH.find(rest), LabelWords.PRICE.find(rest)).minOfOrNull { it.range.first } ?: rest.length
        return true to Dates.first(rest.substring(0, stop))
    }

    private fun onlyLabel(t: String) = LabelWords.EXPIRY.replace(t, "").count(Char::isLetterOrDigit) == 0
    private fun onlyDate(t: String) = Dates.first(t)?.let { Numbers.squash(t) == Numbers.squash(it.printed) } == true

    private fun directions(page: OcrPage, strict: Boolean, checks: MutableList<DoseCheck>): Pair<List<String>, Boolean> {
        val out = mutableListOf<String>()
        var unclear = false
        for (row in page.rows) {
            if (!DIRECTIONS.containsMatchIn(row.text) || LabelWords.EXPIRY.containsMatchIn(row.text)) continue
            val numbers = Numbers.numbers(row.text)
            val agreed = Numbers.numbers(row.altText).containsAll(numbers)
            val ok = (numbers.isEmpty() && (row.confidence ?: 1f) >= ReadingLimits.MIN_FIELD_CONFIDENCE) || (numbers.isNotEmpty() && Agreement.trusted(agreed, row.confidence, strict))
            if (numbers.isNotEmpty()) checks += DoseCheck("directions", row.text, row.altText.ifBlank { null }, row.confidence, row.altConfidence, agreed, ok)
            if (ok) out += Numbers.normalise(row.text) else unclear = true
        }
        return out.take(3) to unclear
    }
}
