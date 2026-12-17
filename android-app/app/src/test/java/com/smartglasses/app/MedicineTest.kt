package com.smartglasses.app

import com.smartglasses.app.lang.Lang
import com.smartglasses.app.reading.Dates
import com.smartglasses.app.reading.MedicineLabel
import com.smartglasses.app.reading.MedicineParser
import com.smartglasses.app.reading.Numbers
import com.smartglasses.app.reading.OcrPage
import com.smartglasses.app.reading.Package
import com.smartglasses.app.reading.PrintedDate
import com.smartglasses.app.reading.SpokenGuard
import com.smartglasses.app.reading.Strength
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** The safety-critical part: nothing that isn't printed may be spoken about a medicine. */
class MedicineTest {
    private val unclearDose = "I couldn't read the dose clearly. Please ask someone to check."
    private val unclearExpiry = "I couldn't read the expiry clearly. Please ask someone to check."

    private fun parse(p: OcrPage, strict: Boolean = true) = MedicineParser.parse(p, strict)
    private fun say(p: OcrPage, strict: Boolean = true, pack: Package? = null, lang: Lang = Lang.EN) = composer(lang, strict).medicine(parse(p, strict), p, pack).text

    private val box = page(L("Paracetamol Tablets IP 500 mg", height = 60), L("Each uncoated tablet contains Paracetamol IP 500 mg"),
        L("Batch No. AB1234"), L("Mfg. 04/2025"), L("Exp. 03/2027"), L("M.R.P. Rs. 25.50 incl. of all taxes"))

    // ---------------- the happy path ----------------

    @Test
    fun boxFromTheRequest() {
        assertEquals("A white medicine box. Paracetamol 500 mg tablets. Expires March 2027.", say(box, pack = Package.from("a white box")))
    }

    @Test
    fun expiredMedicine() {
        val p = page(L("Crocin Tablets 500 mg", height = 60), L("Exp. 11/2026"))
        assertTrue(say(p).endsWith("This expired in November 2026."))
        // Valid to the end of the printed month.
        assertTrue(say(page(L("Crocin Tablets 500 mg", height = 60), L("Exp. 12/2026"))).endsWith("Expires December 2026."))
    }

    @Test
    fun printedTextKeepsItsLanguageInHindiAndMarathi() {
        val hi = composer(Lang.HI).medicine(parse(box), box, null)
        assertTrue(hi.text, hi.text.contains("Paracetamol 500 mg tablets") && hi.text.contains("एक्सपायरी मार्च 2027"))
        assertEquals(Lang.EN, hi.parts.first { it.text.contains("Paracetamol") }.lang)
        assertEquals(Lang.HI, hi.parts.first { it.text.contains("एक्सपायरी") }.lang)
    }

    @Test
    fun combinationMedicineNamesBothStrengths() {
        val p = page(L("Combiflam", height = 80), L("Ibuprofen 400 mg, Paracetamol 325 mg Tablets"), L("Exp 05/2028"))
        assertEquals(listOf(Strength("Ibuprofen", "400 mg"), Strength("Paracetamol", "325 mg")), parse(p).strengths)
        assertTrue(say(p), say(p).contains("Ibuprofen 400 mg, Paracetamol 325 mg"))
    }

    @Test
    fun syrupStrengthKeepsItsVolume() {
        val p = page(L("Calpol Syrup", height = 70), L("Paracetamol 125 mg / 5 ml"), L("Exp 01/2028"))
        assertEquals("125 mg / 5 ml", parse(p).strengths.single().amount)
    }

    // ---------------- strengths: two recognisers, disagreements, look-alikes ----------------

    @Test
    fun disagreementOnAStrengthIsNeverSpokenAndIsLogged() {
        val p = page(L("Warfarin Tablets", height = 60), L("Warfarin 25 mg", alt = "Warfarin 2.5 mg"), L("Exp 03/2027"))
        val l = parse(p)
        assertTrue(l.strengths.isEmpty() && l.strengthUnclear)
        assertTrue(say(p).contains(unclearDose))
        assertFalse(say(p).contains("25"))
        val c = l.checks.single { it.what == "strength" }
        assertFalse(c.agreed || c.spoken)
        val log = c.toString()
        for (part in listOf("25 mg", "2.5 mg", "0.90", "DISAGREE", "not spoken")) assertTrue(log, log.contains(part))
    }

    @Test
    fun oneRecogniserSeeingNothingIsNotAgreement() {
        val p = page(L("Warfarin Tablets", height = 60), L("Warfarin 25 mg", alt = null))
        assertTrue(say(p).contains(unclearDose))
        assertFalse(say(p).contains("25"))
    }

    @Test
    fun strictOffSpeaksItButStillLogsTheDisagreement() {
        val p = page(L("Warfarin Tablets", height = 60), L("Warfarin 25 mg", alt = "Warfarin 2.5 mg"))
        assertTrue(say(p, strict = false).contains("25 mg"))
        assertFalse(parse(p, strict = false).checks.single { it.what == "strength" }.agreed)
    }

    @Test
    fun lowConfidenceStrengthIsNotSpokenEvenIfBothAgree() {
        val p = page(L("Crocin Tablets", height = 60), L("Paracetamol 500 mg", conf = 0.4f))
        for (strict in listOf(true, false)) assertFalse(say(p, strict).contains("500"))
    }

    @Test
    fun contradictingPrintIsUnclear() {
        val p = page(L("Crocin 650 mg Tablets", height = 60), L("Each tablet contains Paracetamol 500 mg"), L("Each tablet contains Paracetamol 650 mg"))
        assertTrue(parse(p).strengthUnclear)
        val s = say(p)
        assertTrue(s, s.contains(unclearDose) && !s.contains("500 mg") && !s.contains("650 mg"))
    }

    @Test
    fun oneDisputedIngredientSilencesTheWholeDose() {
        val p = page(L("Combiflam", height = 80), L("Ibuprofen 400 mg"), L("Paracetamol 325 mg", alt = "Paracetamol 825 mg"), L("Tablets"))
        val s = say(p)
        assertTrue(s, s.contains(unclearDose) && s.none { it.isDigit() })
    }

    @Test
    fun aDoubtfulRepeatOfAReliableStrengthDoesNotMatter() {
        val p = page(L("Crocin Tablets 500 mg", height = 60), L("Each tablet contains Paracetamol IP 500 mg", alt = "Each tablet contains Paracetamol IP S00 mg"))
        val s = say(p)
        assertTrue(s, s.contains("Crocin 500 mg tablets") && !s.contains(unclearDose))
        assertFalse(parse(p).checks.all { it.agreed })  // still logged
    }

    @Test
    fun priceIsNotAStrength() = assertTrue(parse(page("Crocin Tablets", "M.R.P. Rs. 25 g")).strengths.isEmpty())

    @Test
    fun lookAlikesAreCorrectedOnlyInsideNumbers() {
        assertEquals("500 mg", Numbers.normalise("5OO mg"))
        assertEquals("10 mg", Numbers.normalise("l0 mg"))
        assertEquals("500mg", Numbers.normalise("5O0mg"))
        assertEquals("Oil IO", Numbers.normalise("Oil IO"))           // no digit: not a number
        assertEquals("S00 mg", Numbers.normalise("S00 mg"))           // S/5 is never guessed
        assertEquals("B12", Numbers.normalise("B12"))
        assertEquals("500", Numbers.normalise("५००"))
    }

    @Test
    fun numbersCompareByValueNotByLooks() {
        assertEquals(setOf("2.5 mg"), Numbers.quantities("2,5mg"))
        assertEquals(setOf("1000 mg"), Numbers.quantities("1,000 mg"))
        assertEquals(setOf("500 mcg"), Numbers.quantities("500 µg"))
        assertFalse(Numbers.quantities("25 mg") == Numbers.quantities("2.5 mg"))
        assertFalse(Numbers.quantities("5 mg") == Numbers.quantities("5 mcg"))
    }

    // ---------------- the last gate ----------------

    @Test
    fun guardRejectsEverythingInvented() {
        val src = "Paracetamol Tablets IP 500 mg Exp 03/2027"
        for (bad in listOf("650 mg", "5000 mg", "50 mg", "500 mcg", "500 ml", "5 mg", "two tablets", "half a tablet", "दो गोली", "अर्धी गोळी", "twice", "12/2027", "500.5 mg"))
            assertFalse(bad, SpokenGuard.allows(bad, src))
        for (good in listOf("500 mg", "500mg", "Paracetamol", "03/2027")) assertTrue(good, SpokenGuard.allows(good, src))
        assertTrue(SpokenGuard.allows("500 mg", "5OO mg"))
        assertTrue(SpokenGuard.literal("ParaceTamol  tablets", src))
        assertFalse(SpokenGuard.literal("Ibuprofen", src))
        assertFalse(SpokenGuard.literal("", src))
    }

    /** Whatever the parser (or the model) claims, the composer only speaks what is printed. */
    @Test
    fun inventedLabelFieldsAreNeverSpoken() {
        val fake = MedicineLabel(name = "Ibuprofen", strengths = listOf(Strength("Ibuprofen", "400 mg"), Strength(null, "5 mg")), form = "capsules",
            expiry = PrintedDate(2030, 1, null, "01/2030"), directions = listOf("Take 3 times a day"))
        val u = composer().medicine(fake, box, null).text
        for (bad in listOf("Ibuprofen", "400", "5 mg", "capsules", "2030", "January", "3 times")) assertFalse("$bad in: $u", u.contains(bad))
        assertTrue(u, u.contains(unclearDose) && u.contains(unclearExpiry))
        assertFalse(composer().dose(fake, box).text.contains("3"))
    }

    @Test
    fun aDateThatDoesNotMatchItsPrintIsRejected() {
        assertFalse(Dates.verified(PrintedDate(2028, 3, null, "03/2027"), "Exp 03/2027"))
        assertFalse(Dates.verified(PrintedDate(2027, 3, null, "03/2027"), "Exp 03/2026"))
        assertTrue(Dates.verified(PrintedDate(2027, 3, null, "03/2027"), "Exp O3/2O27"))
    }

    /** Random labels with random misreadings: a number that isn't in the OCR text must never come out. */
    @Test
    fun fuzzNoNumberIsEverInvented() {
        val r = Random(7)
        val units = listOf("mg", "mcg", "g", "ml", "%", "IU")
        val names = listOf("Crocin", "Warfarin", "Amoxycillin", "Dolo", "Thyronorm", "Insulin")
        var spokenStrengths = 0
        repeat(4000) {
            fun amount() = (if (r.nextInt(3) == 0) "${r.nextInt(9)}.${1 + r.nextInt(9)}" else "${1 + r.nextInt(999)}") + " " + units[r.nextInt(units.size)]
            val name = names[r.nextInt(names.size)]
            val a = amount()
            val other = if (r.nextBoolean()) a else amount()
            val exp = "%02d/%d".format(r.nextInt(14), 2024 + r.nextInt(6))
            val take = "Take ${1 + r.nextInt(4)} tablets ${1 + r.nextInt(4)} times a day"
            val p = page(L("$name Tablets $a", alt = "$name Tablets $other", height = 60, conf = 0.3f + r.nextFloat() * 0.7f),
                L(take, alt = if (r.nextBoolean()) take else "Take 1 tablets 2 times a day"), L("Exp $exp Mfg 01/2024"))
            val strict = r.nextBoolean()
            val label = parse(p, strict)
            if (label.strengths.isNotEmpty()) spokenStrengths++
            val fake = label.copy(strengths = label.strengths + Strength(null, amount()))
            for (l in listOf(label, fake)) for (u in listOf(composer(strict = strict).medicine(l, p, null).text, composer(strict = strict).dose(l, p).text)) {
                val printed = Numbers.numbers(p.text)
                assertTrue("${Numbers.numbers(u)} not in $printed\n${p.text}\n-> $u", printed.containsAll(Numbers.numbers(u)))
                assertTrue("${p.text}\n-> $u", Numbers.quantities(p.text).containsAll(Numbers.quantities(u)))
            }
            if (strict && Numbers.quantities(a) != Numbers.quantities(other)) assertTrue("accepted a disputed strength: ${p.text} / $other", label.strengths.isEmpty())
        }
        assertTrue("the test must also see strengths that ARE spoken", spokenStrengths > 500)
    }

    // ---------------- expiry ----------------

    @Test
    fun manufacturingDateIsNeverTakenForExpiry() {
        assertNull(parse(page("Crocin Tablets 500 mg", "Mfg. 04/2025")).expiry)
        assertEquals(3, parse(page("Crocin Tablets 500 mg", "Mfg. 04/2025 Exp. 03/2027")).expiry!!.month)
        assertEquals(3, parse(page("Crocin Tablets 500 mg", "Exp. 03/2027 Mfg. 04/2025")).expiry!!.month)
        val empty = parse(page("Crocin Tablets 500 mg", "Exp. Mfg. 04/2025"))
        assertTrue(empty.expiry == null && empty.expiryUnclear)
    }

    @Test
    fun expiryUnderItsLabel() = assertEquals(2027, parse(page("Crocin Tablets 500 mg", "Exp. Date", "03/2027")).expiry!!.year)

    @Test
    fun twoDifferentReadingsOfTheExpiryAreUnclear() {
        val p = page(L("Crocin Tablets 500 mg"), L("Exp. 03/2027", alt = "Exp. 08/2027"))
        assertTrue(say(p).contains(unclearExpiry))
        assertFalse(say(p).contains("2027"))
    }

    @Test
    fun noExpiryLabelMeansNoExpirySentence() = assertFalse(say(page("Crocin Tablets 500 mg", "Batch AB12")).contains("expir", ignoreCase = true))

    @Test
    fun dateFormats() {
        fun d(s: String) = Dates.first(s)?.let { Triple(it.year, it.month, it.day) }
        assertEquals(Triple(2027, 3, null), d("03/2027"))
        assertEquals(Triple(2027, 3, null), d("03/27"))
        assertEquals(Triple(2027, 3, null), d("MAR.2027"))
        assertEquals(Triple(2027, 3, null), d("March 2027"))
        assertEquals(Triple(2027, 3, null), d("2027-03"))
        assertEquals(Triple(2027, 3, 31), d("31/03/2027"))
        assertEquals(Triple(2027, 3, 5), d("05-03-27"))                // day first
        assertEquals(Triple(2027, 3, null), d("मार्च 2027"))
        assertEquals(Triple(2027, 3, null), d("०३/२०२७"))
        for (bad in listOf("13/2027", "00/2027", "31/02/2027", "500 mg", "3/1999", "")) assertNull(bad, d(bad))
    }

    // ---------------- directions and dose questions ----------------

    @Test
    fun doseQuestionOnlyReadsWhatIsPrinted() {
        val with = page("Crocin Tablets 500 mg", "Take 1 tablet 3 times a day after food")
        val a = composer().dose(parse(with), with).text
        assertTrue(a, a.startsWith("The printed directions say: Take 1 tablet 3 times a day after food.") && a.endsWith("Please ask a doctor or pharmacist."))
        val without = composer().dose(parse(box), box).text
        assertEquals("I can't see printed directions on it. I can't give dosing advice. Please ask a doctor or pharmacist.", without)
    }

    @Test
    fun disputedDirectionsAreNotRead() {
        val p = page(L("Crocin Tablets 500 mg"), L("Take 1 tablet 3 times a day", alt = "Take 1 tablet 8 times a day"))
        val a = composer().dose(parse(p), p).text
        assertTrue(a, a.contains("I couldn't read the directions clearly"))
        assertFalse(a, a.contains("3") || a.contains("8"))
    }

    // ---------------- package description ----------------

    @Test
    fun packageUsesOnlyTheFixedWords() {
        assertEquals("A white medicine box.", Package.from("a white box with Crocin 650 mg written on it")!!.say(Lang.EN))
        assertEquals("A silver medicine strip.", Package.from("a silver blister strip")!!.say(Lang.EN))
        assertEquals("A medicine bottle.", Package.from("a bottle with a red cap")!!.say(Lang.EN))
        assertNull(Package.from("a hand holding something"))
        assertNotNull(Package.from("Brown bottle")!!.colour)
    }
}
