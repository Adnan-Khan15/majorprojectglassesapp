package com.smartglasses.app.ui

import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartglasses.app.glassesApp
import com.smartglasses.app.reading.OcrLine
import java.util.Locale

private fun conf(f: Float?) = f?.let { "%.2f".format(Locale.US, it) } ?: "?"

/** The last reading: which photo, timings, what each recogniser saw, and the number checks. */
@Composable
fun ReadingDiagnostics() {
    val report by LocalContext.current.glassesApp.reader.report.collectAsStateWithLifecycle()
    Section("Text reading (last photo)") {
        val r = report
        if (r == null) { Text("Nothing read yet."); return@Section }
        val small = MaterialTheme.typography.bodySmall
        Text("${r.trigger}: ${r.kind.name.lowercase()}, photo ${r.photo}")
        Text("High-res photo: " + (if (!r.highResAsked) "not asked for" else "asked for, ${r.highResMs} ms until it ${if ("high-res" in r.photo) "arrived and was used" else "ended (not used)"}"), style = small)
        Text("OCR ${r.ocrMs} ms · ${r.page.wordCount} words · print height ${r.page.medianPrintHeight} px · confidence ${conf(r.page.meanConfidence)} · sharpness ${r.page.sharpness?.toInt() ?: "?"} · advice ${r.advice.name.lowercase()}", style = small)
        Text("Spoken: ${r.spoken ?: "nothing (the scene was described instead)"}", style = small)
        if (r.checks.isNotEmpty()) {
            Text("Number checks (${r.checks.count { !it.agreed }} disagreements)", style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
            r.checks.forEach { Text(it.toString(), style = small, color = if (it.agreed) MaterialTheme.colorScheme.onSurface else StatusColors.bad) }
        }
        Raw("In reading order, with language") { r.page.rows.map { "[${it.lang.code}] ${it.text}" } }
        Raw("Latin recogniser") { r.page.latin.map(::line) }
        Raw("Devanagari recogniser") { r.page.devanagari.map(::line) }
    }
}

private fun line(l: OcrLine) = "${conf(l.confidence)}  ${l.text}"

@Composable
private fun Raw(title: String, lines: () -> List<String>) {
    Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
    SelectionContainer { Text(lines().joinToString("\n").ifEmpty { "nothing" }, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
}
