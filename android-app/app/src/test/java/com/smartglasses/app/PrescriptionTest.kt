package com.smartglasses.app

import com.smartglasses.app.lang.Lang
import com.smartglasses.app.reading.DosageCodes
import com.smartglasses.app.reading.OcrPage
import com.smartglasses.app.reading.PageKind
import com.smartglasses.app.reading.PrescriptionParser
import com.smartglasses.app.reading.TextClassifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrescriptionTest {
    private fun say(p: OcrPage, strict: Boolean = true, lang: Lang = Lang.EN, dosesOnly: Boolean = false) =
        composer(lang, strict).prescription(PrescriptionParser.parse(p, strict), p, dosesOnly).text

    // ---------------- the fixed table ----------------

    @Test
    fun dosageTable() {
        fun en(c: String) = DosageCodes.expand(c, Lang.EN)
        assertEquals("morning 1, afternoon none, night 1", en("1-0-1"))
        assertEquals("morning 1, afternoon 1, night 1", en("1-1-1"))
        assertEquals("morning none, afternoon none, night 1", en("0-0-1"))
        assertEquals("morning half, afternoon none, night half", en("½-0-½"))
        assertEquals("morning half, afternoon none, night half", en("1/2-0-1/2"))
        assertEquals("morning 2, afternoon none, night 2", en("2 - 0 - 2"))
        assertEquals("once a day", en("OD"))
        assertEquals("twice a day", en("BD"))
        assertEquals("twice a day", en("b.d."))
        assertEquals("three times a day", en("TDS"))
        assertEquals("four times a day", en("QID"))
        assertEquals("at bedtime", en("HS"))
        assertEquals("only when needed", en("SOS"))
        assertEquals("before food", en("AC"))
        assertEquals("after food", en("PC"))
        assertEquals("for 5 days", en("x 5 days"))
        assertEquals("for 5 days", en("X5 DAYS"))
        assertEquals("सुबह 1, दोपहर कुछ नहीं, रात 1", DosageCodes.expand("1-0-1", Lang.HI))
        assertEquals("दिवसातून दोनदा", DosageCodes.expand("BD", Lang.MR))
    }

    @Test
    fun whatIsNotInTheTableStaysAsPrinted() {
        for (c in listOf("QDS", "STAT", "1-0", "1-0-1-1", "1½-0-1", "12-10-26", "12-10-2026", "10 pc", "pc", "5-5-5", "x days", ""))
            assertNull(c, DosageCodes.expand(c, Lang.EN))
        assertNull("OD on an eye medicine can mean the right eye", DosageCodes.expand("OD", Lang.EN, eyeMedicine = true))
        assertEquals("twice a day", DosageCodes.expand("BD", Lang.EN, eyeMedicine = true))
    }

    @Test
    fun datesAndOrdinaryWordsAreNotCodes() {
        for (t in listOf("Date 12-10-2026", "Body lotion", "God", "10 pcs", "Accurate")) assertFalse(t, DosageCodes.containsCode(t))
        // A short date may look like the pattern, but its numbers are never expanded.
        assertNull(DosageCodes.expand("12-10-26", Lang.EN))
    }

    // ---------------- a whole page ----------------

    private val printed = page("Dr. Anita Kulkarni MBBS", "Sunrise Clinic, Pune", "Date: 12/12/2026", "Patient: R. Patil  Age 54",
        "Rx", "1. Tab. Amoxycillin 500 mg 1-0-1 x 5 days", "2. Cap. Omeprazole 20 mg OD AC", "3. Syp. Ambroxol 5 ml TDS", "4. Tab. Dolo 650 mg SOS")

    @Test
    fun readsEveryMedicineInOrder() {
        assertEquals(PageKind.PRESCRIPTION, TextClassifier.classify(printed))
        val s = say(printed)
        assertTrue(s, s.startsWith("A printed prescription. Dr. Anita Kulkarni MBBS. Sunrise Clinic, Pune. 12/12/2026."))
        val order = listOf("Amoxycillin 500 mg, morning 1, afternoon none, night 1, for 5 days.", "Omeprazole 20 mg, once a day, before food.",
            "Ambroxol 5 ml, three times a day.", "Dolo 650 mg, only when needed.")
        order.forEach { assertTrue("$it\nnot in: $s", s.contains(it)) }
        assertEquals(order.map { s.indexOf(it) }.sorted(), order.map { s.indexOf(it) })
        assertTrue(s, s.endsWith("Hold and say 'read all' for the rest."))
    }

    @Test
    fun scheduleInTheWearersLanguageNameAsPrinted() {
        val s = say(printed, lang = Lang.MR)
        assertTrue(s, s.contains("Amoxycillin 500 mg") && s.contains("सकाळी 1, दुपारी काही नाही, रात्री 1") && s.contains("5 दिवस"))
    }

    @Test
    fun doseQuestionReadsTheSchedulesAndGivesNoAdvice() {
        val s = say(printed, dosesOnly = true)
        assertTrue(s, s.startsWith("The printed directions say:") && s.contains("only when needed") && s.endsWith("I can't give dosing advice. Please ask a doctor or pharmacist."))
    }

    @Test
    fun disputedScheduleIsNotRead() {
        val p = page(L("Dr. Anita Kulkarni"), L("Sunrise Clinic"), L("Rx"), L("Tab. Amoxycillin 500 mg 1-0-1", alt = "Tab. Amoxycillin 500 mg 1-1-1"))
        val s = say(p)
        assertTrue(s, s.contains("Amoxycillin") && s.contains("I couldn't read the dose clearly"))
        assertFalse(s, s.contains("morning") || s.contains("500"))
        val c = PrescriptionParser.parse(p, true).checks.single()
        assertFalse(c.agreed || c.spoken)
        assertTrue(say(p, strict = false).contains("morning 1, afternoon none, night 1"))
    }

    @Test
    fun unknownCodeIsReadAsPrinted() {
        val s = say(page("Dr. Anita Kulkarni", "Sunrise Clinic", "Rx", "Tab. Amoxycillin 500 mg STAT"))
        assertTrue(s, s.contains("Amoxycillin 500 mg, STAT."))
    }

    @Test
    fun scheduleOnTheLineBelow() {
        val s = say(page("Dr. Anita Kulkarni", "Sunrise Clinic", "Rx", "Tab. Amoxycillin 500 mg", "1-0-1 x 5 days", "Tab. Dolo 650 mg SOS"))
        assertTrue(s, s.contains("Amoxycillin 500 mg, morning 1, afternoon none, night 1, for 5 days."))
    }

    @Test
    fun odOnEyeDropsIsReadAsPrinted() {
        val s = say(page("Dr. Anita Kulkarni", "Sunrise Eye Clinic", "Rx", "Eye drops Moxifloxacin 0.5 % OD"))
        assertTrue(s, s.contains("OD") && !s.contains("once a day"))
    }

    // ---------------- handwriting ----------------

    @Test
    fun printedLetterheadWithHandwrittenMedicines() {
        val p = page(L("Dr. Anita Kulkarni MBBS"), L("Sunrise Clinic, Pune"), L("Patient: R. Patil  Age 54"), L("Tcb Amx 5oo I-o-l", conf = 0.2f), L("Cep Omz", conf = 0.2f))
        assertEquals(PageKind.PRESCRIPTION, TextClassifier.classify(p))
        val s = say(p)
        assertTrue(s, s.contains("The medicines on this prescription look handwritten. I can't read handwriting reliably. Please ask someone to check."))
        for (bad in listOf("Amx", "Omz", "5oo", "500", "morning")) assertFalse(bad, s.contains(bad))
    }

    @Test
    fun uncertainMedicineLineIsNamedAsUnclearNotGuessed() {
        val p = page(L("Dr. Anita Kulkarni"), L("Sunrise Clinic"), L("Rx"), L("Tab. Dolo 650 mg SOS"), L("Tab. Amxyln 5OO mg 1-0-1", conf = 0.3f))
        val s = say(p)
        assertTrue(s, s.contains("Dolo 650 mg") && s.contains("Some medicine lines aren't clear"))
        assertFalse(s, s.contains("Amxyln") || s.contains("500"))
    }
}
