package com.smartglasses.app.speech

import android.os.SystemClock
import android.util.Log
import com.smartglasses.app.audio.CreditWindow
import com.smartglasses.app.audio.SpeechFramer
import com.smartglasses.app.ble.Frames
import com.smartglasses.app.ble.GlassesEvent
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Streams 16 kHz speech to the glasses' speaker: IMA ADPCM frames on AUDIO_DOWN,
 * never more than the glasses' credits allow (their 2 s buffer), so nothing is
 * dropped for lack of space. Returns once the glasses report PLAY_STARTED.
 *
 * One stream at a time. A stream that is cancelled half-way is closed with an END frame: the
 * glasses would otherwise go on waiting for the rest, which also blocks their beeps and alerts.
 */
class GlassesSpeaker(private val link: SpeechLink) {
    private val streaming = Mutex()

    /**
     * Returns the phone time (elapsedRealtime) when the glasses reported audio started.
     * With [toEnd], returns only once they report it finished (or was stopped).
     */
    suspend fun play(pcm16k: ShortArray, toEnd: Boolean = false, onStarted: (Long) -> Unit = {}): Long =
        streaming.withLock { stream(pcm16k, toEnd, onStarted) }

    private suspend fun stream(pcm16k: ShortArray, toEnd: Boolean, onStarted: (Long) -> Unit): Long = coroutineScope {
        val caps = link.caps.value ?: error("glasses not connected")
        check(caps.hasSpeechStream) { "these glasses' firmware can't play speech (update it)" }
        val frames = SpeechFramer.frames(pcm16k)
        val firstCredits = caps.ringFrames.takeIf { it > 0 } ?: 16
        val window = CreditWindow(firstCredits)
        // Replacing a stream that is still playing: its last credits and its PLAY_DONE arrive now. The
        // glasses open every stream with the same first credits; what comes before them isn't ours.
        var ours = false
        val allowedFlow = MutableStateFlow(window.allowed)
        val playStarted = CompletableDeferred<Long>()
        val playEnded = CompletableDeferred<Unit>()
        val listener = launch(start = CoroutineStart.UNDISPATCHED) {
            link.events.collect { e ->
                if (e is GlassesEvent.Credits && e.stream == Frames.STREAM_SPEECH && e.allowedSeq == firstCredits) ours = true
                if (e is GlassesEvent.PlayStarted && e.stream == Frames.STREAM_SPEECH) ours = true
                if (ours) when {
                    e is GlassesEvent.Credits && e.stream == Frames.STREAM_SPEECH -> { window.grant(e.allowedSeq); allowedFlow.value = window.allowed }
                    e is GlassesEvent.PlayStarted && e.stream == Frames.STREAM_SPEECH -> SystemClock.elapsedRealtime().let { if (playStarted.complete(it)) onStarted(it) }
                    e is GlassesEvent.PlayDone && e.stream == Frames.STREAM_SPEECH ->
                        if (playStarted.isCompleted) playEnded.complete(Unit)
                        else playStarted.completeExceptionally(IllegalStateException("glasses stopped before playing"))
                }
            }
        }
        var sent = 0
        try {
            val t0 = SystemClock.elapsedRealtime()
            for ((i, f) in frames.withIndex()) {
                if (!window.canSend(i)) {
                    withTimeoutOrNull(CREDIT_TIMEOUT_MS) { allowedFlow.first { window.canSend(i) } }
                        ?: error("the glasses stopped accepting audio (no credits for 5 s)")
                }
                check(link.writeAudioFrame(f)) { "audio write failed (glasses disconnected?)" }
                sent++
            }
            Log.d(TAG, "streamed ${frames.size} frames (${pcm16k.size / 16} ms of speech) in ${SystemClock.elapsedRealtime() - t0} ms")
            val startedAt = withTimeout(PLAY_START_TIMEOUT_MS) { playStarted.await() }
            if (toEnd) withTimeoutOrNull(pcm16k.size / 16 + PLAY_END_MARGIN_MS) { playEnded.await() }
            startedAt
        } finally {
            listener.cancel()
            if (sent in 1 until frames.size) withContext(NonCancellable) {
                link.writeAudioFrame(Frames.packAudio(Frames.AudioHeader(Frames.STREAM_SPEECH, Frames.AUDIO_FLAG_END, sent and 0xFFFF, 0, 0, Frames.CODEC_ADPCM), ByteArray(0)))
            }
        }
    }

    companion object {
        private const val TAG = "GlassesSpeaker"
        private const val CREDIT_TIMEOUT_MS = 5_000L
        private const val PLAY_START_TIMEOUT_MS = 3_000L
        private const val PLAY_END_MARGIN_MS = 3_000L
    }
}
