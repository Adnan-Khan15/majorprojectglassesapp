package com.smartglasses.app.speech

import android.os.SystemClock
import android.util.Log
import com.smartglasses.app.audio.Resampler
import com.smartglasses.app.audio.SpeechLoudness
import com.smartglasses.app.ble.Frames
import com.smartglasses.app.ble.LinkState
import com.smartglasses.app.lang.Lang
import com.smartglasses.app.lang.SpeechPart
import com.smartglasses.app.lang.Utterance
import com.smartglasses.app.metrics.InteractionTimeline
import com.smartglasses.app.metrics.Stage
import com.smartglasses.app.settings.AppSettings
import com.smartglasses.app.settings.SpeakOn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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
 * can't play speech, or the stream fails. Each part of an [Utterance] is read by the voice of
 * its own language. Long read-outs ("read all") are rendered and played piece by piece: [say]
 * returns when the first piece starts, the rest follows until it ends or something stops it.
 */
class SpeechOutput(
    private val tts: Voices,
    private val glasses: GlassesSpeaker,
    private val link: SpeechLink,
    private val settings: AppSettings,
    private val scope: CoroutineScope,
) {
    @Volatile var last: Utterance? = null
        private set
    /** The pieces of a long read-out that are still to come. */
    @Volatile private var tail: Job? = null

    val voiceDescription get() = tts.voiceStatus(Lang.EN)

    private fun glassesCanSpeak() =
        link.state.value is LinkState.Connected && link.caps.value?.hasSpeechStream == true

    private val held = MutableStateFlow<Set<String>>(emptySet())

    /**
     * From a critical prompt's question until its answer is settled, other speech waits (an answer still
     * being worked out, "AI ready."): it would talk over the question or into the open mic. The
     * language question does the same; [who] keeps the two apart.
     */
    fun hold(who: String, on: Boolean) { held.update { if (on) it + who else it - who } }

    suspend fun say(u: Utterance, timeline: InteractionTimeline? = null): SpeechResult {
        tail?.cancel()
        val pieces = pieces(u)
        if (pieces.size <= 1) return speak(u, pieces.firstOrNull().orEmpty(), timeline, toEnd = false, ::waitForHold)
        val started = CompletableDeferred<SpeechResult>()
        tail = scope.launch {
            try {
                for ((i, p) in pieces.withIndex()) {
                    val r = speak(u, p, if (i == 0) timeline else null, toEnd = true, ::waitForHold) { where, ms -> started.complete(SpeechResult(where, ms, null)) }
                    started.complete(r)
                    if (r.startedAfterMs == null) break  // stopped, or it can't be spoken
                }
            } finally {
                started.complete(STOPPED)
            }
        }
        return started.await()
    }

    private suspend fun waitForHold(): Boolean { withTimeoutOrNull(if (HOLD_LANGUAGE in held.value) HOLD_LANGUAGE_MAX_MS else HOLD_MAX_MS) { held.first { it.isEmpty() } }; return true }

    /**
     * The critical prompt's question: not held, and returns only once it has finished playing,
     * wherever that is. Skipped if it is no longer [wanted] by the time it is ready to play.
     * [waitTurn]: an ordinary announcement, which must not talk over such a question.
     */
    suspend fun ask(u: Utterance, waitTurn: Boolean = false, wanted: () -> Boolean = { true }): SpeechResult {
        tail?.cancel()
        return speak(u, pieces(u).flatten(), null, toEnd = true, { if (waitTurn) waitForHold(); wanted() })
    }

    /** [gate] runs right before audio would start; false = don't speak after all. */
    private suspend fun speak(
        whole: Utterance, parts: List<SpeechPart>, timeline: InteractionTimeline?, toEnd: Boolean,
        gate: suspend () -> Boolean, onStarted: (String, Long) -> Unit = { _, _ -> },
    ): SpeechResult {
        if (parts.isEmpty()) return NOT_WANTED
        last = whole
        val t0 = SystemClock.elapsedRealtime()
        val want = settings.speakOn.value
        if (want == SpeakOn.PHONE || !glassesCanSpeak()) {
            if (!gate()) return NOT_WANTED
            return phone(parts, t0, timeline, toEnd, if (want != SpeakOn.PHONE) "glasses not available; spoke on the phone" else null, onStarted)
        }
        return try {
            coroutineScope {
                val resampled = parts.map { p -> tts.synthesize(p).let { Resampler.resample(it.samples, it.sampleRate, 16000) } }
                    .let { all -> ShortArray(all.sumOf { it.size }).also { out -> var at = 0; all.forEach { it.copyInto(out, at); at += it.size } } }
                // Small speaker: make speech loud and clear (see SpeechLoudness). The glasses'
                // volume ceiling still applies on top.
                val pcm16 = SpeechLoudness.process(resampled, settings.speechLevel.value)
                timeline?.mark(Stage.TTS_READY)
                if (!gate()) return@coroutineScope NOT_WANTED
                // Only now: speaking on the phone empties the voice engine's queue, and with it anything still being rendered.
                val phoneJob = if (want == SpeakOn.BOTH) async { runCatching { tts.speakOnPhone(parts, toEnd) } } else null
                val startedAt = glasses.play(pcm16, toEnd) { onStarted("glasses", it - t0) }
                timeline?.mark(Stage.PLAY_STARTED, startedAt)
                phoneJob?.await()
                SpeechResult(if (phoneJob != null) "glasses + phone" else "glasses", startedAt - t0, null)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: TtsEngine.SpeechStopped) {
            STOPPED
        } catch (e: Exception) {
            Log.w(TAG, "glasses speech failed, falling back to the phone", e)
            if (!gate()) return NOT_WANTED
            phone(parts, t0, timeline, toEnd, "glasses speech failed (${e.message}); spoke on the phone", onStarted)
        }
    }

    private suspend fun phone(parts: List<SpeechPart>, t0: Long, timeline: InteractionTimeline?, toEnd: Boolean, note: String?, onStarted: (String, Long) -> Unit): SpeechResult = try {
        val ms = tts.speakOnPhone(parts, toEnd) { onStarted("phone", it) }
        timeline?.mark(Stage.TTS_READY, t0 + ms)
        timeline?.mark(Stage.PLAY_STARTED, t0 + ms)
        SpeechResult("phone", if (toEnd) ms else SystemClock.elapsedRealtime() - t0, note)
    } catch (e: TtsEngine.SpeechStopped) {
        STOPPED
    } catch (e: Exception) {
        SpeechResult("nowhere", null, "speech failed: ${e.message}" + (note?.let { "; before that: $it" } ?: ""))
    }

    suspend fun replay(): SpeechResult? = last?.let { say(it) }

    fun stopPhone() { tail?.cancel(); tts.stopPhone() }

    /** Stops speech everywhere (barge-in / Stop button). */
    suspend fun stop() {
        stopPhone()
        if (link.state.value is LinkState.Connected) link.sendCommand(Frames.cmd(Frames.CMD_STOP_PLAYBACK))
    }

    companion object {
        private const val TAG = "SpeechOutput"
        /** Longer than any question + listen window + recognition (the glasses give up after 40 s); only guards against a hold that is never released. */
        private const val HOLD_MAX_MS = 45_000L
        /** [hold]'s name for the language question, which is asked twice and so takes longer. */
        const val HOLD_LANGUAGE = "language"
        private const val HOLD_LANGUAGE_MAX_MS = 100_000L
        private val NOT_WANTED = SpeechResult("nowhere", null, "not needed any more")
        private val STOPPED = SpeechResult("nowhere", null, "stopped by a button press")

        private const val PIECE_CHARS = 350
        /** Text-to-speech calls are kept short: engines reject very long texts, and rendering must not time out. */
        private const val CALL_CHARS = 220

        /** Cuts an utterance into pieces of a few sentences, each played as one stream. Pure. */
        fun pieces(u: Utterance): List<List<SpeechPart>> {
            val calls = u.merged().parts.flatMap { p -> cut(p.text, CALL_CHARS).map { SpeechPart(it, p.lang) } }
            val out = mutableListOf<MutableList<SpeechPart>>()
            for (c in calls) {
                val cur = out.lastOrNull()
                if (cur != null && cur.sumOf { it.text.length } + c.text.length <= PIECE_CHARS) cur += c else out += mutableListOf(c)
            }
            return out
        }

        /** At sentence ends if possible, else at spaces. */
        private fun cut(text: String, max: Int): List<String> {
            val out = mutableListOf<String>()
            var rest = text.trim()
            while (rest.length > max) {
                val head = rest.substring(0, max)
                val at = head.indexOfLast { it in ".!?।" }.takeIf { it > max / 3 }?.plus(1) ?: head.lastIndexOf(' ').takeIf { it > max / 3 } ?: max
                out += rest.substring(0, at).trim()
                rest = rest.substring(at).trim()
            }
            if (rest.isNotEmpty()) out += rest
            return out
        }
    }
}
