package com.smartglasses.app.assistant

import com.smartglasses.app.ai.AnswerComposer
import com.smartglasses.app.ble.Frames
import com.smartglasses.app.ble.GlassesEvent
import com.smartglasses.app.ble.TofReading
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
) {
    enum class Status(val outcome: String) {
        WAITING("waiting"),          // alert played; the wearer has 5 s to choose
        SHOWING("showing"),          // SHOW chosen; photo + description on the way
        SHOWN("shown"),
        IGNORED("ignored"),          // double tap
        TIMED_OUT("timed_out"),
        CANCELLED("cancelled"),      // triple tap (mode off) or a hold (question)
        LINK_LOST("link_lost"),
    }
    val finished get() = status != Status.WAITING && status != Status.SHOWING
}

data class ProximityUi(
    /** The connected glasses have the beeper (FEAT_PROXIMITY). */
    val supported: Boolean = false,
    val on: Boolean = false,
    val zone: Int? = null,
    val distanceMm: Int? = null,
    val closingMmS: Int = 0,
    val sensorFault: Boolean = false,
    val faultLine: String? = null,
    val alert: ProximityAlert? = null,
)

/** Things [ProximityMonitor] carries out (kept out of the tracker so it is unit-testable). */
sealed interface ProximityEffect {
    data class Speak(val text: String) : ProximityEffect
    data object Vibrate : ProximityEffect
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
class ProximityTracker(private val units: () -> Units = { Units.METRIC }) {
    var ui = ProximityUi()
        private set
    private var nextId = 1

    fun onCaps(caps: Frames.Caps?): List<ProximityEffect> {
        if (caps == null) return onDisconnected()
        ui = ui.copy(supported = caps.hasProximity, on = caps.hasProximity && caps.proximityOn)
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
                listOf(ProximityEffect.Speak(AnswerComposer.proximityToggled(e.on)))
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
        else -> emptyList()
    }

    private fun onAlert(e: GlassesEvent.ProxAlert, wallMs: Long): List<ProximityEffect> {
        if (e.phase == Frames.PROX_ALERT_PROMPT) {
            val out = mutableListOf<ProximityEffect>()
            ui.alert?.takeIf { !it.finished }?.let { out += ProximityEffect.Record(it.copy(status = ProximityAlert.Status.CANCELLED)) }
            val alert = ProximityAlert(nextId++, wallMs, e.distanceMm, ProximityAlert.Status.WAITING)
            ui = ui.copy(alert = alert)
            val text = AnswerComposer.criticalAlertText(e.distanceMm, units())
            return out + listOf(
                ProximityEffect.Vibrate,
                ProximityEffect.Announce(text),
                ProximityEffect.Speak(AnswerComposer.CRITICAL_PROMPT),
            )
        }
        val a = ui.alert?.takeIf { it.status == ProximityAlert.Status.WAITING } ?: return emptyList()
        val status = when (e.phase) {
            Frames.PROX_ALERT_SHOW -> ProximityAlert.Status.SHOWING
            Frames.PROX_ALERT_IGNORED -> ProximityAlert.Status.IGNORED
            Frames.PROX_ALERT_TIMEOUT -> ProximityAlert.Status.TIMED_OUT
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
