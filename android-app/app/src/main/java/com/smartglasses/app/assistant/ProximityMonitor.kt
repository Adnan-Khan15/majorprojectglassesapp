package com.smartglasses.app.assistant

import android.content.Context
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.VibratorManager
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import com.smartglasses.app.ai.AnswerComposer
import com.smartglasses.app.ai.SceneDescriber
import com.smartglasses.app.ble.Frames
import com.smartglasses.app.ble.GlassesLink
import com.smartglasses.app.ble.LinkState
import com.smartglasses.app.ble.TofReading
import com.smartglasses.app.history.HistoryStore
import com.smartglasses.app.lang.Languages
import com.smartglasses.app.lang.Utterance
import com.smartglasses.app.metrics.InteractionTimeline
import com.smartglasses.app.settings.AppSettings
import com.smartglasses.app.settings.SttEngine
import com.smartglasses.app.speech.SpeechOutput
import com.smartglasses.app.voice.AndroidOnDeviceStt
import com.smartglasses.app.voice.AudioCheck
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.UUID

/**
 * Phone side of proximity mode: mirrors the glasses' state, and on a critical alert shows
 * the card, vibrates, announces it to TalkBack, asks the question, recognises the spoken
 * yes / no and adds a History entry.
 * Decisions live in [ProximityTracker]; this only carries out its effects.
 */
class ProximityMonitor(
    private val context: Context,
    private val scope: CoroutineScope,
    private val link: GlassesLink,
    private val session: AssistantSession,
    private val speech: SpeechOutput,
    private val settings: AppSettings,
    private val history: HistoryStore,
    private val describer: SceneDescriber,
    private val androidStt: AndroidOnDeviceStt,
    private val languages: Languages,
) {
    private val tracker = ProximityTracker({ languages.voice }) { settings.units.value }
    private val _ui = MutableStateFlow(ProximityUi())
    val ui: StateFlow<ProximityUi> = _ui.asStateFlow()

    private var recogniseJob: Job? = null

    fun start() {
        scope.launch { link.caps.collect { caps -> update { tracker.onCaps(caps) } } }
        scope.launch { link.events.collect { e -> update { tracker.onEvent(e, System.currentTimeMillis()) } } }
        scope.launch {
            session.completed.collect { r ->
                if (r.timeline.mode == AssistantSession.MODE_PROXIMITY_SHOW) update { tracker.onShowResult(r.sentence, r.tof) }
            }
        }
    }

    /** The app's switch: asks the glasses; the state shown changes when they confirm (EVT_PROX_STATE). */
    fun setOn(on: Boolean) = scope.launch {
        if (!link.sendCommand(Frames.cmdProximity(on))) link.log("Proximity: command not sent (glasses not connected)")
    }

    /** Sends the thresholds from Settings. Returns why not, if the glasses would reject them. */
    fun pushConfig(): String? {
        val c = settings.proxConfig()
        c.problem()?.let { return it }
        if (_ui.value.supported) scope.launch { link.sendCommand(Frames.cmdProxConfig(c)) }
        return null
    }

    /** The listen window's audio from the glasses (null = none arrived). */
    fun onAnswerAudio(pcm: ShortArray?) =
        update { tracker.onAnswerAudio(pcm, speechLikely = pcm != null && AudioCheck.isSpeechLikely(pcm)) }

    fun dismissAlert() = update { tracker.dismissAlert(); emptyList() }

    private fun update(block: () -> List<ProximityEffect>) {
        val effects = synchronized(tracker) {
            val fx = block()
            _ui.value = tracker.ui
            speech.hold("prompt", tracker.ui.holdSpeech)
            if (tracker.ui.alert?.open != true) recogniseJob?.cancel()  // a tap (or cancel) beat the recogniser
            fx
        }
        effects.forEach(::run)
    }

    private fun run(fx: ProximityEffect) {
        when (fx) {
            is ProximityEffect.Speak -> if (link.state.value is LinkState.Connected) scope.launch { speech.say(Utterance(fx.text, languages.voice)) }
            ProximityEffect.Vibrate -> vibrate()
            is ProximityEffect.Ask -> scope.launch { ask(fx) }
            ProximityEffect.SendAsked -> send(Frames.cmdProxAsked())
            is ProximityEffect.Recognise -> recogniseJob = scope.launch { recognise(fx) }
            is ProximityEffect.SendAnswer -> {
                link.log("Proximity: heard \"${_ui.value.alert?.heard ?: "(recognition failed)"}\" -> ${fx.answer}")
                send(Frames.cmdProxAnswer(fx.answer.wire))
            }
            is ProximityEffect.Announce -> announce(fx.text)
            is ProximityEffect.Record -> history.add(toRecord(fx.alert))
        }
    }

    private fun send(command: ByteArray) { scope.launch { link.sendCommand(command) } }

    private suspend fun ask(fx: ProximityEffect.Ask) {
        try {
            speech.ask(Utterance(fx.text, languages.voice)) { synchronized(tracker) { tracker.questionWanted(fx.alertId) } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "the question couldn't be spoken", e)
        }
        update { tracker.onAsked(fx.alertId) }
    }

    /** Any failure counts as no answer: logged, never thrown. */
    private suspend fun recognise(fx: ProximityEffect.Recognise) {
        val heard = try {
            withTimeout(RECOGNISE_TIMEOUT_MS) { 
                YesNoRecogniser.hear(
                    chosen = languages.chosen,
                    phone = if (androidStt.available) YesNoRecogniser.Phone(androidStt::canRecognise) { androidStt.transcribe(fx.pcm, it) } else null,
                    preferModel = settings.sttEngine.value == SttEngine.GEMMA_AUDIO,
                    model = if (describer.gemmaHearsAudio) { l -> describer.transcribeWithGemma(fx.pcm, l) } else null,
                )
            }
        } catch (e: TimeoutCancellationException) {
            Log.w(TAG, "recognising the answer took over ${RECOGNISE_TIMEOUT_MS / 1000} s")
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "recognising the answer failed", e)
            link.log("Proximity: speech recognition failed: ${e.message}")
            null
        }
        update { tracker.onHeard(fx.alertId, heard) }
    }

    private fun vibrate() = runCatching {
        val v = context.getSystemService(VibratorManager::class.java)?.defaultVibrator ?: return@runCatching
        v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 400, 150, 400, 150, 600), -1))
    }.onFailure { Log.w(TAG, "vibrate failed", it) }

    /** TalkBack hears this even when the app isn't in front. */
    private fun announce(text: String) = runCatching {
        val am = context.getSystemService(AccessibilityManager::class.java) ?: return@runCatching
        if (!am.isEnabled) return@runCatching
        am.sendAccessibilityEvent(AccessibilityEvent(AccessibilityEvent.TYPE_ANNOUNCEMENT).apply {
            packageName = context.packageName
            className = javaClass.name
            this.text.add(text)
        })
    }.onFailure { Log.w(TAG, "announcement failed", it) }

    private fun toRecord(a: ProximityAlert): InteractionRecord {
        val t = InteractionTimeline(
            id = "px" + UUID.randomUUID().toString().take(6), mode = MODE_ALERT, source = "glasses",
            clock = SystemClock::elapsedRealtime, wallStartMs = a.atWallMs,
        )
        t.outcome = a.status.outcome
        t.put("distance_mm", a.distanceMm)
        val tof = a.describedTof ?: TofReading(a.distanceMm, Frames.TOF_FLAG_VALID, 1, 1, 0)
        val text = a.description ?: AnswerComposer.criticalAlertText(a.distanceMm, settings.units.value, languages.voice)
        return InteractionRecord(t, Mode.TAP, Source.GLASSES, a.heard?.let { "glasses mic" }, a.heard?.ifBlank { null }, text, null, tof, null, null, null, null,
            error = if (a.status == ProximityAlert.Status.SHOWN && a.description == null) "the photo couldn't be described" else null)
    }

    companion object {
        private const val TAG = "ProximityMonitor"
        const val MODE_ALERT = "proximity_alert"
        /** Below the glasses' own limit (PROX_ANSWER_MAX_MS, 12 s), so they always get an answer. */
        private const val RECOGNISE_TIMEOUT_MS = 10_000L
    }
}
