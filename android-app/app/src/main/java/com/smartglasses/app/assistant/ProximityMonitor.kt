package com.smartglasses.app.assistant

import android.content.Context
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.VibratorManager
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import com.smartglasses.app.ai.AnswerComposer
import com.smartglasses.app.ble.Frames
import com.smartglasses.app.ble.GlassesLink
import com.smartglasses.app.ble.LinkState
import com.smartglasses.app.ble.TofReading
import com.smartglasses.app.history.HistoryStore
import com.smartglasses.app.metrics.InteractionTimeline
import com.smartglasses.app.settings.AppSettings
import com.smartglasses.app.speech.SpeechOutput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Phone side of proximity mode: mirrors the glasses' state, and on a critical alert shows
 * the card, vibrates, announces it to TalkBack, speaks the prompt and adds a History entry.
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
) {
    private val tracker = ProximityTracker { settings.units.value }
    private val _ui = MutableStateFlow(ProximityUi())
    val ui: StateFlow<ProximityUi> = _ui.asStateFlow()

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

    fun dismissAlert() = update { tracker.dismissAlert(); emptyList() }

    private fun update(block: () -> List<ProximityEffect>) {
        val effects = synchronized(tracker) {
            val fx = block()
            _ui.value = tracker.ui
            fx
        }
        effects.forEach(::run)
    }

    private fun run(fx: ProximityEffect) {
        when (fx) {
            is ProximityEffect.Speak -> if (link.state.value is LinkState.Connected) scope.launch { speech.say(fx.text) }
            ProximityEffect.Vibrate -> vibrate()
            is ProximityEffect.Announce -> announce(fx.text)
            is ProximityEffect.Record -> history.add(toRecord(fx.alert))
        }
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
        val text = a.description ?: AnswerComposer.criticalAlertText(a.distanceMm, settings.units.value)
        return InteractionRecord(t, Mode.TAP, Source.GLASSES, null, null, text, null, tof, null, null, null, null,
            error = if (a.status == ProximityAlert.Status.SHOWN && a.description == null) "the photo couldn't be described" else null)
    }

    companion object {
        private const val TAG = "ProximityMonitor"
        const val MODE_ALERT = "proximity_alert"
    }
}
