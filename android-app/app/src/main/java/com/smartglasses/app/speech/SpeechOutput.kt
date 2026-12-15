package com.smartglasses.app.speech

import android.os.SystemClock
import android.util.Log
import com.smartglasses.app.audio.Resampler
import com.smartglasses.app.audio.SpeechLoudness
import com.smartglasses.app.ble.Frames
import com.smartglasses.app.ble.GlassesLink
import com.smartglasses.app.ble.LinkState
import com.smartglasses.app.metrics.InteractionTimeline
import com.smartglasses.app.metrics.Stage
import com.smartglasses.app.settings.AppSettings
import com.smartglasses.app.settings.SpeakOn
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Where a sentence was actually spoken, and when audio started. */
data class SpeechResult(
    val where: String,            // "glasses" | "phone" | "glasses + phone"
    val startedAfterMs: Long?,    // from say() to audio start; null if it failed
    val error: String?,           // set if speech failed or fell back
)

/**
 * The one place a sentence reaches the wearer. Follows Settings → "Speak on"
 * (glasses / phone / both); falls back to the phone if the glasses aren't connected,
 * can't play speech, or the stream fails.
 */
class SpeechOutput(
    private val tts: TtsEngine,
    private val glasses: GlassesSpeaker,
    private val link: GlassesLink,
    private val settings: AppSettings,
) {
    @Volatile var lastText: String? = null
        private set

    val voiceDescription get() = tts.voiceDescription

    private fun glassesCanSpeak() =
        link.state.value is LinkState.Connected && link.caps.value?.hasSpeechStream == true

    private val held = MutableStateFlow(false)

    /**
     * While a critical prompt asks its question and listens, other speech waits (an answer still
     * being worked out, "AI ready."): it would talk over the question or into the open mic.
     */
    fun hold(on: Boolean) { held.value = on }

    suspend fun say(text: String, timeline: InteractionTimeline? = null): SpeechResult =
        speak(text, timeline, toEnd = false) { withTimeoutOrNull(HOLD_MAX_MS) { held.first { !it } }; true }

    /**
     * The critical prompt's question: not held, and returns only once it has finished playing,
     * wherever that is. Skipped if it is no longer [wanted] by the time it is ready to play.
     */
    suspend fun ask(text: String, wanted: () -> Boolean): SpeechResult = speak(text, null, toEnd = true) { wanted() }

    /** [gate] runs right before audio would start; false = don't speak after all. */
    private suspend fun speak(text: String, timeline: InteractionTimeline?, toEnd: Boolean, gate: suspend () -> Boolean): SpeechResult {
        lastText = text
        val t0 = SystemClock.elapsedRealtime()
        val want = settings.speakOn.value
        if (want == SpeakOn.PHONE || !glassesCanSpeak()) {
            if (!gate()) return NOT_WANTED
            return phone(text, t0, timeline, toEnd, if (want != SpeakOn.PHONE) "glasses not available; spoke on the phone" else null)
        }
        return try {
            coroutineScope {
                val phoneJob = if (want == SpeakOn.BOTH && gate()) async { runCatching { tts.speakOnPhone(text, toEnd) } } else null
                val pcm = tts.synthesize(text)
                val resampled = Resampler.resample(pcm.samples, pcm.sampleRate, 16000)
                // Small speaker: make speech loud and clear (see SpeechLoudness). The glasses'
                // volume ceiling still applies on top.
                val pcm16 = if (settings.speechBoost.value) SpeechLoudness.process(resampled) else resampled
                timeline?.mark(Stage.TTS_READY)
                if (!gate()) return@coroutineScope NOT_WANTED
                val startedAt = glasses.play(pcm16, toEnd)
                timeline?.mark(Stage.PLAY_STARTED, startedAt)
                phoneJob?.await()
                SpeechResult(if (phoneJob != null) "glasses + phone" else "glasses", startedAt - t0, null)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: TtsEngine.SpeechStopped) {
            SpeechResult("nowhere", null, "stopped by a button press")
        } catch (e: Exception) {
            Log.w(TAG, "glasses speech failed, falling back to the phone", e)
            if (!gate()) return NOT_WANTED
            phone(text, t0, timeline, toEnd, "glasses speech failed (${e.message}); spoke on the phone")
        }
    }

    private suspend fun phone(text: String, t0: Long, timeline: InteractionTimeline?, toEnd: Boolean, note: String?): SpeechResult = try {
        val ms = tts.speakOnPhone(text, toEnd)
        timeline?.mark(Stage.TTS_READY, t0 + ms)
        timeline?.mark(Stage.PLAY_STARTED, t0 + ms)
        SpeechResult("phone", if (toEnd) ms else SystemClock.elapsedRealtime() - t0, note)
    } catch (e: Exception) {
        SpeechResult("nowhere", null, "speech failed: ${e.message}" + (note?.let { "; before that: $it" } ?: ""))
    }

    suspend fun replay(): SpeechResult? = lastText?.let { say(it) }

    fun stopPhone() = tts.stopPhone()

    /** Stops speech everywhere (barge-in / Stop button). */
    suspend fun stop() {
        tts.stopPhone()
        if (link.state.value is LinkState.Connected) link.sendCommand(Frames.cmd(Frames.CMD_STOP_PLAYBACK))
    }

    companion object {
        private const val TAG = "SpeechOutput"
        /** Longer than any question + listen window; only guards against a hold that is never released. */
        private const val HOLD_MAX_MS = 25_000L
        private val NOT_WANTED = SpeechResult("nowhere", null, "not needed any more")
    }
}
