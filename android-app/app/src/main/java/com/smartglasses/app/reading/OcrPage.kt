package com.smartglasses.app.reading

import com.smartglasses.app.lang.Lang
import com.smartglasses.app.lang.Script

/** Pixel rectangle in the upright photo. */
data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = (right - left).coerceAtLeast(0)
    val height get() = (bottom - top).coerceAtLeast(0)
    val cy get() = (top + bottom) / 2
    fun overlapX(o: Box) = (minOf(right, o.right) - maxOf(left, o.left)).coerceAtLeast(0)
    fun overlapY(o: Box) = (minOf(bottom, o.bottom) - maxOf(top, o.top)).coerceAtLeast(0)
    /** Share of this box that lies inside [o]. */
    fun coveredBy(o: Box) = if (width == 0 || height == 0) 0f else overlapX(o).toFloat() * overlapY(o) / (width.toFloat() * height)
    fun union(o: Box) = Box(minOf(left, o.left), minOf(top, o.top), maxOf(right, o.right), maxOf(bottom, o.bottom))
}

/** [confidence] 0..1, or null if the recogniser didn't say. */
data class OcrWord(val text: String, val confidence: Float?)

/** One line as one recogniser read it. */
data class OcrLine(val text: String, val box: Box, val confidence: Float?, val words: List<OcrWord> = text.split(' ').map { OcrWord(it, confidence) })

/**
 * Lines printed side by side, read left to right. [alt] is what the OTHER recogniser read in the
 * same place: medicine strengths are only trusted when both agree.
 */
data class OcrRow(val lines: List<OcrLine>, val alt: List<OcrLine> = emptyList(), val lang: Lang = Lang.EN) {
    val text: String = lines.joinToString(" ") { it.text.trim() }
    val altText: String = alt.joinToString(" ") { it.text.trim() }
    val box: Box = lines.map { it.box }.reduce(Box::union)
    /** Height of the tallest line, i.e. the print size. */
    val printHeight: Int = lines.maxOf { it.box.height }
    val confidence: Float? = lines.mapNotNull { l -> l.confidence?.let { it to l.text.length } }
        .let { c -> if (c.isEmpty()) null else c.sumOf { (f, n) -> f.toDouble() * n }.toFloat() / c.sumOf { it.second }.coerceAtLeast(1) }
    val altConfidence: Float? = alt.mapNotNull { it.confidence }.minOrNull()

    /** Lowest confidence among the words that contain [part] (compared without look-alike errors). */
    fun wordConfidence(part: String): Float? {
        val key = Numbers.squash(part)
        return lines.flatMap { it.words }.filter { Numbers.squash(it.text).contains(key) }.mapNotNull { it.confidence }.minOrNull() ?: confidence
    }
}

/** Everything read from one photo, in reading order. */
data class OcrPage(
    val rows: List<OcrRow>,
    val width: Int,
    val height: Int,
    /** Raw output per recogniser (Diagnostics). */
    val latin: List<OcrLine> = emptyList(),
    val devanagari: List<OcrLine> = emptyList(),
    /** Largest print first on one line: only Gemma's hint, never read out. */
    val hint: String = "",
    /** Sharpness measure of the photo (variance of the Laplacian); null if not computed. */
    val sharpness: Float? = null,
) {
    val text: String get() = rows.joinToString("\n") { it.text }
    val wordCount: Int get() = rows.sumOf { r -> r.text.split(Regex("\\s+")).count { w -> w.count(Char::isLetterOrDigit) >= 2 || w.any(Char::isDigit) } }
    val meanConfidence: Float? get() = rows.mapNotNull { r -> r.confidence?.let { it to r.text.length } }
        .let { c -> if (c.isEmpty()) null else c.sumOf { (f, n) -> f.toDouble() * n }.toFloat() / c.sumOf { it.second }.coerceAtLeast(1) }
    val medianPrintHeight: Int get() = rows.map { it.printHeight }.sorted().let { if (it.isEmpty()) 0 else it[it.size / 2] }

    companion object { val EMPTY = OcrPage(emptyList(), 0, 0) }
}

/** Thresholds of the reading pipeline. Starting values, NOT tuned on real photos yet (see docs/READING_TEST_TANISH.md). */
object ReadingLimits {
    /** ML Kit asks for characters of at least 16 px; a line box is a little taller than its letters. */
    const val MIN_PRINT_PX = 20
    const val GOOD_CONFIDENCE = 0.7f
    /** Below this a field (name, strength, date) is not spoken. */
    const val MIN_FIELD_CONFIDENCE = 0.6f
    /** Below this a line isn't read out at all. */
    const val MIN_LINE_CONFIDENCE = 0.35f
    const val HANDWRITING_CONFIDENCE = 0.5f
    const val MIN_SHARPNESS = 40f
    /** "Lots of other printed text": a letter, a bill, a page. */
    const val DOCUMENT_WORDS = 15
    const val FIRST_LINES = 3
    const val FIRST_WORDS = 25
}

/** Is the text there, but too small or too uncertain to read from this photo? Then a high-res photo is worth it. */
fun OcrPage.tooHardToRead(): Boolean {
    if (rows.size < 2 && wordCount < 3) return false  // a stray word in an ordinary scene
    return medianPrintHeight < ReadingLimits.MIN_PRINT_PX || (meanConfidence ?: 1f) < ReadingLimits.GOOD_CONFIDENCE
}

/** Combines the two recognisers' lines. Pure. */
object OcrMerge {
    fun page(
        latin: List<OcrLine>, devanagari: List<OcrLine>, width: Int, height: Int,
        hint: String = "", sharpness: Float? = null, tag: (String) -> Lang = { Script.tag(it, null, Lang.EN) },
    ): OcrPage {
        // The Latin recogniser turns Devanagari print into nonsense, so there the other one wins.
        val deva = devanagari.filter { Script.mostlyDevanagari(it.text) && Script.devanagariLetters(it.text) >= 2 }
        val lat = latin.filter { l -> Script.latinLetters(l.text) + l.text.count(Char::isDigit) > 0 && deva.none { l.box.coveredBy(it.box) >= 0.5f } }
        val missedByLatin = devanagari.filter { d -> d !in deva && d.text.count(Char::isLetterOrDigit) >= 2 && latin.none { d.box.coveredBy(it.box) >= 0.3f } }
        val fromDevanagari = (deva + missedByLatin).toSet()
        val rows = LineOrder.rows(lat + deva + missedByLatin).map { lines ->
            val other = if (lines.any { it in fromDevanagari }) latin else devanagari
            val row = OcrRow(lines)
            val alt = other.filter { o -> o.box.height > 0 && o.box.overlapY(row.box) >= o.box.height * 0.5f && o.box.overlapX(row.box) > 0 && o !in lines }
                .sortedBy { it.box.left }
            OcrRow(lines, alt, tag(row.text))
        }
        return OcrPage(rows, width, height, latin, devanagari, hint, sharpness)
    }
}

/** Reading order: top to bottom, left to right; newspaper-like columns one after the other. Pure. */
object LineOrder {
    fun rows(lines: List<OcrLine>): List<List<OcrLine>> = columns(lines).flatMap(::toRows)

    private fun toRows(lines: List<OcrLine>): List<List<OcrLine>> {
        val rows = mutableListOf<MutableList<OcrLine>>()
        for (l in lines.sortedBy { it.box.cy }) {
            val row = rows.lastOrNull()?.takeIf { r ->
                r.all { m ->
                    val small = minOf(m.box.height, l.box.height).coerceAtLeast(1)
                    m.box.overlapY(l.box) >= small * 0.5f && m.box.overlapX(l.box) <= minOf(m.box.width, l.box.width) * 0.2f
                }
            }
            if (row != null) row += l else rows += mutableListOf(l)
        }
        return rows.map { r -> r.sortedBy { it.box.left } }
    }

    /**
     * Splits at an empty vertical gutter, but only between two blocks of prose (long lines): the
     * columns of a prescription table (medicine | dose | days) must stay on one row.
     */
    private fun columns(lines: List<OcrLine>): List<List<OcrLine>> {
        if (lines.size < 6) return listOf(lines)
        fun prose(l: List<OcrLine>) = l.size >= 3 && l.sumOf { it.box.width.toDouble() / it.box.height.coerceAtLeast(1) } / l.size >= 8
        val x = lines.map { it.box.right }.distinct().sorted().firstOrNull { x ->
            val left = lines.filter { it.box.right <= x }
            val right = lines.filter { it.box.left > x }
            prose(left) && prose(right) && left.size + right.size >= lines.size * 0.8 && overlapTall(left, right)
        } ?: return listOf(lines)
        // Lines across the gutter (a headline) separate what is above them from what is below.
        val spanning = lines.filter { it.box.right > x && it.box.left <= x }.sortedBy { it.box.cy }
        val out = mutableListOf<List<OcrLine>>()
        var from = Int.MIN_VALUE
        for (s in spanning + null) {
            val to = s?.box?.cy ?: Int.MAX_VALUE
            val band = lines.filter { it !in spanning && it.box.cy in from until to }
            band.filter { it.box.right <= x }.takeIf { it.isNotEmpty() }?.let { out += it }
            band.filter { it.box.left > x }.takeIf { it.isNotEmpty() }?.let { out += columns(it) }
            s?.let { out += listOf(it) }
            from = to
        }
        return out
    }

    private fun overlapTall(a: List<OcrLine>, b: List<OcrLine>): Boolean {
        val ya = a.map { it.box }.reduce(Box::union)
        val yb = b.map { it.box }.reduce(Box::union)
        return ya.overlapY(yb) >= minOf(ya.height, yb.height) * 0.5f
    }
}
