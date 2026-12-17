package com.smartglasses.app.reading

import android.os.SystemClock
import android.util.Log
import com.smartglasses.app.ai.SceneDescriber
import com.smartglasses.app.lang.Lang
import com.smartglasses.app.lang.Languages
import com.smartglasses.app.lang.Phrases
import com.smartglasses.app.lang.Utterance
import com.smartglasses.app.settings.AppSettings
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.LocalDate

/** What the last reading did, for Diagnostics. */
data class ReadingReport(
    val trigger: String,
    val kind: PageKind,
    val photo: String,            // "1200x1600 (high-res)"
    val highResAsked: Boolean,
    val highResMs: Long?,         // from asking for the photo until it was complete
    val ocrMs: Long,
    val page: OcrPage,
    val advice: Advice,
    val checks: List<DoseCheck>,
    val spoken: String?,
)

/** A finished reading, for speech and History. */
data class Reading(val kind: PageKind, val utterance: Utterance, val fullText: String, val photo: String, val checks: List<DoseCheck>, val ocrMs: Long)

/**
 * Turns a photo into a read-out: OCR, one high-res photo if needed, then the parsers and
 * [ReadingComposer]. Gemma only ever picks the package's colour and kind from a fixed list, and
 * fills in a missing name or form that must be in the OCR text.
 */
class Reader(
    private val ocr: OcrEngine,
    private val describer: SceneDescriber,
    private val settings: AppSettings,
    private val languages: Languages,
) {
    /** How to get one high-res photo of what is in front of the glasses; null = not possible (gallery, old firmware). */
    class HighRes(val announce: suspend (Utterance) -> Unit, val take: suspend () -> ByteArray?)

    private class LastPage(val page: OcrPage, val atMs: Long)
    @Volatile private var lastPage: LastPage? = null

    private val _report = MutableStateFlow<ReadingReport?>(null)
    val report: StateFlow<ReadingReport?> = _report.asStateFlow()

    private class Scanned(val page: OcrPage, val kind: PageKind, val advice: Advice, val photo: String, val asked: Boolean, val highResMs: Long?, val ocrMs: Long, val pack: Deferred<Package?>?)

    private fun composer() = ReadingComposer(Voices(languages.voice, languages::devanagariVoice), settings.strictDoseCheck.value, LocalDate.now())
    private fun needsHighRes(kind: PageKind) = kind == PageKind.MEDICINE || kind == PageKind.PRESCRIPTION

    /** A tap. Null utterance: nothing worth reading, describe the scene (with [TapResult.hint]). */
    class TapResult(val reading: Reading?, val hint: String, val ocrMs: Long)

    suspend fun tap(jpeg: ByteArray, highRes: HighRes?): TapResult = coroutineScope {
        val s = scanPage(jpeg, null, highRes, explicit = false, scope = this)
        val u: Utterance? = when (s.kind) {
            PageKind.NONE -> if (s.advice == Advice.HANDWRITTEN && s.page.rows.size >= 3 && s.page.wordCount >= 5) composer().advice(s.advice) else null
            else -> summary(s, "tap").first
        }
        val checks = lastChecks
        publish("tap", s, u, if (u != null) checks else emptyList())
        s.pack?.cancel()
        TapResult(u?.let { Reading(s.kind, it, s.page.text, s.photo, checks, s.ocrMs) }, s.page.hint, s.ocrMs)
    }

    /** A spoken request that is about print. Never answered by the model. */
    suspend fun answer(intent: ReadIntent, jpeg: ByteArray, scan: OcrEngine.Scan?, highRes: HighRes?): Reading = coroutineScope {
        val c = composer()
        lastPage?.takeIf { intent == ReadIntent.READ_ALL && SystemClock.elapsedRealtime() - it.atMs < LAST_PAGE_TTL_MS }?.let { last ->
            val kind = TextClassifier.classify(last.page)
            val u = c.full(last.page)
            _report.value = _report.value?.copy(trigger = "read all (last photo)", spoken = u.text)
            return@coroutineScope Reading(kind, u, last.page.text, "last photo", emptyList(), 0)
        }
        val s = scanPage(jpeg, scan, highRes, explicit = true, scope = this)
        val blocked = s.advice in setOf(Advice.NO_TEXT, Advice.BLURRY, Advice.HANDWRITTEN, Advice.UNCLEAR)
        var checks = emptyList<DoseCheck>()
        var u: Utterance = when (intent) {
            ReadIntent.READ_ALL -> if (blocked) c.advice(s.advice)!! else c.full(s.page) + (c.advice(s.advice) ?: Utterance.EMPTY)
            ReadIntent.EXPIRY -> {
                val label = MedicineParser.parse(s.page, settings.strictDoseCheck.value).also { checks = it.checks }
                c.expiry(label, s.page) + if (label.expiry == null) (c.advice(helpful(s, label)) ?: Utterance.EMPTY) else Utterance.EMPTY
            }
            ReadIntent.DOSE -> when (s.kind) {
                PageKind.PRESCRIPTION -> PrescriptionParser.parse(s.page, settings.strictDoseCheck.value).also { checks = it.checks }.let { c.prescription(it, s.page, dosesOnly = true) }
                PageKind.MEDICINE -> MedicineParser.parse(s.page, settings.strictDoseCheck.value).also { checks = it.checks }.let { c.dose(it, s.page) }
                else -> c.noDoseAdvice()
            }
            ReadIntent.MEDICINE -> when {
                s.kind == PageKind.MEDICINE || s.kind == PageKind.PRESCRIPTION -> summary(s, "question").also { checks = it.second }.first
                blocked -> c.advice(s.advice)!!
                else -> c.noMedicine()
            }
            else -> when {
                s.kind == PageKind.MEDICINE || s.kind == PageKind.PRESCRIPTION -> summary(s, "question").also { checks = it.second }.first
                blocked -> c.advice(s.advice)!!
                s.kind == PageKind.NONE -> c.full(s.page) + (c.advice(s.advice) ?: Utterance.EMPTY)
                else -> summary(s, "question").also { checks = it.second }.first
            }
        }
        u = u.merged()
        s.pack?.cancel()
        publish(intent.name.lowercase().replace('_', ' '), s, u, checks)
        Reading(s.kind, u, s.page.text, s.photo, checks, s.ocrMs)
    }

    // ---------------- steps ----------------

    private var lastChecks: List<DoseCheck> = emptyList()

    /** OCR on the normal photo; if it needs more detail, "Reading…", ONE high-res photo, and OCR on that. */
    private suspend fun scanPage(jpeg: ByteArray, scan: OcrEngine.Scan?, highRes: HighRes?, explicit: Boolean, scope: kotlinx.coroutines.CoroutineScope): Scanned {
        val t0 = SystemClock.elapsedRealtime()
        var page = ocr.page(jpeg, languages.chosen, scan)
        var kind = TextClassifier.classify(page)
        var advice = FramingAdvisor.check(page, kind)
        var ocrMs = SystemClock.elapsedRealtime() - t0
        var photo = "${page.width}x${page.height}"
        var asked = false
        var highResMs: Long? = null
        // The package is described from the first photo while the second one is on its way.
        fun describePackage() = if (kind == PageKind.MEDICINE && describer.isGemmaReady) scope.async { runCatching { Package.from(describer.describePackage(jpeg)) }.getOrNull() } else null
        var pack = describePackage()
        val wanted = needsHighRes(kind) || page.tooHardToRead() || (explicit && advice != Advice.NONE)
        if (wanted && highRes != null) {
            asked = true
            highRes.announce(Utterance(Phrases.READING(languages.voice), languages.voice))
            val t1 = SystemClock.elapsedRealtime()
            val big = highRes.take()
            highResMs = SystemClock.elapsedRealtime() - t1
            if (big != null) {
                val t2 = SystemClock.elapsedRealtime()
                val second = ocr.page(big, languages.chosen)
                ocrMs += SystemClock.elapsedRealtime() - t2
                // The wearer may have moved: a second photo with much less text doesn't replace the first.
                if (second.wordCount >= page.wordCount * 0.6f) {
                    page = second
                    kind = TextClassifier.classify(page).let { if (it == PageKind.NONE && needsHighRes(kind)) kind else it }
                    advice = FramingAdvisor.check(page, kind)
                    photo = "${page.width}x${page.height} (high-res)"
                }
            }
        }
        if (pack == null) pack = describePackage()
        if (page.wordCount >= 3) lastPage = LastPage(page, SystemClock.elapsedRealtime())
        Log.d(TAG, "read $photo: $kind, ${page.wordCount} words, print ${page.medianPrintHeight} px, confidence ${page.meanConfidence}, sharpness ${page.sharpness}, advice $advice")
        return Scanned(page, kind, advice, photo, asked, highResMs, ocrMs, pack)
    }

    /** The read-out for a page of a known kind, and the number checks behind it. */
    private suspend fun summary(s: Scanned, from: String): Pair<Utterance, List<DoseCheck>> {
        val c = composer()
        val strict = settings.strictDoseCheck.value
        val result = when (s.kind) {
            PageKind.MEDICINE -> {
                val label = fill(MedicineParser.parse(s.page, strict), s.page)
                val pack = s.pack?.await()
                (c.medicine(label, s.page, pack) + (c.advice(helpful(s, label, pack)) ?: Utterance.EMPTY)) to label.checks
            }
            PageKind.PRESCRIPTION -> {
                val p = PrescriptionParser.parse(s.page, strict)
                // A page that is cut off or blurred isn't "handwritten": say what to do instead.
                val framing = s.advice.takeIf { it == Advice.PAGE_TOO_CLOSE || it == Advice.BLURRY }
                val u = if (p.medicines.isEmpty() && framing != null) Utterance(Phrases.PRESCRIPTION(languages.voice), languages.voice) else c.prescription(p, s.page)
                (u + (framing?.let { c.advice(it) } ?: Utterance.EMPTY)) to p.checks
            }
            else -> {
                val blocked = s.advice in setOf(Advice.BLURRY, Advice.HANDWRITTEN, Advice.UNCLEAR)
                (if (blocked) c.advice(s.advice)!! else c.document(s.kind, s.page) + (c.advice(s.advice) ?: Utterance.EMPTY)) to emptyList()
            }
        }
        result.second.filter { !it.agreed }.forEach { Log.w(TAG, "$from: $it") }
        lastChecks = result.second
        return result.first.merged() to result.second
    }

    /** One instruction that could bring the missing field into view. */
    private fun helpful(s: Scanned, label: MedicineLabel, pack: Package? = null): Advice = when {
        s.advice != Advice.NONE && s.advice != Advice.HANDWRITTEN -> s.advice
        label.expiry != null && label.name != null -> Advice.NONE
        pack?.container == Phrases.BOTTLE || label.form.orEmpty().let { f -> listOf("syrup", "suspension", "drops", "lotion", "सिरप").any { it in f } } -> Advice.TURN_BOTTLE
        else -> Advice.NONE
    }

    /** Gemma may supply a name or a form the patterns missed, if it is letter for letter in the OCR text and has no number. */
    private suspend fun fill(label: MedicineLabel, page: OcrPage): MedicineLabel {
        if (!describer.isGemmaReady || label.nameUnclear || (label.name != null && label.form != null)) return label
        val (name, form) = runCatching { describer.fillMedicine(page.text) }.getOrNull() ?: return label
        fun ok(v: String?) = v?.trim()?.takeIf { it.count(Char::isLetter) >= 4 && it.length <= 40 && it.none(Char::isDigit) && SpokenGuard.literal(it, page.text) && SpokenGuard.allows(it, page.text) }
        return label.copy(name = label.name ?: ok(name), form = label.form ?: ok(form)?.lowercase()?.takeIf { LabelWords.FORM.matches(it) })
    }

    private fun publish(trigger: String, s: Scanned, u: Utterance?, checks: List<DoseCheck>) {
        _report.value = ReadingReport(trigger, s.kind, s.photo, s.asked, s.highResMs, s.ocrMs, s.page, s.advice, checks, u?.text)
    }

    companion object {
        private const val TAG = "Reader"
        /** "Read all" means the photo just taken, not one from earlier. */
        private const val LAST_PAGE_TTL_MS = 120_000L
    }
}
