package com.smartglasses.app

import com.smartglasses.app.ai.AnswerComposer
import com.smartglasses.app.ai.YesNo
import com.smartglasses.app.assistant.ProximityAlert
import com.smartglasses.app.assistant.ProximityEffect
import com.smartglasses.app.assistant.ProximityTracker
import com.smartglasses.app.ble.Frames
import com.smartglasses.app.ble.GlassesEvent
import com.smartglasses.app.ble.TofReading
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Proximity mode (Phase 4): protocol twin, wording, and the phone's alert flow. */
class ProximityTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    private fun event(type: Int, vararg payload: Int) = bytes(type, 0x10, 0x27, 0, 0, *payload)  // board ms 10000

    // ---------------- protocol (same bytes as test_core.cpp) ----------------

    @Test
    fun proxConfigMatchesFirmwareBytes() {
        val cmd = Frames.cmdProxConfig(Frames.ProxConfig())
        assertEquals(1 + Frames.PROX_CONFIG_LEN, cmd.size)
        assertEquals(Frames.CMD_PROX_CONFIG, cmd[0].toInt())
        val want = bytes(0xB0, 0x04, 0xBC, 0x02, 0x90, 0x01, 0xFA, 0x00, 0x32, 0x00, 3, 10, 0xDC, 0x05, 4, 33)
        assertArrayEquals(want, cmd.copyOfRange(1, cmd.size))
    }

    @Test
    fun proxConfigValidityMatchesFirmwareRules() {
        assertNull(Frames.ProxConfig().problem())
        assertEquals(1500, Frames.ProxConfig().approachMmS)
        assertNotNull(Frames.ProxConfig(fastMm = 290).problem())     // 290 - 250 < 50 mm hysteresis
        assertNotNull(Frames.ProxConfig(mediumMm = 1300).problem())  // not decreasing
        assertNull(Frames.ProxConfig(approachMmS = 0).problem())     // escalation off
        assertNotNull(Frames.ProxConfig(budgetMs = 10).problem())
        assertEquals(4, Frames.ProxConfig().listenS)
        for (s in 2..8) assertNull(Frames.ProxConfig(listenS = s).problem())
        assertNotNull(Frames.ProxConfig(listenS = 1).problem())
        assertNotNull(Frames.ProxConfig(listenS = 9).problem())
    }

    @Test
    fun proximityCommands() {
        assertArrayEquals(bytes(0x10, 1), Frames.cmdProximity(true))
        assertArrayEquals(bytes(0x10, 0), Frames.cmdProximity(false))
        assertArrayEquals(bytes(0x10, 2), Frames.cmdProximityQuery())
        assertArrayEquals(bytes(0x12), Frames.cmdProxAsked())
        assertArrayEquals(bytes(0x13, 0), Frames.cmdProxAnswer(YesNo.UNKNOWN.wire))
        assertArrayEquals(bytes(0x13, 1), Frames.cmdProxAnswer(YesNo.YES.wire))
        assertArrayEquals(bytes(0x13, 2), Frames.cmdProxAnswer(YesNo.NO.wire))
        assertArrayEquals(bytes(0x0B, 7, 0x90, 0x01), Frames.cmdSetParam(Frames.PARAM_TAP_GAP_MS, 400))
    }

    @Test
    fun proximityEventsParse() {
        assertEquals(GlassesEvent.ProxState(10000, false, Frames.PROX_SRC_BOOT), Frames.parseEvent(event(0x12, 0, 0)))
        assertEquals(GlassesEvent.ProxState(10000, true, Frames.PROX_SRC_TRIPLE_TAP), Frames.parseEvent(event(0x12, 1, 1)))
        assertEquals(GlassesEvent.ProxAlert(10000, Frames.PROX_ALERT_PROMPT, 220), Frames.parseEvent(event(0x13, 0, 0xDC, 0x00)))
        assertEquals(GlassesEvent.ProxAlert(10000, Frames.PROX_ALERT_IGNORED_VOICE, 220), Frames.parseEvent(event(0x13, 5, 0xDC, 0x00)))
        assertEquals(GlassesEvent.ProxAlert(10000, Frames.PROX_ALERT_NO_ANSWER, 220), Frames.parseEvent(event(0x13, 6, 0xDC, 0x00)))
        assertEquals(GlassesEvent.RecordStart(10000, Frames.STREAM_PROX_ANSWER), Frames.parseEvent(event(0x04, 6)))
        assertEquals(GlassesEvent.TofFault(10000, true, 5, 0), Frames.parseEvent(event(0x14, 1, 5, 0, 0, 0)))
        assertEquals(GlassesEvent.ProxZone(10000, 3, 380, -120), Frames.parseEvent(event(0x15, 3, 0x7C, 0x01, 0x88, 0xFF)))
        assertNull(Frames.parseEvent(event(0x13, 0)))  // truncated: ignored, not a crash
    }

    @Test
    fun capsCarryProximityFeatureAndState() {
        // 0.6.x firmware: features 0x0D, byte 24 = 0 -> no proximity, controls hidden.
        val old = bytes(2, 0, 6, 0, 0x0D, 0, 0, 0, 0x80, 0x3E, 0x90, 0x01, 1, 1, 9, 60, 50, 0xF4, 0x01, 80, 0, 16, 0, 5, 0)
        val c0 = Frames.parseCaps(old)!!
        assertFalse(c0.hasProximity)
        assertFalse(c0.proximityOn)
        // 0.7.0: FEAT_PROXIMITY (0x100) and the on flag in byte 24.
        val new = old.copyOf().also { it[2] = 7; it[5] = 0x01; it[24] = 1 }
        val c1 = Frames.parseCaps(new)!!
        assertTrue(c1.hasProximity)
        assertTrue(c1.proximityOn)
        assertEquals("0.7.0", c1.firmware)
        assertFalse(c1.hasProxVoice)
        // 0.7.1 adds FEAT_PROX_VOICE (0x200).
        assertTrue(Frames.parseCaps(new.copyOf().also { it[5] = 0x03 })!!.hasProxVoice)
    }

    // ---------------- wording (only AnswerComposer builds spoken text) ----------------

    @Test
    fun proximityWording() {
        assertEquals("Something very close. Want to know what it is?", AnswerComposer.criticalPrompt())
        assertEquals("Proximity on.", AnswerComposer.proximityToggled(true))
        assertEquals("Proximity off.", AnswerComposer.proximityToggled(false))
        assertEquals("Object very close, about 20 centimetres.", AnswerComposer.criticalAlertText(210))
        assertEquals("Object very close.", AnswerComposer.criticalAlertText(0))
    }

    // ---------------- the phone's alert flow ----------------

    private fun caps(on: Boolean) = Frames.Caps(2, "0.7.1", 0x3FF, 16000, 400, 1, 1, 1, 100, 50, 500, 80, 16, 5, proximityOn = on)
    private val voiceAudio = ShortArray(16000)
    private fun recordStart(stream: Int = Frames.STREAM_PROX_ANSWER) = GlassesEvent.RecordStart(1, stream)
    private fun recordStop(reason: Int = 1) = GlassesEvent.RecordStop(1, Frames.STREAM_PROX_ANSWER, 160, reason)
    /** Alert raised; returns the tracker and the alert's id. */
    private fun prompted(): Pair<ProximityTracker, Int> {
        val t = ProximityTracker().apply { onCaps(caps(true)) }
        val ask = t.onEvent(alert(Frames.PROX_ALERT_PROMPT), 0).filterIsInstance<ProximityEffect.Ask>().single()
        return t to ask.alertId
    }
    /** ...question finished and the listen window over, recogniser about to run. */
    private fun answered(): Pair<ProximityTracker, Int> {
        val (t, id) = prompted()
        assertEquals(listOf(ProximityEffect.SendAsked), t.onAsked(id))
        t.onEvent(recordStart(), 0)
        t.onEvent(recordStop(), 0)
        val run = t.onAnswerAudio(voiceAudio, speechLikely = true).single() as ProximityEffect.Recognise
        assertEquals(id, run.alertId)
        return t to id
    }
    private fun alert(phase: Int, mm: Int = 210) = GlassesEvent.ProxAlert(1, phase, mm)

    @Test
    fun bootStateIsOffAndQueryRepliesAreSilent() {
        val t = ProximityTracker()
        t.onCaps(caps(on = false))
        assertTrue(t.ui.supported)
        assertFalse(t.ui.on)
        // The app's query on connect gets "off, source boot": nothing spoken.
        assertTrue(t.onEvent(GlassesEvent.ProxState(1, false, Frames.PROX_SRC_BOOT), 0).isEmpty())
    }

    @Test
    fun tripleTapToggleIsSpoken() {
        val t = ProximityTracker().apply { onCaps(caps(false)) }
        assertEquals(listOf(ProximityEffect.Speak("Proximity on.")), t.onEvent(GlassesEvent.ProxState(1, true, Frames.PROX_SRC_TRIPLE_TAP), 0))
        assertTrue(t.ui.on)
        // A repeat of the same state (e.g. a query reply after the toggle) is not spoken again.
        assertTrue(t.onEvent(GlassesEvent.ProxState(2, true, Frames.PROX_SRC_TRIPLE_TAP), 0).isEmpty())
        assertEquals(listOf(ProximityEffect.Speak("Proximity off.")), t.onEvent(GlassesEvent.ProxState(3, false, Frames.PROX_SRC_TRIPLE_TAP), 0))
    }

    @Test
    fun criticalPromptVibratesAnnouncesAndAsks() {
        val t = ProximityTracker().apply { onCaps(caps(true)) }
        val fx = t.onEvent(alert(Frames.PROX_ALERT_PROMPT), 1234)
        assertTrue(ProximityEffect.Vibrate in fx)
        assertTrue(ProximityEffect.Announce("Object very close, about 20 centimetres.") in fx)
        assertTrue(ProximityEffect.Ask(t.ui.alert!!.id, AnswerComposer.criticalPrompt()) in fx)
        assertEquals(ProximityAlert.Status.WAITING, t.ui.alert!!.status)
        assertEquals(1234L, t.ui.alert!!.atWallMs)
    }

    @Test
    fun showPutsTheDescriptionOnTheCardAndInHistory() {
        val t = ProximityTracker().apply { onCaps(caps(true)) }
        t.onEvent(alert(Frames.PROX_ALERT_PROMPT), 0)
        assertTrue(t.onEvent(alert(Frames.PROX_ALERT_SHOW), 0).isEmpty())  // recorded once described
        assertEquals(ProximityAlert.Status.SHOWING, t.ui.alert!!.status)
        val tof = TofReading(205, Frames.TOF_FLAG_VALID, 5, 5, 3)
        val fx = t.onShowResult("A door, about 20 centimetres", tof)
        val rec = (fx.single() as ProximityEffect.Record).alert
        assertEquals(ProximityAlert.Status.SHOWN, rec.status)
        assertEquals("A door, about 20 centimetres", rec.description)
        assertEquals(tof, rec.describedTof)
        assertEquals("A door, about 20 centimetres", t.ui.alert!!.description)
    }

    @Test
    fun noNoAnswerAndCancelAreRecorded() {
        for ((phase, status) in listOf(
            Frames.PROX_ALERT_IGNORED_VOICE to ProximityAlert.Status.IGNORED_VOICE,
            Frames.PROX_ALERT_NO_ANSWER to ProximityAlert.Status.NO_ANSWER,
            Frames.PROX_ALERT_V070_TIMEOUT to ProximityAlert.Status.NO_ANSWER,  // old firmware still closes the card
            Frames.PROX_ALERT_CANCELLED to ProximityAlert.Status.CANCELLED,
        )) {
            val t = ProximityTracker().apply { onCaps(caps(true)) }
            t.onEvent(alert(Frames.PROX_ALERT_PROMPT), 0)
            val rec = (t.onEvent(alert(phase), 0).single() as ProximityEffect.Record).alert
            assertEquals(status, rec.status)
            // A late or repeated result for the same alert changes nothing.
            assertTrue(t.onEvent(alert(phase), 0).isEmpty())
            assertTrue(t.onShowResult("late", null).isEmpty())
        }
    }

    @Test
    fun spokenYesShows() {
        val (t, id) = prompted()
        assertEquals(ProximityAlert.Status.WAITING, t.ui.alert!!.status)
        assertEquals(listOf(ProximityEffect.SendAsked), t.onAsked(id))
        t.onEvent(recordStart(), 0)
        assertEquals(ProximityAlert.Status.LISTENING, t.ui.alert!!.status)
        t.onEvent(recordStop(), 0)
        assertEquals(ProximityAlert.Status.CHECKING, t.ui.alert!!.status)
        assertTrue(t.onAnswerAudio(voiceAudio, true).single() is ProximityEffect.Recognise)
        assertEquals(listOf(ProximityEffect.SendAnswer(YesNo.YES)), t.onHeard(id, "Yes, what is that?"))
        // The glasses decide: nothing is final until they say so.
        assertTrue(t.ui.alert!!.open)
        assertTrue(t.onEvent(alert(Frames.PROX_ALERT_SHOW), 0).isEmpty())
        assertEquals(ProximityAlert.Status.SHOWING, t.ui.alert!!.status)
        val rec = (t.onShowResult("A door, about 20 centimetres", null).single() as ProximityEffect.Record).alert
        assertEquals(ProximityAlert.Status.SHOWN, rec.status)
        assertEquals("Yes, what is that?", rec.heard)
    }

    @Test
    fun spokenNoIgnores() {
        val (t, id) = answered()
        assertEquals(listOf(ProximityEffect.SendAnswer(YesNo.NO)), t.onHeard(id, "no thanks"))
        val rec = (t.onEvent(alert(Frames.PROX_ALERT_IGNORED_VOICE), 0).single() as ProximityEffect.Record).alert
        assertEquals(ProximityAlert.Status.IGNORED_VOICE, rec.status)
    }

    @Test
    fun silenceIsNoAnswerWithoutRunningTheRecogniser() {
        for ((pcm, speech) in listOf(voiceAudio to false, null to false)) {
            val (t, id) = prompted()
            t.onAsked(id); t.onEvent(recordStart(), 0); t.onEvent(recordStop(), 0)
            assertEquals(listOf(ProximityEffect.SendAnswer(YesNo.UNKNOWN)), t.onAnswerAudio(pcm, speech))
        }
    }

    @Test
    fun recognitionFailureOrUnknownWordsAreNoAnswer() {
        for (heard in listOf(null, "", "traffic update")) {
            val (t, id) = answered()
            assertEquals(listOf(ProximityEffect.SendAnswer(YesNo.UNKNOWN)), t.onHeard(id, heard))
            val rec = (t.onEvent(alert(Frames.PROX_ALERT_NO_ANSWER), 0).single() as ProximityEffect.Record).alert
            assertEquals(ProximityAlert.Status.NO_ANSWER, rec.status)
            assertEquals(heard, rec.heard)
        }
    }

    @Test
    fun tapWinsInEveryPhaseAndLateResultsAreDropped() {
        val phases = listOf<(ProximityTracker, Int) -> Unit>(
            { _, _ -> },
            { t, id -> t.onAsked(id); t.onEvent(recordStart(), 0) },
            { t, id -> t.onAsked(id); t.onEvent(recordStart(), 0); t.onEvent(recordStop(), 0); t.onAnswerAudio(voiceAudio, true) },
        )
        for (reach in phases) {
            val (t, id) = prompted()
            reach(t, id)
            t.onEvent(GlassesEvent.ButtonDown(1), 0)
            t.onEvent(alert(Frames.PROX_ALERT_SHOW), 0)
            assertEquals(ProximityAlert.Status.SHOWING, t.ui.alert!!.status)
            assertTrue(t.onAsked(id).isEmpty())
            assertTrue(t.onAnswerAudio(voiceAudio, true).isEmpty())
            assertTrue(t.onHeard(id, "no").isEmpty())
            assertEquals(ProximityAlert.Status.SHOWING, t.ui.alert!!.status)
        }
    }

    @Test
    fun aPressStopsAQuestionThatHasNotStartedYet() {
        val (t, id) = prompted()
        assertTrue(t.questionWanted(id))
        t.onEvent(GlassesEvent.ButtonDown(1), 0)
        assertFalse(t.questionWanted(id))
        // The next alert asks again.
        t.onEvent(alert(Frames.PROX_ALERT_CANCELLED), 0)
        val next = t.onEvent(alert(Frames.PROX_ALERT_PROMPT), 0).filterIsInstance<ProximityEffect.Ask>().single()
        assertTrue(t.questionWanted(next.alertId))
        assertFalse(t.questionWanted(id))
        // A late result for the old alert doesn't touch the new one.
        assertTrue(t.onAsked(id).isEmpty())
        assertTrue(t.onHeard(id, "yes").isEmpty())
    }

    @Test
    fun otherSpeechWaitsUntilThePromptIsSettled() {
        val (t, id) = prompted()
        assertTrue(t.ui.holdSpeech)
        t.onAsked(id); t.onEvent(recordStart(), 0)
        assertTrue(t.ui.holdSpeech)
        t.onEvent(recordStop(), 0)
        assertTrue(t.ui.holdSpeech)
        t.onEvent(alert(Frames.PROX_ALERT_NO_ANSWER), 0)
        assertFalse(t.ui.holdSpeech)
        val (t2, _) = prompted()
        t2.onCaps(null)  // disconnected: "Glasses disconnected." must not be held back
        assertFalse(t2.ui.holdSpeech)
    }

    @Test
    fun otherRecordingsAreNotTheAnswer() {
        val (t, _) = prompted()
        t.onEvent(recordStart(Frames.STREAM_QUESTION), 0)
        t.onEvent(recordStart(Frames.STREAM_MIC_TEST), 0)
        assertEquals(ProximityAlert.Status.WAITING, t.ui.alert!!.status)
    }

    @Test
    fun olderFirmwareIsNotAskedToListen() {
        val t = ProximityTracker().apply { onCaps(caps(true).copy(features = 0x1FF)) }
        val ask = t.onEvent(alert(Frames.PROX_ALERT_PROMPT), 0).filterIsInstance<ProximityEffect.Ask>().single()
        assertTrue(t.onAsked(ask.alertId).isEmpty())  // 0.7.0 doesn't know the command
    }

    @Test
    fun tripleTapDuringPromptCancelsAndTurnsOff() {
        val t = ProximityTracker().apply { onCaps(caps(true)); onEvent(GlassesEvent.ProxState(0, true, Frames.PROX_SRC_PHONE), 0) }
        t.onEvent(alert(Frames.PROX_ALERT_PROMPT), 0)
        // The board sends CANCELLED, then the new state.
        val rec = (t.onEvent(alert(Frames.PROX_ALERT_CANCELLED), 0).single() as ProximityEffect.Record).alert
        assertEquals(ProximityAlert.Status.CANCELLED, rec.status)
        assertEquals(listOf(ProximityEffect.Speak("Proximity off.")), t.onEvent(GlassesEvent.ProxState(0, false, Frames.PROX_SRC_TRIPLE_TAP), 0))
        assertFalse(t.ui.on)
    }

    @Test
    fun disconnectDuringPromptIsRecordedAndHidesControls() {
        val t = ProximityTracker().apply { onCaps(caps(true)) }
        t.onEvent(alert(Frames.PROX_ALERT_PROMPT), 0)
        val rec = (t.onCaps(null).single() as ProximityEffect.Record).alert
        assertEquals(ProximityAlert.Status.LINK_LOST, rec.status)
        assertFalse(t.ui.supported)
        assertFalse(t.ui.on)
    }

    @Test
    fun faultAndZoneAreMirrored() {
        val t = ProximityTracker().apply { onCaps(caps(true)) }
        t.onEvent(GlassesEvent.TofFault(0, true, 5, 0), 0)
        assertTrue(t.ui.sensorFault)
        t.onEvent(GlassesEvent.TofFault(0, false, 0, 1), 0)
        assertFalse(t.ui.sensorFault)
        assertTrue(t.ui.faultLine!!.contains("recovered"))
        t.onEvent(GlassesEvent.ProxZone(0, 2, 650, 100), 0)
        assertEquals(2, t.ui.zone)
        assertEquals(650, t.ui.distanceMm)
        t.onEvent(GlassesEvent.ProxZone(0, 0, Frames.PROX_FAR_MM, 0), 0)
        assertNull(t.ui.distanceMm)  // no target = clear path
    }
}
