package com.smartglasses.app.reading

import com.smartglasses.app.lang.Lang
import com.smartglasses.app.lang.Phrase
import com.smartglasses.app.lang.Phrases
import com.smartglasses.app.lang.Script
import com.smartglasses.app.lang.SpeechPart
import com.smartglasses.app.lang.Utterance
import java.time.LocalDate

/** The voices this phone can use: [lang] for phrases, [devanagari] for Hindi / Marathi print (null = none installed). */
data class Voices(val lang: Lang, val devanagari: (Lang) -> Lang?)

/** The colour and kind of package, picked from a fixed list. The model's own words are never spoken. */
data class Package(val container: Phrase, val colour: Phrase?) {
    fun say(lang: Lang) = container(lang, colour?.invoke(lang) ?: "")

    companion object {
        private val CONTAINERS = linkedMapOf("strip" to Phrases.STRIP, "blister" to Phrases.STRIP, "bottle" to Phrases.BOTTLE, "tube" to Phrases.TUBE,
            "sachet" to Phrases.PACKET, "packet" to Phrases.PACKET, "pouch" to Phrases.PACKET, "box" to Phrases.BOX, "carton" to Phrases.BOX, "package" to Phrases.BOX)
        private val COLOURS = mapOf("white" to Phrases.WHITE, "blue" to Phrases.BLUE, "red" to Phrases.RED, "green" to Phrases.GREEN, "yellow" to Phrases.YELLOW,
            "orange" to Phrases.ORANGE, "pink" to Phrases.PINK, "purple" to Phrases.PURPLE, "violet" to Phrases.PURPLE, "brown" to Phrases.BROWN, "amber" to Phrases.BROWN,
            "black" to Phrases.BLACK, "silver" to Phrases.SILVER, "grey" to Phrases.SILVER, "gray" to Phrases.SILVER)

        /** From an English description such as "a white box with Crocin written on it". Null if no known package is named. */
        fun from(description: String?): Package? {
            val words = (description ?: return null).lowercase().split(Regex("[^a-z]+"))
            val container = words.firstNotNullOfOrNull { CONTAINERS[it] } ?: return null
            val before = words.takeWhile { it !in CONTAINERS }
            return Package(container, before.firstNotNullOfOrNull { COLOURS[it] })
        }
    }
}

/**
 * Builds everything that is read out from a photo. Printed text is spoken as printed and never
 * translated; only the phrases around it are in the wearer's language. Every field passes
 * [SpokenGuard] against the OCR text here, whatever the parsers (or the model) said. Pure.
 */
class ReadingComposer(private val voices: Voices, private val strict: Boolean, private val today: LocalDate) {
    private val lang = voices.lang

    private fun phrase(p: Phrase, vararg a: Any) = SpeechPart(p(lang, *a), lang)

    /** Printed text: English words in the English voice, Devanagari in the voice of its own language. */
    private fun printed(text: String, rowLang: Lang = Lang.HI): List<SpeechPart> {
        val wanted = if (rowLang.usesDevanagari) rowLang else Lang.HI
        val voice = voices.devanagari(wanted)
        return Script.split(text, voice ?: wanted).mapNotNull { p -> if (p.lang.usesDevanagari && voice == null) null else p }
    }

    private fun stop(parts: List<SpeechPart>): List<SpeechPart> {
        val last = parts.lastOrNull() ?: return parts
        return if (last.text.trimEnd().lastOrNull() in ".!?।:,".toSet()) parts else parts.dropLast(1) + last.copy(text = last.text.trimEnd() + ".")
    }

    private fun done(parts: List<SpeechPart>) = Utterance(parts).merged()

    fun advice(a: Advice): Utterance? = when (a) {
        Advice.NONE -> null
        Advice.NO_TEXT -> Phrases.NO_TEXT
        Advice.CUT_LEFT -> Phrases.CUT_LEFT
        Advice.CUT_RIGHT -> Phrases.CUT_RIGHT
        Advice.CUT_TOP -> Phrases.CUT_TOP
        Advice.CUT_BOTTOM -> Phrases.CUT_BOTTOM
        Advice.PAGE_TOO_CLOSE -> Phrases.PAGE_TOO_CLOSE
        Advice.BLURRY -> Phrases.TOO_BLURRY
        Advice.HANDWRITTEN -> Phrases.HANDWRITTEN
        Advice.TURN_BOTTLE -> Phrases.TURN_BOTTLE
        Advice.UNCLEAR -> Phrases.CANT_READ_CLEARLY
    }?.let { Utterance(listOf(phrase(it))) }

    // ---------------- medicine ----------------

    /** Package, name + strength + form, expiry, directions; then what couldn't be read. */
    fun medicine(label: MedicineLabel, page: OcrPage, pack: Package?): Utterance {
        val src = page.text
        val out = mutableListOf<SpeechPart>()
        out += if (pack != null) SpeechPart(pack.say(lang), lang) else phrase(Phrases.MEDICINE_LABEL)
        val product = product(label, src)
        out += product.first
        label.expiry?.let { out += expiryParts(it, src) ?: listOf(phrase(Phrases.UNCLEAR_EXPIRY)) }
        val directions = label.directions.filter { SpokenGuard.allows(it, src) && SpokenGuard.literal(it, src) }.take(1)
        directions.forEach { out += stop(printed(it)) }
        if (label.nameUnclear || (label.name == null && product.first.isEmpty())) out += phrase(Phrases.UNCLEAR_NAME)
        if (label.strengthUnclear || product.second) out += phrase(Phrases.UNCLEAR_DOSE)
        if (label.expiry == null && label.expiryUnclear) out += phrase(Phrases.UNCLEAR_EXPIRY)
        if (label.directionsUnclear) out += phrase(Phrases.UNCLEAR_DIRECTIONS)
        return done(out)
    }

    /** (spoken parts, something was dropped by the guard) */
    private fun product(label: MedicineLabel, src: String): Pair<List<SpeechPart>, Boolean> {
        val name = label.name?.takeIf { SpokenGuard.literal(it, src) && SpokenGuard.allows(it, src) }
        val form = label.form?.takeIf { SpokenGuard.literal(it, src) }
        val good = label.strengths.filter { s ->
            SpokenGuard.allows(s.amount, src) && Numbers.quantities(s.amount).isNotEmpty() && (s.ingredient == null || SpokenGuard.literal(s.ingredient, src))
        }
        val out = mutableListOf<SpeechPart>()
        val sameAsName = { s: Strength -> s.ingredient == null || (name != null && Numbers.squash(name).contains(Numbers.squash(s.ingredient))) }
        val contents = good.joinToString(", ") { s -> if (sameAsName(s)) s.amount else "${s.ingredient} ${s.amount}" }
        val text = when {
            name == null -> listOf(contents, form.orEmpty()).filter { it.isNotBlank() }.joinToString(" ")
            good.isEmpty() || good.all(sameAsName) -> listOf(name, contents, form.orEmpty()).filter { it.isNotBlank() }.joinToString(" ")
            else -> "$name. " + listOf(contents, form.orEmpty()).filter { it.isNotBlank() }.joinToString(" ")
        }
        // A bare amount or form without any name would be read as if it were the whole product.
        if (text.isNotBlank() && (name != null || good.any { it.ingredient != null })) out += stop(printed(text))
        return out to (good.size < label.strengths.size)
    }

    private fun expiryParts(d: PrintedDate, src: String): List<SpeechPart>? {
        if (!Dates.verified(d, src)) return null
        val date = listOfNotNull(d.day?.toString(), Phrases.MONTHS[d.month - 1](lang), d.year.toString()).joinToString(" ")
        return listOf(phrase(if (d.expired(today)) Phrases.EXPIRED else Phrases.EXPIRES, date))
    }

    fun expiry(label: MedicineLabel, page: OcrPage): Utterance =
        done(label.expiry?.let { expiryParts(it, page.text) } ?: listOf(phrase(Phrases.UNCLEAR_EXPIRY)))

    /** "How many times a day?": only what is printed. Never advice. */
    fun dose(label: MedicineLabel, page: OcrPage): Utterance {
        val printedLines = label.directions.filter { SpokenGuard.allows(it, page.text) && SpokenGuard.literal(it, page.text) }
        val out = mutableListOf<SpeechPart>()
        if (printedLines.isNotEmpty()) {
            out += phrase(Phrases.DIRECTIONS_SAY)
            printedLines.forEach { out += stop(printed(it)) }
        } else out += phrase(if (label.directionsUnclear) Phrases.UNCLEAR_DIRECTIONS else Phrases.NO_DIRECTIONS)
        out += phrase(Phrases.NO_DOSE_ADVICE)
        return done(out)
    }

    fun noMedicine() = done(listOf(phrase(Phrases.NO_MEDICINE)))
    fun noDoseAdvice() = done(listOf(phrase(Phrases.NO_DOSE_ADVICE)))

    // ---------------- prescription ----------------

    fun prescription(p: Prescription, page: OcrPage, dosesOnly: Boolean = false): Utterance {
        val src = page.text
        val out = mutableListOf<SpeechPart>()
        if (!dosesOnly) {
            out += phrase(Phrases.PRESCRIPTION)
            listOfNotNull(p.doctor, p.clinic, p.date).filter { SpokenGuard.literal(it, src) && SpokenGuard.allows(it, src) }.forEach { out += stop(printed(it)) }
        } else if (p.medicines.isNotEmpty()) out += phrase(Phrases.DIRECTIONS_SAY)
        p.medicines.forEach { out += medicineLine(it) }
        when {
            p.medicines.isEmpty() -> out += phrase(Phrases.MEDICINES_HANDWRITTEN)
            p.unreadable > 0 -> out += phrase(Phrases.SOME_MEDICINES_UNCLEAR)
        }
        out += phrase(if (dosesOnly) Phrases.NO_DOSE_ADVICE else Phrases.READ_ALL_HINT)
        return done(out)
    }

    private fun medicineLine(m: MedicineLine): List<SpeechPart> {
        val head = listOfNotNull(m.form, m.name).joinToString(" ")
        if (!SpokenGuard.literal(m.name, m.source) || !SpokenGuard.allows(head, m.source)) return listOf(phrase(Phrases.SOME_MEDICINES_UNCLEAR))
        val strengthOk = m.strength == null || SpokenGuard.allows(m.strength, m.source)
        if (m.doseUnclear || !strengthOk) return stop(printed(head)) + phrase(Phrases.UNCLEAR_DOSE)
        val out = mutableListOf<SpeechPart>()
        out += printed(listOfNotNull(head, m.strength).joinToString(" ") + ",")
        for ((i, piece) in m.schedule.withIndex()) {
            if (!SpokenGuard.literal(piece.text, m.source)) return stop(printed(head)) + phrase(Phrases.UNCLEAR_DOSE)
            val end = if (i == m.schedule.lastIndex) "." else ","
            val expanded = if (piece.isCode) DosageCodes.expand(piece.text, lang, m.eyeMedicine) else null
            if (expanded != null) out += SpeechPart(expanded + end, lang) else out += printed(piece.text + end)
        }
        return stop(out)
    }

    // ---------------- other print ----------------

    private fun readable(page: OcrPage) = page.rows.filter { (it.confidence ?: 1f) >= ReadingLimits.MIN_LINE_CONFIDENCE && it.text.any(Char::isLetterOrDigit) }

    private fun row(r: OcrRow): List<SpeechPart> {
        val trusted = !strict || Agreement.amountsAgree(r)
        return if (trusted) printed(r.text, r.lang) else listOf(phrase(Phrases.UNCLEAR_DOSE))
    }

    /** What it is, the first few lines, and how to hear the rest. */
    fun document(kind: PageKind, page: OcrPage): Utterance {
        val rows = readable(page)
        val out = mutableListOf(phrase(when (kind) {
            PageKind.LETTER -> Phrases.PRINTED_LETTER
            PageKind.BILL -> Phrases.PRINTED_BILL
            PageKind.PRESCRIPTION -> Phrases.PRESCRIPTION
            else -> Phrases.PRINTED_TEXT
        }))
        var words = 0
        var taken = 0
        for (r in rows) {
            if (taken >= ReadingLimits.FIRST_LINES || words >= ReadingLimits.FIRST_WORDS) break
            out += row(r)
            words += r.text.split(Regex("\\s+")).size
            taken++
        }
        val spoken = stop(out).toMutableList()
        missingVoice(rows.take(taken))?.let { spoken += it }
        if (taken < rows.size) spoken += phrase(Phrases.READ_ALL_HINT)
        return done(spoken)
    }

    /** "Read all": every readable line, in order. */
    fun full(page: OcrPage): Utterance {
        val rows = readable(page)
        val out = mutableListOf<SpeechPart>()
        missingVoice(rows)?.let { out += it }
        rows.forEach { out += row(it) }
        return done(stop(out))
    }

    private fun missingVoice(rows: List<OcrRow>) =
        if (rows.any { Script.devanagariLetters(it.text) > 0 && voices.devanagari(if (it.lang.usesDevanagari) it.lang else Lang.HI) == null }) phrase(Phrases.NO_DEVANAGARI_VOICE) else null
}
