package com.smartglasses.app.assistant

import com.smartglasses.app.ai.AnswerComposer
import com.smartglasses.app.ai.YesNo
import com.smartglasses.app.ai.YesNoMatcher
import com.smartglasses.app.ble.Frames
import com.smartglasses.app.ble.GlassesEvent
import com.smartglasses.app.ble.TofReading
import com.smartglasses.app.lang.Lang
import com.smartglasses.app.settings.Units

/** One critical prompt from the glasses and what became of it. */
data class ProximityAlert(
    val id: Int,
    val atWallMs: Long,
    val distanceMm: Int,
    val status: Status,
    /** The spoken description after SHOW (built by AnswerComposer in AssistantSession). */
    val description: String? = null,
    /** The accurate capture-time reading behind [description]. */
    val describedTof: TofReading? = null,
    /** What the speech recogniser heard in the listen window ("" = nothing); null = it didn't run. */
    val heard: String? = null,
) {
    enum class Status(val outcome: String) {
        WAITING("waiting"),          // alert played; the question is being asked
        LISTENING("listening"),      // the glasses' mic is open for yes / no
        CHECKING("checking"),        // mic closed; recognising what was said
        SHOWING("showing"),          // SHOW chosen; photo + description on the way
        SHOWN("shown"),
        IGNORED_VOICE("ignored_voice"),  // said no
        NO_ANSWER("no_answer"),          // silence, nothing recognised, or recognition failed
        CANCELLED("cancelled"),      // triple tap (mode off) or a hold (question)
        LINK_LOST("link_lost"),
    }
    /** No choice yet: yes / no or a tap still counts. */
    val open get() = status == Status.WAITING || status == Status.LISTENING || status == Status.CHECKING
    val finished get() = !open && status != Status.SHOWING
}

data class ProximityUi(
    /** The connected glasses have the beeper (FEAT_PROXIMITY). */
    val supported: Boolean = false,
    /** They listen for a spoken yes / no to a critical prompt (FEAT_PROX_VOICE). */
    val voice: Boolean = false,
    val on: Boolean = false,
    val zone: Int? = null,
    val distanceMm: Int? = null,
    val closingMmS: Int = 0,
    val sensorFault: Boolean = false,
    val faultLine: String? = null,
    val alert: ProximityAlert? = null,
) {
    /**
     * Other speech must wait: the question is playing, the glasses' mic is open, or the answer is being
     * recognised (after a yes, whatever had started would be cut off by the new photo).
     */
    val holdSpeech get() = voice && alert?.open == true
}

/** Things [ProximityMonitor] carries out (kept out of the tracker so it is unit-testable). */
sealed interface ProximityEffect {
    data class Speak(val text: String) : ProximityEffect
    data object Vibrate : ProximityEffect
    /** Speak the critical question, then report [ProximityTracker.onAsked]. */
    data class Ask(val alertId: Int, val text: String) : ProximityEffect
    /** Tell the glasses the question has finished: they open the mic. */
    data object SendAsked : ProximityEffect
    /** Run speech-to-text on the listen window, then report [ProximityTracker.onHeard]. */
    class Recognise(val alertId: Int, val pcm: ShortArray) : ProximityEffect
    /** Tell the glasses what was said; they decide and report it back (EVT_PROX_ALERT). */
    data class SendAnswer(val answer: YesNo) : ProximityEffect
    /** TalkBack announcement. */
    data class Announce(val text: String) : ProximityEffect
    /** History entry for a finished alert. */
    data class Record(val alert: ProximityAlert) : ProximityEffect
}

/**
 * The phone's view of proximity mode. The GLASSES are the source of truth for on/off
 * (the mode is always off at boot, and the app never turns it back on by itself): this
 * only mirrors CAPS and EVT_PROX_STATE. All wording comes from [AnswerComposer].
 */
class ProximityTracker(private val lang: () -> Lang = { Lang.EN }, private val units: () -> Units = { Units.METRIC }) {
    var ui = ProximityUi()
        private set
    private var nextId = 1
    /** A button press since the alert: the question must not start any more. */
    private var pressed = false

    fun onCaps(caps: Frames.Caps?): List<ProximityEffect> {
        if (caps == null) return onDisconnected()
        ui = ui.copy(supported = caps.hasProximity, voice = caps.hasProximity && caps.hasProxVoice, on = caps.hasProximity && caps.proximityOn)
        return emptyList()
    }

    fun onDisconnected(): List<ProximityEffect> {
        val out = mutableListOf<ProximityEffect>()
        val a = ui.alert
        var alert = a
        if (a != null && !a.finished) {
            alert = a.copy(status = ProximityAlert.Status.LINK_LOST)
            out += ProximityEffect.Record(alert)
        }
        ui = ProximityUi(alert = alert)
        return out
    }

    fun onEvent(e: GlassesEvent, wallMs: Long): List<ProximityEffect> = when (e) {
        is GlassesEvent.ProxState -> {
            val changed = e.on != ui.on
            ui = ui.copy(supported = true, on = e.on, zone = if (e.on) ui.zone else null, distanceMm = if (e.on) ui.distanceMm else null)
            // Speak only real changes made with the button or the app, not query replies.
            if (changed && (e.source == Frames.PROX_SRC_TRIPLE_TAP || e.source == Frames.PROX_SRC_PHONE)) {
                listOf(ProximityEffect.Speak(AnswerComposer.proximityToggled(e.on, lang())))
            } else emptyList()
        }
        is GlassesEvent.ProxZone -> {
            ui = ui.copy(zone = e.zone, distanceMm = e.distanceMm.takeIf { it < Frames.PROX_FAR_MM }, closingMmS = e.closingMmS)
            emptyList()
        }
        is GlassesEvent.TofFault -> {
            ui = ui.copy(
                sensorFault = e.fault,
                faultLine = if (e.fault) "Distance sensor fault: ${e.failures} readings failed in a row; re-initialising (${e.reinits} so far)."
                else "Distance sensor recovered after ${e.reinits} re-initialisation(s).",
            )
            emptyList()
        }
        is GlassesEvent.ProxAlert -> onAlert(e, wallMs)
        is GlassesEvent.ButtonDown -> { pressed = true; emptyList() }
        is GlassesEvent.RecordStart -> {
            if (e.stream == Frames.STREAM_PROX_ANSWER) openAlert()?.let { setAlert(it.copy(status = ProximityAlert.Status.LISTENING)) }
            emptyList()
        }
        is GlassesEvent.RecordStop -> {
            if (e.stream == Frames.STREAM_PROX_ANSWER) openAlert()?.let { setAlert(it.copy(status = ProximityAlert.Status.CHECKING)) }
            emptyList()
        }
        else -> emptyList()
    }

    private fun openAlert() = ui.alert?.takeIf { it.open }
    private fun openAlert(id: Int) = openAlert()?.takeIf { it.id == id }
    private fun setAlert(a: ProximityAlert) { ui = ui.copy(alert = a) }

    /** Should the question of alert [id] still be spoken? Not after a press (barge-in) or a choice. */
    fun questionWanted(id: Int) = openAlert(id)?.status == ProximityAlert.Status.WAITING && !pressed

    /** The question has finished, was stopped by a press, or couldn't be spoken. */
    fun onAsked(id: Int): List<ProximityEffect> =
        if (ui.voice && openAlert(id)?.status == ProximityAlert.Status.WAITING) listOf(ProximityEffect.SendAsked) else emptyList()

    /** The listen window's audio. [speechLikely] false (or no audio at all) = silence: no need to run the recogniser. */
    fun onAnswerAudio(pcm: ShortArray?, speechLikely: Boolean): List<ProximityEffect> {
        val a = openAlert() ?: return emptyList()
        setAlert(a.copy(status = ProximityAlert.Status.CHECKING))
        return if (pcm == null || !speechLikely) onHeard(a.id, "") else listOf(ProximityEffect.Recognise(a.id, pcm))
    }

    /** What the recogniser heard; null = it failed, which counts as no answer. */
    fun onHeard(id: Int, text: String?): List<ProximityEffect> {
        val a = openAlert(id) ?: return emptyList()
        setAlert(a.copy(heard = text))
        return listOf(ProximityEffect.SendAnswer(YesNoMatcher.match(text)))
    }

    private fun onAlert(e: GlassesEvent.ProxAlert, wallMs: Long): List<ProximityEffect> {
        if (e.phase == Frames.PROX_ALERT_PROMPT) {
            val out = mutableListOf<ProximityEffect>()
            ui.alert?.takeIf { !it.finished }?.let { out += ProximityEffect.Record(it.copy(status = ProximityAlert.Status.CANCELLED)) }
            pressed = false
            val alert = ProximityAlert(nextId++, wallMs, e.distanceMm, ProximityAlert.Status.WAITING)
            ui = ui.copy(alert = alert)
            val text = AnswerComposer.criticalAlertText(e.distanceMm, units(), lang())
            return out + listOf(
                ProximityEffect.Vibrate,
                ProximityEffect.Announce(text),
                ProximityEffect.Ask(alert.id, AnswerComposer.criticalPrompt(lang())),
            )
        }
        val a = openAlert() ?: return emptyList()
        val status = when (e.phase) {
            Frames.PROX_ALERT_SHOW -> ProximityAlert.Status.SHOWING
            Frames.PROX_ALERT_IGNORED_VOICE -> ProximityAlert.Status.IGNORED_VOICE
            Frames.PROX_ALERT_NO_ANSWER, Frames.PROX_ALERT_V070_IGNORED, Frames.PROX_ALERT_V070_TIMEOUT -> ProximityAlert.Status.NO_ANSWER
            Frames.PROX_ALERT_CANCELLED -> ProximityAlert.Status.CANCELLED
            else -> return emptyList()
        }
        val updated = a.copy(status = status)
        ui = ui.copy(alert = updated)
        // SHOW is recorded when its description arrives (onShowResult).
        return if (updated.finished) listOf(ProximityEffect.Record(updated)) else emptyList()
    }

    /** The SHOW photo was described (or failed: [sentence] null). */
    fun onShowResult(sentence: String?, tof: TofReading?): List<ProximityEffect> {
        val a = ui.alert?.takeIf { it.status == ProximityAlert.Status.SHOWING } ?: return emptyList()
        val updated = a.copy(status = ProximityAlert.Status.SHOWN, description = sentence, describedTof = tof)
        ui = ui.copy(alert = updated)
        return listOf(ProximityEffect.Record(updated))
    }

    /** The wearer (or a sighted helper) closed the card. */
    fun dismissAlert() {
        if (ui.alert?.finished == true) ui = ui.copy(alert = null)
    }
}
