package com.smartglasses.app.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Log
import com.google.gson.JsonParser
import com.smartglasses.app.audio.Wav
import com.smartglasses.app.lang.Lang
import com.smartglasses.app.lang.OutputLanguage
import com.smartglasses.app.lang.Phrases
import com.smartglasses.app.metrics.InteractionTimeline
import com.smartglasses.app.settings.AnswerLength
import com.smartglasses.app.settings.SttEngine
import com.smartglasses.app.voice.AndroidOnDeviceStt
import com.smartglasses.app.metrics.Stage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

sealed interface ModelState {
    /** No verified model file yet (see ModelStore). ML Kit labels are used meanwhile. */
    data class NoModel(val reason: String) : ModelState
    data object Loading : ModelState
    data class Ready(val engine: String, val loadMs: Long) : ModelState
    /** A model file is present but Gemma couldn't start on this phone; ML Kit labels are used instead. */
    data class Fallback(val reason: String) : ModelState
}

/** What the model saw. The spoken sentence (with distance) is composed by the caller. */
data class Description(
    val objectPhrase: String,
    val engine: String,
    val modelMs: Long,
    /** The language it really is in: English if the model couldn't do the wanted one. */
    val lang: Lang,
)

/**
 * Turns a photo (+ optional distance) into the sentence the glasses speak.
 * Lives for the whole process so the model is loaded once, not per Activity.
 * Follows [store]: loads Gemma when a verified model appears, unloads it when deleted.
 */
class SceneDescriber(
    context: Context,
    private val scope: CoroutineScope,
    private val store: ModelStore,
    /** ML Kit's language code for a text, null if unsure. Checks that Gemma answered in the language it was asked for. */
    private val detectLanguage: suspend (String) -> String?,
) {

    private val gemma = GemmaVision(context.cacheDir)
    private val mlkit = MlKitVision()

    private val _state = MutableStateFlow<ModelState>(ModelState.NoModel("Checking for the AI model…"))
    val state: StateFlow<ModelState> = _state.asStateFlow()

    private var watchJob: Job? = null
    private var loadedPath: String? = null

    /** Idempotent: checks storage for the model and starts following its status. */
    fun prepare() {
        if (watchJob?.isActive == true) return
        watchJob = scope.launch { store.status.collectLatest(::onStoreStatus) }
        scope.launch { store.refresh() }
    }

    private suspend fun onStoreStatus(s: ModelStatus) {
        when (s) {
            is ModelStatus.Ready -> if (loadedPath != s.path || _state.value !is ModelState.Ready) load(s.path)
            is ModelStatus.Missing -> { unload(); _state.value = ModelState.NoModel(s.message ?: "No AI model on this phone yet.") }
            is ModelStatus.Corrupt -> { unload(); _state.value = ModelState.NoModel(s.reason) }
            is ModelStatus.Importing, is ModelStatus.Verifying ->
                if (_state.value !is ModelState.Ready) _state.value = ModelState.NoModel("Preparing the AI model…")
        }
    }

    /** When the current Gemma load started (for "I'm still starting up, about N seconds"). */
    @Volatile var loadingSinceMs: Long = 0L
        private set

    private suspend fun load(path: String) {
        unload()
        loadingSinceMs = SystemClock.elapsedRealtime()
        _state.value = ModelState.Loading
        try {
            val t0 = SystemClock.elapsedRealtime()
            withTimeout(LOAD_TIMEOUT_MS) { gemma.load(java.io.File(path)) }
            val ms = SystemClock.elapsedRealtime() - t0
            loadedPath = path
            Log.d(TAG, "Gemma loaded on ${gemma.backendName} in $ms ms")
            _state.value = ModelState.Ready(gemma.backendName, ms)
            warmUp()
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.e(TAG, "Gemma load failed", t)
            _state.value = ModelState.Fallback(t.message ?: t::class.simpleName ?: "unknown error")
        }
    }

    /**
     * The first answer after loading was 2.5x slower than the second in the first
     * hardware test (8.2 s vs 3.3 s), which looks like one-time GPU/kernel warm-up.
     * Run one tiny throwaway inference now, so the user's first question doesn't pay it.
     * Real requests queue behind it on Gemma's single thread.
     */
    private fun warmUp() {
        scope.launch {
            try {
                val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.GRAY) }
                val jpeg = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
                val t0 = SystemClock.elapsedRealtime()
                gemma.describe(jpeg, null)
                Log.d(TAG, "Gemma warm-up inference took ${SystemClock.elapsedRealtime() - t0} ms")
            } catch (e: Exception) {
                Log.w(TAG, "warm-up failed (not fatal)", e)
            }
        }
    }

    private suspend fun unload() {
        if (loadedPath != null) { gemma.close(); loadedPath = null }
    }

    /** Tries loading Gemma again after a Fallback. */
    fun retry() {
        scope.launch { store.readyPath()?.let { load(it) } ?: store.refresh() }
    }

    val isGemmaReady: Boolean get() = _state.value is ModelState.Ready
    val gemmaHearsAudio: Boolean get() = isGemmaReady && gemma.audioSupported

    data class QuestionResult(
        val answer: AiAnswer?,      // null: the model's reply couldn't be parsed, even after a retry
        val transcript: String,     // what was heard ("" = nothing recognised)
        val engine: String,
        val stt: String,            // which recogniser produced the transcript
        val lang: Lang,             // language of the answer (English if the model couldn't do the wanted one)
        /** Set if the answer had to be redone in English: the rejected reply. */
        val rejected: String?,
        val modelMs: Long,
        val attempts: Int,
        val raw: String,
    )

    private fun smallJpeg(jpeg: ByteArray): ByteArray =
        ByteArrayOutputStream().also { decodeDownscaled(jpeg, MAX_EDGE_PX).compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()

    /**
     * Question mode. The question is audio (16 kHz PCM, Gemma hears it directly) or text.
     * The caller decides beforehand what never gets here: reading, medicine and dose questions.
     * [lang] is the language to answer in; a reply that isn't is redone in English.
     */
    suspend fun ask(
        jpeg: ByteArray,
        audio16k: ShortArray?,
        questionText: String?,
        ocrHint: String,
        length: AnswerLength,
        lang: Lang,
        timeline: InteractionTimeline? = null,
    ): QuestionResult = withContext(Dispatchers.Default) {
        check(isGemmaReady) { "The AI model isn't ready" }
        val small = smallJpeg(jpeg)
        val wav = if (questionText == null) Wav.write(requireNotNull(audio16k) { "no question" }, 16000) else null
        check(wav == null || gemma.audioSupported) { "No speech recogniser available on this phone" }
        val modelStart = SystemClock.elapsedRealtime()
        var raw = ""
        var parsed: AiAnswer? = null
        var attempts = 0
        var tryLang = lang
        var rejected: String? = null
        while (parsed == null && attempts < 2) {  // the JSON contract: retry once on a parse failure
            attempts++
            raw = withTimeout(INFERENCE_TIMEOUT_MS) {
                gemma.ask(small, wav, questionText, ocrHint, length, tryLang) { timeline?.mark(Stage.FIRST_MODEL_OUTPUT) }
            }
            parsed = AiAnswer.parse(raw)
            if (parsed == null) Log.w(TAG, "unparseable answer (attempt $attempts): $raw")
            if (tryLang != Lang.EN && (parsed == null || !OutputLanguage.ok(parsed.answer, tryLang, detectLanguage(parsed.answer)))) {
                Log.w(TAG, "answer not usable in ${tryLang.english}, redoing it in English: $raw")
                rejected = raw
                parsed = null
                tryLang = Lang.EN
                attempts = 0  // English gets its own two attempts
            }
        }
        timeline?.mark(Stage.ANSWER_COMPLETE)
        if (wav != null) timeline?.mark(Stage.TRANSCRIPT_READY)  // Gemma heard it as part of answering
        QuestionResult(parsed, questionText ?: parsed?.heard.orEmpty(), "Gemma 4 E2B (${gemma.backendName})",
            if (wav != null) "Gemma audio" else "text", tryLang, rejected, SystemClock.elapsedRealtime() - modelStart, attempts, raw)
    }

    /**
     * Only the words, no photo (the yes / no of a critical prompt). Same recogniser choice as a
     * hold-to-talk question ([ask]). Returns "" if nothing was recognised.
     */
    suspend fun transcribe(audio16k: ShortArray, sttPref: SttEngine, androidStt: AndroidOnDeviceStt, lang: Lang): String =
        withContext(Dispatchers.Default) {
            if ((sttPref == SttEngine.GEMMA_AUDIO && gemmaHearsAudio) || !androidStt.available) {
                check(gemmaHearsAudio) { "No speech recogniser available on this phone" }
                transcribeWithGemma(audio16k)
            } else androidStt.transcribe(audio16k, lang)
        }

    /** Gemma as a plain transcriber (also the STT spike). */
    suspend fun transcribeWithGemma(audio16k: ShortArray): String = gemma.transcribe(Wav.write(audio16k, 16000))

    /** False only while Gemma is loading; otherwise Gemma or the ML Kit fallback can answer. */
    val canDescribe: Boolean
        get() = _state.value !is ModelState.Loading

    /** Tap mode. [ocrHint]: largest print first. A phrase that isn't in [lang] is redone in English. */
    suspend fun describe(jpeg: ByteArray, ocrHint: String, lang: Lang, timeline: InteractionTimeline? = null): Description = withContext(Dispatchers.Default) {
        check(canDescribe) { "Model is not ready yet" }
        val start = SystemClock.elapsedRealtime()
        var spokenIn = Lang.EN
        val engine: String
        val phrase: String
        if (_state.value is ModelState.Ready) {
            engine = "Gemma 4 E2B (${gemma.backendName})"
            val small = smallJpeg(jpeg)
            suspend fun run(l: Lang) = withTimeout(INFERENCE_TIMEOUT_MS) { gemma.describe(small, ocrHint, l) { timeline?.mark(Stage.FIRST_MODEL_OUTPUT) } }
            var raw = run(lang)
            if (lang != Lang.EN) {
                if (OutputLanguage.ok(raw, lang, detectLanguage(raw))) spokenIn = lang else {
                    Log.w(TAG, "description not usable in ${lang.english}, redoing it in English: $raw")
                    timeline?.put("lang_fallback", "${lang.code}: $raw")
                    raw = run(Lang.EN)
                }
            }
            phrase = cleanPhrase(raw)
        } else {
            engine = "ML Kit labels (fallback)"
            phrase = fallbackPhrase(mlkit.topLabel(decodeDownscaled(jpeg, MAX_EDGE_PX)), ocrHint)
        }
        timeline?.mark(Stage.FIRST_MODEL_OUTPUT)  // ML Kit fallback has no streaming: first output = done
        timeline?.mark(Stage.ANSWER_COMPLETE)
        timeline?.put("engine", engine)
        Description(phrase, engine, SystemClock.elapsedRealtime() - start, spokenIn)
            .also { Log.d(TAG, "Described in ${it.modelMs} ms: ${it.objectPhrase}") }
    }

    /** Colour and kind of a medicine package, in English. Only words from a fixed list are used from it (reading/Package). */
    suspend fun describePackage(jpeg: ByteArray): String = withContext(Dispatchers.Default) {
        withTimeout(PACKAGE_TIMEOUT_MS) { gemma.describePackage(smallJpeg(jpeg)) }
    }

    /** (name, form) the model finds in the OCR text; the caller only accepts what is literally in it. */
    suspend fun fillMedicine(ocrText: String): Pair<String?, String?>? = withContext(Dispatchers.Default) {
        val raw = withTimeout(PACKAGE_TIMEOUT_MS) { gemma.fillMedicine(ocrText) }
        val o = runCatching { JsonParser.parseString(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1)).asJsonObject }.getOrNull() ?: return@withContext null
        fun s(k: String) = o.get(k)?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.ifEmpty { null }
        s("name") to s("form")
    }

    companion object {
        private const val TAG = "SceneDescriber"
        private const val MAX_EDGE_PX = 512
        private const val LOAD_TIMEOUT_MS = 120_000L
        private const val INFERENCE_TIMEOUT_MS = 30_000L
        private const val PACKAGE_TIMEOUT_MS = 15_000L

        /** Strips quotes, trailing punctuation and chatty prefixes from the model reply. */
        fun cleanPhrase(raw: String): String {
            var s = raw.trim().lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: ""
            s = s.removePrefix("Answer:").trim()
            s = s.trim('"', '\'', '“', '”', '*', ' ').trimEnd('.', '!', ',')
            if (s.isEmpty()) return Phrases.SOMETHING(Lang.EN)
            return s.replaceFirstChar { it.lowercase() }
        }

        fun fallbackPhrase(label: String?, ocr: String): String {
            val what = label?.lowercase()?.let { if (it.first() in "aeiou") "an $it" else "a $it" } ?: "an object"
            val text = ocr.split(' ').filter { it.length > 1 }.take(3).joinToString(" ")
            return if (text.isNotEmpty()) "$what with $text written on it" else what
        }

        fun decodeDownscaled(jpeg: ByteArray, maxEdge: Int): Bitmap {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxEdge) sample *= 2
            val decoded = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inSampleSize = sample })
                ?: error("Could not decode image")
            val scale = maxEdge.toFloat() / maxOf(decoded.width, decoded.height)
            if (scale >= 1f) return decoded
            return Bitmap.createScaledBitmap(decoded, (decoded.width * scale).roundToInt(), (decoded.height * scale).roundToInt(), true)
        }
    }
}
