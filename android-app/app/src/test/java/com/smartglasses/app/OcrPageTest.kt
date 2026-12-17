package com.smartglasses.app

import com.smartglasses.app.lang.Lang
import com.smartglasses.app.reading.Advice
import com.smartglasses.app.reading.Box
import com.smartglasses.app.reading.FramingAdvisor
import com.smartglasses.app.reading.LineOrder
import com.smartglasses.app.reading.OcrLine
import com.smartglasses.app.reading.OcrMerge
import com.smartglasses.app.reading.OcrPage
import com.smartglasses.app.reading.OcrRow
import com.smartglasses.app.reading.PageKind
import com.smartglasses.app.reading.TextClassifier
import com.smartglasses.app.reading.tooHardToRead
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrPageTest {
    private fun at(text: String, x: Int, y: Int, w: Int = 400, h: Int = 30, conf: Float? = 0.9f) = OcrLine(text, Box(x, y, x + w, y + h), conf)
    private fun order(vararg l: OcrLine) = LineOrder.rows(l.toList().shuffled(java.util.Random(3))).map { r -> r.joinToString(" | ") { it.text } }

    // ---------------- reading order ----------------

    @Test
    fun topToBottomLeftToRight() =
        assertEquals(listOf("a | b", "c", "d"), order(at("d", 10, 200), at("b", 500, 12), at("a", 10, 10), at("c", 10, 100)))

    @Test
    fun slightlyTiltedRowStaysTogether() =
        assertEquals(listOf("Tab. Dolo | 1-0-1 | 5 days"), order(at("Tab. Dolo", 10, 10, 200), at("1-0-1", 300, 15, 80), at("5 days", 500, 20, 80)))

    @Test
    fun newspaperColumnsAreReadOneAfterTheOther() {
        val lines = (1..4).flatMap { listOf(at("L$it", 10, it * 50), at("R$it", 500, it * 50 + 8)) } + at("Headline", 10, 0, w = 890)
        assertEquals(listOf("Headline", "L1", "L2", "L3", "L4", "R1", "R2", "R3", "R4"), order(*lines.toTypedArray()))
    }

    @Test
    fun prescriptionTableIsNotSplitIntoColumns() {
        val lines = (1..4).flatMap { listOf(at("Tab. M$it", 10, it * 50, 300), at("1-0-1", 400, it * 50, 100), at("5 days", 600, it * 50, 100)) }
        assertEquals((1..4).map { "Tab. M$it | 1-0-1 | 5 days" }, order(*lines.toTypedArray()))
    }

    // ---------------- two recognisers ----------------

    @Test
    fun devanagariWinsWhereItIsDevanagariAndLatinElsewhere() {
        val p = OcrMerge.page(
            latin = listOf(at("Crocin 500 mg", 10, 10), at("3lisT 3NT", 10, 100)),
            devanagari = listOf(at("Crocin 50O mg", 10, 12), at("औषध गोळी", 10, 100)), width = 1000, height = 1000)
        assertEquals(listOf("Crocin 500 mg", "औषध गोळी"), p.rows.map { it.text })
        assertEquals("Crocin 50O mg", p.rows[0].altText)
        assertEquals("3lisT 3NT", p.rows[1].altText)
    }

    @Test
    fun lineOnlyTheOtherRecogniserSawIsKept() {
        val p = OcrMerge.page(listOf(at("Crocin", 10, 10)), listOf(at("Crocin", 10, 10), at("Exp 03/2027", 10, 100)), 1000, 1000)
        assertEquals(listOf("Crocin", "Exp 03/2027"), p.rows.map { it.text })
    }

    // ---------------- what kind of page ----------------

    private fun kind(vararg l: String) = TextClassifier.classify(page(*l))

    @Test
    fun kinds() {
        assertEquals(PageKind.MEDICINE, kind("Crocin Tablets", "Paracetamol IP 500 mg", "Exp 03/2027"))
        assertEquals(PageKind.MEDICINE, kind("पैरासिटामोल गोली", "500 mg"))
        assertEquals("a food label has mg, Mfg and Exp too", PageKind.TEXT,
            kind("Nutrition Information per 100 g", "Energy 480 kcal, Protein 7 g, Sodium 300 mg", "Ingredients wheat flour sugar salt oil milk", "Mfg 01/2026 Exp 06/2026 Batch K12"))
        assertEquals("Dr. Reddy's is a company, not a doctor", PageKind.MEDICINE,
            kind("Omez Capsules 20 mg", "Dr. Reddy's Laboratories Ltd", "Rx Schedule H", "Batch A12 Mfg 01/2026", "Exp 12/2027 M.R.P. Rs 60"))
        assertEquals(PageKind.BILL, kind("Sharma Stores Invoice 221", "Rice 5 kg 300 Dal 2 kg 240", "Soap 3 pieces 90 Oil 1 litre 160", "Total Amount 790 GST included thank you"))
        assertEquals(PageKind.LETTER, kind("Subject: Change of meeting date", "Dear Sir, the meeting planned for Monday has been moved", "to Thursday at ten. Please confirm.", "Yours sincerely, A. Joshi"))
        assertEquals(PageKind.NONE, kind("Pentel"))
        assertEquals(PageKind.NONE, kind("EXIT", "Platform 4"))
        assertEquals(PageKind.NONE, TextClassifier.classify(OcrPage.EMPTY))
    }

    // ---------------- is a high-res photo worth it? ----------------

    @Test
    fun smallOrUncertainTextAsksForMoreDetail() {
        assertTrue(page(L("Paracetamol Tablets", height = 12), L("Exp 03/2027", height = 12)).tooHardToRead())
        assertTrue(page(L("Paracetamol Tablets", conf = 0.5f), L("Exp 03/2027", conf = 0.5f)).tooHardToRead())
        assertFalse(page("Paracetamol Tablets", "Exp 03/2027").tooHardToRead())
        assertFalse("a stray word in a scene", page(L("Pentel", height = 8)).tooHardToRead())
        assertFalse(OcrPage.EMPTY.tooHardToRead())
    }

    // ---------------- framing ----------------

    private fun framed(kind: PageKind, boxes: List<Box>, conf: Float = 0.9f, sharp: Float = 200f) = FramingAdvisor.check(
        OcrPage(boxes.map { OcrRow(listOf(OcrLine("some words here", it, conf))) }, 1000, 1000, sharpness = sharp), kind)

    @Test
    fun oneInstructionAtATime() {
        val ok = listOf(Box(100, 100, 800, 140), Box(100, 200, 800, 240), Box(100, 300, 800, 340))
        assertEquals(Advice.NONE, framed(PageKind.MEDICINE, ok))
        assertEquals(Advice.CUT_LEFT, framed(PageKind.MEDICINE, ok.map { it.copy(left = 0) }))
        assertEquals(Advice.CUT_RIGHT, framed(PageKind.MEDICINE, ok.map { it.copy(right = 1000) }))
        assertEquals(Advice.PAGE_TOO_CLOSE, framed(PageKind.PRESCRIPTION, ok.map { it.copy(left = 0) }))
        assertEquals(Advice.BLURRY, framed(PageKind.NONE, ok, conf = 0.3f, sharp = 5f))
        assertEquals(Advice.HANDWRITTEN, framed(PageKind.NONE, ok, conf = 0.3f))
        assertEquals(Advice.NO_TEXT, FramingAdvisor.check(OcrPage(emptyList(), 1000, 1000, sharpness = 200f), PageKind.NONE))
        assertEquals(Advice.BLURRY, FramingAdvisor.check(OcrPage(emptyList(), 1000, 1000, sharpness = 5f), PageKind.NONE))
    }

    @Test
    fun adviceIsSpokenInTheChosenLanguage() {
        assertEquals("Too blurry. Hold it still.", composer().advice(Advice.BLURRY)!!.text)
        for (a in Advice.entries.filter { it != Advice.NONE }) for (l in Lang.entries) assertEquals(l, composer(l).advice(a)!!.parts.single().lang)
    }

    // ---------------- documents ----------------

    private val letter = page("Subject: Change of meeting date", "Dear Sir, the meeting planned for Monday has been moved to Thursday at ten in the morning",
        "Please confirm.", "Yours sincerely", "A. Joshi")

    @Test
    fun longPageGivesTheStartAndTheHint() {
        val s = composer().document(PageKind.LETTER, letter).text
        assertTrue(s, s.startsWith("A printed letter. Subject: Change of meeting date"))
        assertTrue(s, s.endsWith("Hold and say 'read all' for the rest."))
        assertFalse(s, s.contains("Joshi"))
        val all = composer().full(letter).text
        letter.rows.forEach { assertTrue(all, all.contains(it.text)) }
    }

    @Test
    fun readAllDoesNotSpeakADisputedAmount() {
        val p = page(L("Keep in a cool place"), L("Warfarin 25 mg", alt = "Warfarin 2.5 mg"))
        val s = composer().full(p).text
        assertFalse(s, s.contains("25 mg"))
        assertTrue(s, s.contains("I couldn't read the dose clearly"))
    }
}
