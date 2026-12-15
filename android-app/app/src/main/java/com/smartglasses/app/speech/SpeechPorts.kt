package com.smartglasses.app.speech

import com.smartglasses.app.audio.Wav
import com.smartglasses.app.ble.Frames
import com.smartglasses.app.ble.GlassesEvent
import com.smartglasses.app.ble.LinkState
import com.smartglasses.app.lang.Lang
import com.smartglasses.app.lang.SpeechPart
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/** What speech needs from the phone's voices ([TtsEngine]; a fake in tests). */
interface Voices {
    fun hasVoice(l: Lang): Boolean
    fun voiceStatus(l: Lang): String
    suspend fun awaitVoices()
    suspend fun synthesize(part: SpeechPart): Wav.Pcm
    suspend fun speakOnPhone(parts: List<SpeechPart>, toEnd: Boolean = false, onStarted: (Long) -> Unit = {}): Long
    fun stopPhone()
}

/** What speech needs from the glasses (GlassesLink; a fake board in tests). */
interface SpeechLink {
    val state: StateFlow<LinkState>
    val caps: StateFlow<Frames.Caps?>
    val events: SharedFlow<GlassesEvent>
    suspend fun sendCommand(bytes: ByteArray): Boolean
    suspend fun writeAudioFrame(frame: ByteArray): Boolean
}
