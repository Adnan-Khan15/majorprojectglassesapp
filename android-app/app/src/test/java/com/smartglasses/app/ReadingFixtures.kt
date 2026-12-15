package com.smartglasses.app

import com.smartglasses.app.lang.Lang
import com.smartglasses.app.reading.Box
import com.smartglasses.app.reading.OcrLine
import com.smartglasses.app.reading.OcrPage
import com.smartglasses.app.reading.OcrRow
import com.smartglasses.app.reading.ReadingComposer
import com.smartglasses.app.reading.Voices
import java.time.LocalDate

/** Made-up OCR pages. [alt]: what the other recogniser read in the same place (default: the same). */
internal data class L(val text: String, val alt: String? = text, val conf: Float? = 0.9f, val height: Int = 30, val lang: Lang = Lang.EN)

internal fun page(vararg lines: L, width: Int = 1200, heightPx: Int = 1600, sharpness: Float? = 200f): OcrPage {
    var y = 100
    val rows = lines.map { l ->
        val box = Box(100, y, 900, y + l.height)
        y += l.height + 20
        OcrRow(listOf(OcrLine(l.text, box, l.conf)), l.alt?.let { listOf(OcrLine(it, box, l.conf)) }.orEmpty(), l.lang)
    }
    return OcrPage(rows, width, heightPx, sharpness = sharpness)
}

internal fun page(vararg lines: String) = page(*lines.map { L(it) }.toTypedArray())

internal val TODAY: LocalDate = LocalDate.of(2026, 12, 15)
internal fun composer(lang: Lang = Lang.EN, strict: Boolean = true) =
    ReadingComposer(Voices(lang) { l -> if (l.usesDevanagari) l else Lang.HI }, strict, TODAY)
