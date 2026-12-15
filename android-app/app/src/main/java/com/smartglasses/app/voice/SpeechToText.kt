package com.smartglasses.app.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.annotation.RequiresApi
import com.smartglasses.app.lang.Lang
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Speech recognition behind one interface, so the STT spike (docs/STT_SPIKE.md)
 * can compare engines on the same recordings and the app can switch by setting.
 */
interface SpeechToText {
    val name: String
    /** Transcribes 16 kHz mono PCM; returns "" if nothing was recognised. */
    suspend fun transcribe(pcm16k: ShortArray, lang: Lang = Lang.EN): String
}

/** The phone's own offline recogniser ([AndroidOnDeviceStt]; a fake in tests). */
interface PhoneRecogniser : SpeechToText {
    val available: Boolean
    fun canRecognise(l: Lang): Boolean
    suspend fun awaitSupport()
}

/** What the phone's own recogniser reports about its offline languages (BCP-47 tags). */
data class RecognitionLanguages(val installed: List<String>, val downloadable: List<String>, val pending: List<String>) {
    private fun List<String>.has(l: Lang) = any { it.equals(l.locale, ignoreCase = true) || it.equals(l.code, ignoreCase = true) }
    fun isInstalled(l: Lang) = installed.has(l) || (l == Lang.EN && installed.any { it.startsWith("en", ignoreCase = true) })
    fun isDownloadable(l: Lang) = downloadable.has(l)
    fun isPending(l: Lang) = pending.has(l)
}

/** Is there plausibly speech in this recording? Decides "I didn't catch that". */
object AudioCheck {
    const val MIN_SPEECH_MS = 300
    const val SILENCE_DBFS = -50f

    fun dbfs(x: ShortArray, n: Int = x.size): Float {
        if (n <= 0) return -96f
        var sum = 0.0
        for (i in 0 until n) sum += x[i].toDouble() * x[i]
        val rms = sqrt(sum / n)
        return if (rms < 1) -96f else (20 * log10(rms / 32768.0)).toFloat()
    }

    /** Loudest 100 ms window, so a short question in a long silent recording still counts. */
    fun peakWindowDbfs(x: ShortArray, rate: Int = 16000): Float {
        val w = rate / 10
        if (x.size < w) return dbfs(x)
        var best = -96f
        var i = 0
        while (i + w <= x.size) { best = maxOf(best, dbfs(x.copyOfRange(i, i + w))); i += w / 2 }
        return best
    }

    fun isSpeechLikely(x: ShortArray, rate: Int = 16000): Boolean =
        x.size * 1000L / rate >= MIN_SPEECH_MS && peakWindowDbfs(x, rate) > SILENCE_DBFS
}

/**
 * Spike B: Android's on-device recogniser, fed our own recording through
 * EXTRA_AUDIO_SOURCE (Android 13+). Offline only (EXTRA_PREFER_OFFLINE + the
 * on-device recogniser), so nothing leaves the phone.
 */
class AndroidOnDeviceStt(private val context: Context) : PhoneRecogniser {
    override val name = "Android on-device"

    override val available: Boolean
        get() = Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    private val _languages = MutableStateFlow<RecognitionLanguages?>(null)
    /** Null until asked, or if the phone's recogniser doesn't tell. */
    val languages: StateFlow<RecognitionLanguages?> = _languages.asStateFlow()
    private val checked = CompletableDeferred<Unit>()

    /** Only if the phone says the language is installed for offline use. English is assumed to work. */
    override fun canRecognise(l: Lang) = l == Lang.EN || (available && _languages.value?.isInstalled(l) == true)

    override suspend fun awaitSupport() { withTimeoutOrNull(SUPPORT_TIMEOUT_MS) { checked.await() } }

    private fun intent(l: Lang) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, l.locale)
        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
    }

    /** Asks the phone which languages it can recognise offline. */
    suspend fun refreshSupport() {
        if (available && Build.VERSION.SDK_INT >= 33) _languages.value = runCatching { querySupport() }
            .onFailure { Log.w("AndroidStt", "couldn't query recognition languages", it) }.getOrNull()
        checked.complete(Unit)
    }

    @RequiresApi(33)
    private suspend fun querySupport(): RecognitionLanguages? {
        val result = CompletableDeferred<RecognitionLanguages?>()
        val recognizer = withContext(Dispatchers.Main) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context).also { r ->
                r.checkRecognitionSupport(intent(Lang.HI), context.mainExecutor, object : RecognitionSupportCallback {
                    override fun onSupportResult(s: RecognitionSupport) {
                        result.complete(RecognitionLanguages(s.installedOnDeviceLanguages, s.supportedOnDeviceLanguages, s.pendingOnDeviceLanguages))
                    }
                    override fun onError(error: Int) { result.complete(null) }
                })
            }
        }
        return try { withTimeoutOrNull(SUPPORT_TIMEOUT_MS) { result.await() } } finally { withContext(Dispatchers.Main) { recognizer.destroy() } }
    }

    /** Asks the phone (not this app) to download its offline recognition for [l]. */
    suspend fun requestDownload(l: Lang) {
        if (!available || Build.VERSION.SDK_INT < 33) return
        withContext(Dispatchers.Main) {
            val r = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            runCatching { r.triggerModelDownload(intent(l)) }.onFailure { Log.w("AndroidStt", "download request failed", it) }
            r.destroy()
        }
    }

    override suspend fun transcribe(pcm16k: ShortArray, lang: Lang): String {
        check(available) { "On-device speech recognition isn't available on this phone" }
        val pipe = ParcelFileDescriptor.createPipe()
        val result = CompletableDeferred<String>()
        return coroutineScope {
            val recognizer = withContext(Dispatchers.Main) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context).apply {
                    setRecognitionListener(object : RecognitionListener {
                        override fun onResults(b: Bundle?) {
                            result.complete(b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty())
                        }
                        override fun onError(error: Int) {
                            // NO_MATCH / SPEECH_TIMEOUT mean "heard nothing", not a failure.
                            if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) result.complete("")
                            else result.completeExceptionally(IllegalStateException("speech recogniser error $error"))
                        }
                        override fun onReadyForSpeech(p: Bundle?) {}
                        override fun onBeginningOfSpeech() {}
                        override fun onRmsChanged(v: Float) {}
                        override fun onBufferReceived(b: ByteArray?) {}
                        override fun onEndOfSpeech() {}
                        override fun onPartialResults(b: Bundle?) {}
                        override fun onEvent(t: Int, b: Bundle?) {}
                    })
                    startListening(intent(lang).apply {
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipe[0])
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, android.media.AudioFormat.ENCODING_PCM_16BIT)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16000)
                    })
                }
            }
            launch(Dispatchers.IO) {
                FileOutputStream(pipe[1].fileDescriptor).use { out ->
                    val bb = ByteBuffer.allocate(pcm16k.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                    pcm16k.forEach { bb.putShort(it) }
                    out.write(bb.array())
                }
                pipe[1].close()  // end of audio
            }
            try {
                withTimeout(20_000) { result.await() }
            } finally {
                withContext(Dispatchers.Main) { recognizer.destroy() }
                runCatching { pipe[0].close() }
            }
        }
    }

    private companion object { const val SUPPORT_TIMEOUT_MS = 4_000L }
}
