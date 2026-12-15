package com.smartglasses.app.assistant

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import com.smartglasses.app.ai.AnswerComposer
import com.smartglasses.app.ai.ComposeSettings
import com.smartglasses.app.ai.ModelState
import com.smartglasses.app.ai.PhotoRotation
import com.smartglasses.app.ai.SceneDescriber
import com.smartglasses.app.lang.Lang
import com.smartglasses.app.lang.Languages
import com.smartglasses.app.lang.Phrase
import com.smartglasses.app.lang.Phrases
import com.smartglasses.app.lang.Utterance
import com.smartglasses.app.reading.IntentMatcher
import com.smartglasses.app.reading.OcrEngine
import com.smartglasses.app.reading.ReadIntent
import com.smartglasses.app.reading.Reader
import com.smartglasses.app.reading.Reading
import com.smartglasses.app.reading.SpokenGuard
import com.smartglasses.app.reading.TextClassifier
import com.smartglasses.app.ble.CaptureEvent
import com.smartglasses.app.ble.Frames
import com.smartglasses.app.ble.GlassesEvent
import com.smartglasses.app.ble.GlassesLink
import com.smartglasses.app.ble.LinkState
import com.smartglasses.app.ble.TofReading
import com.smartglasses.app.metrics.InteractionTimeline
import com.smartglasses.app.metrics.LatencyLog
import com.smartglasses.app.metrics.Stage
import com.smartglasses.app.settings.AppSettings
import com.smartglasses.app.settings.SttEngine
import com.smartglasses.app.speech.SpeechOutput
import com.smartglasses.app.voice.AndroidOnDeviceStt
import com.smartglasses.app.voice.AudioCheck
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.UUID

enum class Source { GLASSES, GALLERY }
enum class Mode { TAP, QUESTION }

/** Per-stage times for one run, in ms. Stages that don't apply are null. */
data class RunTiming(
    val transferMs: Long?,      // BLE image transfer (glasses only)
    val ocrMs: Long,
    val modelMs: Long,
    val speechStartMs: Long?,   // until audio actually started; null if speech failed
    val totalMs: Long,          // photo arriving (or picked) -> audio starting
)

sealed interface AssistantRun {
    data object Idle : AssistantRun
    /** Recording a question with the phone's mic. */
    data class Listening(val level: Float) : AssistantRun
    data class Receiving(val receivedBytes: Int, val totalBytes: Int) : AssistantRun
    data class Describing(val source: Source, val preview: Bitmap, val question: Boolean) : AssistantRun
    data class Done(
        val source: Source,
        val mode: Mode,
        val preview: Bitmap,
        val question: String?,    // what was heard (question mode)
        val sentence: String,     // what was spoken
        val tof: TofReading?,     // null = no distance sensor behind this photo (gallery)
        val engine: String,
        val ocrText: String,
        val timing: RunTiming,
        val spokenOn: String,
        val speechError: String?,
    ) : AssistantRun
    data class Error(val source: Source?, val preview: Bitmap?, val message: String, val canRetry: Boolean) : AssistantRun
}

/** Everything about one finished interaction, for History (M7). */
data class InteractionRecord(
    val timeline: InteractionTimeline,
    val mode: Mode,
    val source: Source,
    val questionVia: String?,  // "glasses mic" | "phone mic" | null
    val heard: String?,
    val sentence: String?,
    val modelRaw: String?,
    val tof: TofReading?,
    val engine: String?,
    val stt: String?,
    val ocrText: String?,
    val jpeg: ByteArray?,
    val error: String?,
    /** Set when print was read out instead of the scene being described. */
    val reading: Reading? = null,
)

/**
 * The one pipeline every photo goes through: from the glasses (tap or hold-to-talk
 * question), from the gallery, or with a question asked on the phone's mic.
 * photo (+ question) -> SceneDescriber -> AnswerComposer (+ distance) -> SpeechOutput, or, for
 * labels, prescriptions and pages of print, photo -> Reader -> SpeechOutput.
 * Process-scoped, so a run in flight survives rotation and backgrounding.
 * Every failure is also SPOKEN, because the wearer may not see the screen.
 */
class AssistantSession(
    private val scope: CoroutineScope,
    private val link: GlassesLink,
    private val describer: SceneDescriber,
    private val speech: SpeechOutput,
    private val latencyLog: LatencyLog,
    private val settings: AppSettings,
    private val androidStt: AndroidOnDeviceStt,
    private val ocr: OcrEngine,
    private val reader: Reader,
    private val languages: Languages,
    private val languageMenu: LanguageMenu,
) {
    private val _run = MutableStateFlow<AssistantRun>(AssistantRun.Idle)
    val run: StateFlow<AssistantRun> = _run.asStateFlow()

    private val _completed = MutableSharedFlow<InteractionRecord>(extraBufferCapacity = 16)
    val completed: SharedFlow<InteractionRecord> = _completed.asSharedFlow()

    private var job: Job? = null
    private var lastInput: Input? = null
    private var arriving: InteractionTimeline? = null
    /** Most recent photo from any source, for phone-mic questions without glasses. */
    @Volatile private var lastPhoto: ByteArray? = null

    /** Hold-to-talk audio from the glasses (M6), waiting for its photo. */
    private var glassesQuestion: CompletableDeferred<ShortArray?>? = null
    /** Phone-mic question waiting for the photo it asked the glasses for. */
    private var phoneQuestion: Pair<ShortArray, Long>? = null

    /** The high-res photo the running interaction is waiting for. */
    @Volatile private var highRes: CompletableDeferred<ByteArray?>? = null

    private class Question(val audio: ShortArray?, val text: String?, val via: String)

    private class Input(
        val jpeg: ByteArray,
        val source: Source,
        val imageId: Int?,
        val v1Tof: TofReading?,
        val transferMs: Long?,
        val question: Question?,
    )

    private fun newTimeline(source: Source, mode: String) = InteractionTimeline(
        id = UUID.randomUUID().toString().take(8),
        mode = mode,
        source = if (source == Source.GLASSES) "glasses" else "gallery",
        clock = SystemClock::elapsedRealtime,
    )

    private fun composeSettings(lang: Lang) = ComposeSettings(
        units = settings.units.value,
        region = settings.distanceRegion.value,
        tofOffsetMm = settings.tofOffsetMm.value,
        tofScale = settings.tofScale.value,
        length = settings.answerLength.value,
        lang = lang,
    )

    /** Board-side moments (button, recording, capture) seen before the photo header creates the timeline. */
    private val boardMarks = java.util.concurrent.ConcurrentHashMap<Stage, Long>()

    fun start() {
        scope.launch { link.captures.collect(::onCapture) }
        scope.launch {
            link.events.collect { e ->
                val now = SystemClock.elapsedRealtime()
                when (e) {
                    is GlassesEvent.ButtonDown -> {
                        boardMarks.clear(); boardMarks[Stage.BUTTON_DOWN] = now
                        // Barge-in: the glasses already stopped their speaker; stop any phone speech and the old run.
                        job?.cancel()
                        speech.stopPhone()
                    }
                    // A spoken yes takes its photo without a button: don't count from an older press.
                    is GlassesEvent.ProxAlert -> when (e.phase) {
                        Frames.PROX_ALERT_PROMPT -> boardMarks.clear()
                        // The new photo replaces the answer that was waiting for the prompt to end.
                        Frames.PROX_ALERT_SHOW -> job?.cancel()
                    }
                    is GlassesEvent.RecordStart -> if (e.stream == Frames.STREAM_QUESTION) boardMarks.putIfAbsent(Stage.RECORD_START, now)
                    is GlassesEvent.ButtonUp -> boardMarks.putIfAbsent(Stage.BUTTON_UP, now)
                    // Busy or no camera: go on with the normal photo instead of waiting.
                    is GlassesEvent.Error -> if (e.code == Frames.ERR_BUSY || e.code == Frames.ERR_CAMERA) highRes?.complete(null)
                    is GlassesEvent.PhotoCaptured -> if (e.mode != Frames.MODE_HIRES) boardMarks.putIfAbsent(Stage.PHOTO_CAPTURED, now)
                    else -> Unit
                }
            }
        }
    }

    // ---------------- inputs ----------------

    /**
     * One high-res photo for the interaction that is running (firmware 0.8.0+). Null if it couldn't
     * be taken: the caller goes on with the normal photo.
     */
    private suspend fun takeHighRes(): ByteArray? {
        val wait = CompletableDeferred<ByteArray?>()
        highRes = wait
        return try {
            if (!link.sendCommand(Frames.cmd(Frames.CMD_CAPTURE_HIRES))) return null
            withTimeoutOrNull(HIGH_RES_TIMEOUT_MS) { wait.await() }.also { if (it == null) link.log("No high-res photo; using the normal one") }
        } finally {
            highRes = null
        }
    }

    private fun onHighRes(e: CaptureEvent) {
        when (e) {
            is CaptureEvent.Completed -> {
                link.log("High-res photo: ${e.width}x${e.height}, ${e.jpeg.size} bytes, transfer ${e.transferMs} ms")
                highRes?.complete(PhotoRotation.rotateJpeg(e.jpeg, settings.cameraRotation.value.degrees))
            }
            is CaptureEvent.Failed -> highRes?.complete(null)
            else -> Unit
        }
    }

    private fun onCapture(e: CaptureEvent) {
        // Part of a running reading, not a new interaction. A late one (nobody waits any more) is dropped.
        if ((e is CaptureEvent.Started && e.hires) || (e is CaptureEvent.Completed && e.hires) || (e is CaptureEvent.Failed && e.hires)) return onHighRes(e)
        when (e) {
            is CaptureEvent.Started -> {
                if (e.resend) return  // same interaction, photo coming again
                job?.cancel()  // a new photo supersedes whatever was running
                // SHOW (said yes, or a tap) from a critical proximity prompt is described exactly like a tap; the
                // mode marks it so ProximityMonitor can put the description on the alert card.
                arriving = newTimeline(Source.GLASSES, when { e.question -> "question"; e.proximity -> MODE_PROXIMITY_SHOW; else -> "tap" }).apply {
                    boardMarks.forEach { (stage, at) -> mark(stage, at) }
                    boardMarks.clear()
                    mark(Stage.IMAGE_HEADER)
                    put("image_bytes", e.totalBytes)
                }
                _run.value = AssistantRun.Receiving(0, e.totalBytes)
            }
            is CaptureEvent.Progress -> (_run.value as? AssistantRun.Receiving)?.let {
                _run.value = it.copy(receivedBytes = e.receivedBytes, totalBytes = e.totalBytes)
            }
            is CaptureEvent.Completed -> {
                val t = arriving ?: newTimeline(Source.GLASSES, when { e.question -> "question"; e.proximity -> MODE_PROXIMITY_SHOW; else -> "tap" })
                arriving = null
                t.mark(Stage.IMAGE_RECEIVED)
                t.put("transfer_kbps", "%.1f".format(Locale.US, e.jpeg.size / 1.024 / e.transferMs.coerceAtLeast(1)))
                // The camera is mounted on its side: make the photo upright before anything looks at it.
                val upright = e.copy(jpeg = PhotoRotation.rotateJpeg(e.jpeg, settings.cameraRotation.value.degrees))
                lastPhoto = upright.jpeg
                onGlassesPhoto(upright, t)
            }
            is CaptureEvent.Failed -> {
                arriving?.let { finish(it, Mode.TAP, Source.GLASSES, error = e.reason, outcome = "transfer_failed") }
                arriving = null
                fail(Source.GLASSES, null, "The photo from the glasses didn't arrive complete (${e.reason}).",
                    spoken = Phrases.NO_PHOTO, canRetry = false)
            }
        }
    }

    private fun onGlassesPhoto(e: CaptureEvent.Completed, t: InteractionTimeline) {
        val pendingPhone = phoneQuestion?.takeIf { SystemClock.elapsedRealtime() - it.second < PHONE_QUESTION_TTL_MS }
        when {
            e.question -> scope.launch {
                // Hold-to-talk: the audio ended (RECORD_STOP) before the photo was taken.
                val audio = withTimeoutOrNull(QUESTION_AUDIO_WAIT_MS) { glassesQuestion?.await() }
                glassesQuestion = null
                process(Input(e.jpeg, Source.GLASSES, e.imageId, e.v1Tof, e.transferMs, Question(audio, null, "glasses mic")), t)
            }
            pendingPhone != null -> {
                phoneQuestion = null
                t.put("question", "(phone mic)")
                process(Input(e.jpeg, Source.GLASSES, e.imageId, e.v1Tof, e.transferMs, Question(pendingPhone.first, null, "phone mic")), t)
            }
            else -> process(Input(e.jpeg, Source.GLASSES, e.imageId, e.v1Tof, e.transferMs, null), t)
        }
    }

    /** "Try with a photo": same pipeline, no distance sensor behind it. */
    fun describeGalleryPhoto(jpeg: ByteArray) {
        lastPhoto = jpeg
        process(Input(jpeg, Source.GALLERY, null, null, null, null))
    }

    fun galleryPhotoUnreadable() {
        _run.value = AssistantRun.Error(Source.GALLERY, null, "Couldn't open that photo.", canRetry = false)
    }

    /** Home → "Describe what's ahead": asks the glasses for a photo, same as a tap. */
    fun describeNow() {
        scope.launch {
            if (!link.isV2 || link.state.value !is LinkState.Connected) {
                fail(null, null, "The glasses aren't connected.", spoken = Phrases.NOT_CONNECTED, canRetry = false)
                return@launch
            }
            link.sendCommand(Frames.cmdU8(Frames.CMD_CAPTURE, Frames.MODE_PHONE))
        }
    }

    /** Called by the glasses-question collector (M6) when a hold-to-talk recording starts. */
    fun glassesQuestionStarted() {
        job?.cancel()
        glassesQuestion = CompletableDeferred()
    }

    /** The hold-to-talk recording finished (null = it failed). */
    fun glassesQuestionAudio(pcm: ShortArray?) {
        pcm?.let { arriving?.mark(Stage.AUDIO_RECEIVED) ?: boardMarks.putIfAbsent(Stage.AUDIO_RECEIVED, SystemClock.elapsedRealtime()) }
        (glassesQuestion ?: CompletableDeferred<ShortArray?>().also { glassesQuestion = it }).complete(pcm)
    }

    fun setListening(level: Float) { _run.value = AssistantRun.Listening(level) }

    /**
     * "Ask with phone mic": the question was recorded on the phone. If the glasses
     * are connected they take a fresh photo (like releasing the button); otherwise the
     * latest photo (e.g. from the gallery) is used.
     */
    fun askWithPhoneMic(pcm: ShortArray) {
        scope.launch {
            if (!AudioCheck.isSpeechLikely(pcm)) {
                fail(null, null, "No speech was recorded.", spoken = Phrases.DIDNT_CATCH, canRetry = false)
                return@launch
            }
            val glassesUp = link.isV2 && link.state.value is LinkState.Connected
            if (glassesUp) {
                phoneQuestion = pcm to SystemClock.elapsedRealtime()
                if (!link.sendCommand(Frames.cmdU8(Frames.CMD_CAPTURE, Frames.MODE_PHONE))) {
                    phoneQuestion = null
                    useLastPhoto(pcm)
                }
            } else {
                useLastPhoto(pcm)
            }
        }
    }

    private suspend fun useLastPhoto(pcm: ShortArray) {
        val photo = lastPhoto
        if (photo == null) {
            fail(null, null, "There's no photo to ask about: connect the glasses, or pick a photo first.",
                spoken = Phrases.NO_PHOTO_AT_ALL, canRetry = false)
            return
        }
        process(Input(photo, Source.GALLERY, null, null, null, Question(pcm, null, "phone mic")))
    }

    /** Typed question (Diagnostics / accessibility fallback). */
    fun askText(text: String) {
        val photo = lastPhoto ?: return
        process(Input(photo, Source.GALLERY, null, null, null, Question(null, text, "typed")))
    }

    fun retry() { lastInput?.let { process(it) } }

    fun stopSpeech() { scope.launch { speech.stop() } }

    fun replay() { scope.launch { speech.replay() } }

    // ---------------- the pipeline ----------------

    private fun fail(source: Source?, preview: Bitmap?, message: String, spoken: Phrase, canRetry: Boolean, vararg args: Any) {
        _run.value = AssistantRun.Error(source, preview, message, canRetry)
        scope.launch { speech.say(Utterance(spoken(languages.voice, *args), languages.voice)) }
    }

    private fun secondsToLoad(): Long {
        val elapsed = (SystemClock.elapsedRealtime() - describer.loadingSinceMs) / 1000
        return (TYPICAL_LOAD_S - elapsed).coerceAtLeast(5) / 5 * 5
    }

    private fun finish(
        t: InteractionTimeline, mode: Mode, source: Source, outcome: String,
        error: String? = null, sentence: String? = null, heard: String? = null, via: String? = null,
        raw: String? = null, tof: TofReading? = null, engine: String? = null, stt: String? = null,
        ocr: String? = null, jpeg: ByteArray? = null, reading: Reading? = null,
    ) {
        t.outcome = outcome
        t.put("error", error)
        t.put("question", heard)
        t.put("answer", sentence)
        latencyLog.append(t)
        _completed.tryEmit(InteractionRecord(t, mode, source, via, heard, sentence, raw, tof, engine, stt, ocr, jpeg, error, reading))
    }

    private fun process(input: Input, timeline: InteractionTimeline? = null) {
        lastInput = input
        val fresh = timeline != null  // not a retry of an older photo
        job?.cancel()
        val processStart = SystemClock.elapsedRealtime()
        val mode = if (input.question != null) Mode.QUESTION else Mode.TAP
        val t = timeline ?: newTimeline(input.source, if (input.question?.via == "phone mic") "phone_question"
            else if (mode == Mode.QUESTION) "question" else "tap").apply { mark(Stage.IMAGE_RECEIVED, processStart) }
        input.question?.audio?.let { t.mark(Stage.AUDIO_RECEIVED, processStart) }
        job = scope.launch {
            val preview = withContext(Dispatchers.Default) { SceneDescriber.decodeDownscaled(input.jpeg, PREVIEW_PX) }
            val q = input.question
            if (q?.audio != null && !AudioCheck.isSpeechLikely(q.audio)) {
                fail(input.source, preview, "No speech in the recording.", spoken = Phrases.DIDNT_CATCH, canRetry = false)
                finish(t, mode, input.source, "no_speech", via = q.via)
                return@launch
            }
            _run.value = AssistantRun.Describing(input.source, preview, q != null)

            // v2: the distance arrives as an event after the image: wait in parallel with the model.
            val tofJob = when {
                input.v1Tof != null -> null
                input.imageId != null -> async { link.awaitTof(input.imageId, TOF_WAIT_MS).also { t.mark(Stage.TOF_RECEIVED) } }
                else -> null
            }
            suspend fun tofOrMissing() = if (input.source == Source.GLASSES) input.v1Tof ?: tofJob?.await() ?: TofReading.MISSING else null

            /** Says why the model can't be used now, if so. Reading print works without it. */
            fun modelMissing(): Boolean {
                val loading = describer.state.value is ModelState.Loading
                if (!loading && (q == null || describer.isGemmaReady)) return false
                if (loading) secondsToLoad().let { s -> fail(input.source, preview, "The AI model is still starting up, about $s seconds.", Phrases.STARTING_UP, true, s) }
                else fail(input.source, preview, "Questions need the AI model (Settings).", Phrases.NO_MODEL, canRetry = true)
                finish(t, mode, input.source, "model_not_ready", error = "model not ready", via = q?.via)
                return true
            }

            var heard: String? = null
            var raw: String? = null
            var stt: String? = null
            var reading: Reading? = null
            val sentence: Utterance
            val engine: String
            val ocrMs: Long
            val modelMs: Long
            val ocrText: String
            try {
                if (q == null) {
                    // The photo for a critical prompt is always described, never read.
                    val tap = if (settings.readingSummary.value && t.mode != MODE_PROXIMITY_SHOW) reader.tap(input.jpeg, highResSource(input, fresh)) else null
                    reading = tap?.reading
                    if (reading != null) {
                        t.mark(Stage.OCR_DONE)
                        sentence = reading.utterance
                        engine = READER; ocrMs = reading.ocrMs; modelMs = 0; ocrText = reading.fullText
                    } else {
                        if (modelMissing()) return@launch
                        val scan = if (tap == null) ocr.scan(input.jpeg) else null
                        t.mark(Stage.OCR_DONE)
                        ocrText = tap?.hint ?: scan!!.hint
                        ocrMs = tap?.ocrMs ?: scan!!.ms
                        val d = describer.describe(input.jpeg, ocrText, languages.answers, t)
                        sentence = modelSays(AnswerComposer.composeDescribe(d.objectPhrase, tofOrMissing(), composeSettings(d.lang)), d.lang, t)
                        engine = d.engine; modelMs = d.modelMs
                    }
                } else {
                    val a = answerQuestion(input, q, t)
                    heard = a.heard; stt = a.stt; raw = a.model?.raw
                    when {
                        a.intent == ReadIntent.CHANGE_LANGUAGE -> {
                            finish(t, mode, input.source, "language_menu", heard = heard, via = q.via, stt = stt, jpeg = input.jpeg)
                            _run.value = AssistantRun.Idle
                            if (link.caps.value?.hasMenu == true) languageMenu.start(firstTime = false)
                            else fail(null, null, "Changing the language by voice needs connected glasses with firmware 0.8.0. Use Settings in the app.", Phrases.LANGUAGE_IN_APP, canRetry = false)
                            return@launch
                        }
                        a.intent != ReadIntent.NONE -> {
                            reading = reader.answer(a.intent, input.jpeg, a.scan, highResSource(input, fresh))
                            sentence = reading.utterance
                            engine = READER; ocrMs = reading.ocrMs; modelMs = 0; ocrText = reading.fullText
                        }
                        a.model == null && heard.isNullOrBlank() -> {
                            if (modelMissing()) return@launch
                            fail(input.source, preview, "Nothing was recognised in the question.", spoken = Phrases.DIDNT_CATCH, canRetry = true)
                            finish(t, mode, input.source, "no_transcript", via = q.via, stt = stt)
                            return@launch
                        }
                        a.model == null -> {
                            if (!modelMissing()) error("the model gave no answer")
                            return@launch
                        }
                        a.model.answer == null -> {
                            fail(input.source, preview, "The model's answer couldn't be understood (twice).", spoken = Phrases.COULDNT_WORK_OUT, canRetry = true)
                            finish(t, mode, input.source, "unparseable", via = q.via, raw = raw, heard = heard, stt = stt)
                            return@launch
                        }
                        else -> {
                            val r = a.model
                            r.rejected?.let { t.put("lang_fallback", it); link.log("Answer wasn't usable in ${languages.answers.english}; redone in English: $it") }
                            sentence = modelSays(AnswerComposer.composeAnswer(a.model.answer, tofOrMissing(), composeSettings(r.lang)), r.lang, t)
                            engine = r.engine; modelMs = r.modelMs; ocrMs = a.scan?.ms ?: 0; ocrText = a.scan?.hint.orEmpty()
                        }
                    }
                }
            } catch (e: TimeoutCancellationException) {
                fail(input.source, preview, "The model took too long (over 30 s).", spoken = Phrases.TOOK_TOO_LONG, canRetry = true)
                finish(t, mode, input.source, "model_timeout")
                return@launch
            } catch (e: CancellationException) {
                finish(t, mode, input.source, "superseded")
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "pipeline failed", e)
                fail(input.source, preview, e.message ?: "Something went wrong", spoken = Phrases.WENT_WRONG, canRetry = true)
                finish(t, mode, input.source, "error", error = e.message)
                return@launch
            }

            val tof = input.v1Tof ?: tofJob?.takeIf { it.isCompleted }?.await()
            tof?.let {
                t.put("distance_mm", it.medianMm)
                t.put("tof_flags", "0x%02x".format(it.flags))
                t.put("tof_samples", "${it.validCount}/${it.sampleCount}")
                t.put("tof_spread_mm", it.spreadMm)
            }
            t.put("engine", engine)
            reading?.let { t.put("read_kind", it.kind.name.lowercase()); t.put("read_photo", it.photo); t.put("read_ocr_ms", it.ocrMs) }

            // The board logs RESULT_TEXT on its serial console (handy when testing without the app screen).
            if (input.source == Source.GLASSES) scope.launch { link.sendResultText(sentence.text.take(RESULT_TEXT_CHARS)) }
            val speechStart = SystemClock.elapsedRealtime()
            val spoken = speech.say(sentence, t)
            val timing = RunTiming(
                transferMs = input.transferMs, ocrMs = ocrMs, modelMs = modelMs,
                speechStartMs = spoken.startedAfterMs,
                totalMs = (input.transferMs ?: 0) + (speechStart + (spoken.startedAfterMs ?: 0) - processStart),
            )
            Log.d(TAG, "${input.source} $mode: transfer=${timing.transferMs} ocr=$ocrMs model=$modelMs speech=${spoken.startedAfterMs} " +
                "total=${timing.totalMs} heard=\"$heard\" :: ${sentence.text}")
            finish(t, mode, input.source, if (spoken.startedAfterMs != null) "ok" else "speech_failed",
                error = spoken.error, sentence = sentence.text, heard = heard, via = q?.via, raw = raw, tof = tof,
                engine = engine, stt = stt, ocr = ocrText, jpeg = input.jpeg, reading = reading)
            _run.value = AssistantRun.Done(input.source, mode, preview, heard, sentence.text, tof, engine, ocrText, timing,
                spoken.where, spoken.error)
        }
    }

    /** The only way from the model to the speaker: no dosing content (SpokenGuard). */
    private fun modelSays(text: String, lang: Lang, t: InteractionTimeline): Utterance =
        SpokenGuard.modelAnswer(text, lang, languages.voice).also {
            if (it.text != text) { t.put("dosing_blocked", true); link.log("The AI's answer contained dosing content and was not spoken") }
        }

    /** Only a photo that has just come from the glasses can be followed by a high-res one of the same thing. */
    private fun highResSource(input: Input, fresh: Boolean): Reader.HighRes? =
        if (fresh && input.source == Source.GLASSES && link.caps.value?.hasHires == true && link.state.value is LinkState.Connected)
            Reader.HighRes(announce = { speech.ask(it, waitTurn = true) }, take = ::takeHighRes)
        else null

    private class Answered(val intent: ReadIntent, val heard: String?, val stt: String?, val model: SceneDescriber.QuestionResult?, val scan: OcrEngine.Scan?)

    /**
     * Gemma and the phone's own recogniser start at the same moment; [QuestionRouter] decides whose
     * result counts. Dose questions are never answered by Gemma, whoever finishes first.
     */
    private suspend fun answerQuestion(input: Input, q: Question, t: InteractionTimeline): Answered = coroutineScope {
        val scan = async { ocr.scan(input.jpeg).also { t.mark(Stage.OCR_DONE) } }
        suspend fun medicineInView() = TextClassifier.isMedicine(scan.await().latinText)

        val phoneHears = q.audio != null && androidStt.available
        val first = async { q.text ?: if (phoneHears) recognise(q.audio!!, languages.recognition) else null }
        /** null = no transcript (no recogniser, or it failed). */
        val intent: Deferred<QuestionRouter.Transcript?> = async {
            val text = first.await()
            t.mark(Stage.TRANSCRIPT_READY)
            val i = IntentMatcher.match(text, medicineInView())
            // English commands always work: a second pass, unless the first one already settled it.
            if (i != ReadIntent.NONE || q.audio == null || !phoneHears || languages.recognition == Lang.EN) return@async text?.let { QuestionRouter.Transcript(i, it) }
            val english = recognise(q.audio, Lang.EN)
            val e = IntentMatcher.match(english, medicineInView())
            if (e != ReadIntent.NONE) QuestionRouter.Transcript(e, english!!) else (text ?: english)?.let { QuestionRouter.Transcript(ReadIntent.NONE, it) }
        }
        val gemmaHears = q.audio != null && describer.gemmaHearsAudio && (settings.sttEngine.value == SttEngine.GEMMA_AUDIO || !phoneHears)
        val stt = when { q.text != null -> "typed"; gemmaHears -> "Gemma audio"; else -> androidStt.name }
        // A failure is kept as a result: it must not take the transcript down with it.
        val gemma: Deferred<Result<SceneDescriber.QuestionResult?>>? = if (!describer.isGemmaReady) null else async {
            try {
                val hint = scan.await().hint
                val length = settings.answerLength.value
                Result.success(
                    if (gemmaHears) describer.ask(input.jpeg, q.audio, null, hint, length, languages.answers, t)
                    else first.await()?.takeIf { it.isNotBlank() }?.let { describer.ask(input.jpeg, null, it, hint, length, languages.answers, t) })
            } catch (e: TimeoutCancellationException) {
                Result.failure(e)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

        val d = QuestionRouter.route(
            transcript = intent, model = gemma,
            reply = { QuestionRouter.Reply(it.transcript, it.answer?.answer.orEmpty()) },
            medicineInView = { medicineInView() }, printed = { scan.await().latinText }, graceMs = TRANSCRIPT_GRACE_MS,
        )
        val s = scan.await()
        intent.cancel(); first.cancel()
        Answered(d.intent, d.heard, if (d.model == null && phoneHears) androidStt.name else stt, d.model, s)
    }

    /** Null if recognition failed (not the same as hearing nothing). */
    private suspend fun recognise(pcm: ShortArray, lang: Lang): String? = try {
        androidStt.transcribe(pcm, lang)
    } catch (e: TimeoutCancellationException) {
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "speech recognition (${lang.locale}) failed", e)
        link.log("Speech recognition (${lang.locale}) failed: ${e.message}")
        null
    }

    companion object {
        private const val READER = "Text reader (ML Kit)"
        /** The board only logs it, so a long read-out isn't sent whole. */
        private const val RESULT_TEXT_CHARS = 150
        /** Timeline / History mode of the photo taken by SHOW (said yes, or a tap) during a critical proximity prompt. */
        const val MODE_PROXIMITY_SHOW = "proximity_show"
        private const val TAG = "AssistantSession"
        private const val PREVIEW_PX = 512
        private const val TOF_WAIT_MS = 4_000L
        private const val QUESTION_AUDIO_WAIT_MS = 1_500L
        private const val PHONE_QUESTION_TTL_MS = 10_000L
        /** Slowest camera fallback plus a large photo over Bluetooth. */
        private const val HIGH_RES_TIMEOUT_MS = 25_000L
        /** How long Gemma's finished answer waits for the transcript, only when a medicine is involved. */
        private const val TRANSCRIPT_GRACE_MS = 4_000L
        private const val TYPICAL_LOAD_S = 30L  // Gemma GPU load measured at 24.6-34 s
    }
}
