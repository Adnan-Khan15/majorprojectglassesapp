package com.smartglasses.app.speech

import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import com.smartglasses.app.audio.Wav
import com.smartglasses.app.lang.Lang
import com.smartglasses.app.lang.SpeechPart
import com.smartglasses.app.settings.AppSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Android's offline TextToSpeech, used two ways: rendered to a WAV for the glasses'
 * speaker (synthesizeToFile), or spoken on the phone. One voice per language, only voices that
 * need no network: English (India) first, then any English; Hindi and Marathi if installed.
 *
 * The app keeps one engine for its whole life, but the TTS service runs in another
 * process and its connection can be lost (the engine is killed or updated); after that,
 * every call returns ERROR (-1). So a refused or failed call shuts the engine down,
 * binds a fresh one and tries once more. The voice is only kept if the engine accepts it.
 */
class TtsEngine(context: Context, private val settings: AppSettings) {
    private val appContext = context.applicationContext
    private val started = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val done = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    /** Phone speech that someone waits for to END: finished, failed or stopped. */
    private val ended = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    @Volatile var voiceDescription: String = "default"
        private set
    @Volatile private var voices: Map<Lang, Voice>? = null

    /** An offline voice for this language. English always works (engine default at worst). */
    fun hasVoice(l: Lang): Boolean = l == Lang.EN || voices?.containsKey(l) == true
    /** e.g. "hi-IN (hi-in-x-hia-local)", or null if there is none. */
    fun voiceName(l: Lang): String? = voices?.get(l)?.let { "${it.locale.toLanguageTag()} (${it.name})" }
    suspend fun awaitVoices() { runCatching { withEngine { } } }
    /** Looks again, e.g. after the user installed a voice. */
    suspend fun refreshVoices() { restart(instance); awaitVoices() }

    /** A failure that a fresh engine may fix. */
    private class TtsFailure(message: String) : Exception(message)

    /** [stopPhone] interrupted the sentence while it was being rendered. Not a fault: don't restart the engine. */
    class SpeechStopped : Exception("speech was stopped")

    private class Instance(val tts: TextToSpeech, val status: CompletableDeferred<Int>) {
        @Volatile var configured = false
    }

    private val listener = object : UtteranceProgressListener() {
        override fun onStart(id: String) { started.remove(id)?.complete(Unit) }
        override fun onDone(id: String) { done.remove(id)?.complete(Unit); ended.remove(id)?.complete(Unit) }
        override fun onStop(id: String, interrupted: Boolean) {
            done.remove(id)?.completeExceptionally(SpeechStopped())
            ended.remove(id)?.complete(Unit)
        }
        @Deprecated("Deprecated in Java")
        override fun onError(id: String) = fail(id, "speech engine error")
        override fun onError(id: String, errorCode: Int) = fail(id, "speech engine error $errorCode")
    }

    @Volatile private var instance: Instance = newInstance()

    private fun newInstance(): Instance {
        val status = CompletableDeferred<Int>()
        val tts = TextToSpeech(appContext) { status.complete(it) }
        tts.setOnUtteranceProgressListener(listener)
        return Instance(tts, status)
    }

    /** Replaces [dead] with a new engine (once, even if several callers notice). */
    private fun restart(dead: Instance) = synchronized(this) {
        if (instance === dead) {
            runCatching { dead.tts.shutdown() }
            instance = newInstance()
        }
    }

    private fun fail(id: String, msg: String) {
        started.remove(id)?.completeExceptionally(TtsFailure(msg))
        done.remove(id)?.completeExceptionally(TtsFailure(msg))
        ended.remove(id)?.complete(Unit)
    }

    private fun engineName(i: Instance) = runCatching { i.tts.defaultEngine }.getOrNull() ?: "unknown engine"

    private suspend fun ready(i: Instance): TextToSpeech {
        val status = withTimeoutOrNull(INIT_TIMEOUT_MS) { i.status.await() }
        if (status != TextToSpeech.SUCCESS) {
            throw TtsFailure(if (status == null) "text-to-speech didn't start" else "text-to-speech failed to start (code $status)")
        }
        if (!i.configured) { chooseVoice(i.tts); i.configured = true }
        i.tts.setSpeechRate(settings.speechRate.value)
        return i.tts
    }

    /** Runs [block] on the current engine; on a [TtsFailure], once more on a fresh engine. */
    private suspend fun <T> withEngine(block: suspend (TextToSpeech) -> T): T {
        val first = instance
        try {
            return block(ready(first))
        } catch (e: TtsFailure) {
            Log.w(TAG, "TTS failed (${e.message}, ${engineName(first)}); restarting the engine and retrying", e)
            restart(first)
        }
        val second = instance
        try {
            return block(ready(second))
        } catch (e: TtsFailure) {
            throw IllegalStateException("${e.message} (${engineName(second)}, after a restart)", e)
        }
    }

    private fun isLanguage(v: Voice, l: Lang) = v.locale.language == l.code || runCatching { v.locale.isO3Language == Locale(l.code).isO3Language }.getOrDefault(false)

    private fun chooseVoice(tts: TextToSpeech) {
        val voices: Set<Voice> = runCatching { tts.voices }.getOrNull().orEmpty()
        fun offline(v: Voice) = !v.isNetworkConnectionRequired &&
            TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in v.features.orEmpty()
        val pick = voices.filter(::offline).let { off ->
            off.firstOrNull { it.locale.language == "en" && it.locale.country == "IN" }
                ?: off.firstOrNull { it.locale.language == "en" && it.locale.country == Locale.getDefault().country }
                ?: off.firstOrNull { it.locale.language == "en" }
        }
        this.voices = buildMap {
            pick?.let { put(Lang.EN, it) }
            for (l in listOf(Lang.HI, Lang.MR)) voices.filter { offline(it) && isLanguage(it, l) }.maxByOrNull { it.quality }?.let { put(l, it) }
        }
        voiceDescription = if (pick != null && tts.setVoice(pick) == TextToSpeech.SUCCESS) {
            "${pick.locale.toLanguageTag()} (${pick.name}, offline)"
        } else {
            // No usable offline English voice, or the engine refused it: let the engine choose.
            val lang = tts.setLanguage(Locale.getDefault()).takeIf { it >= TextToSpeech.LANG_AVAILABLE }?.let { Locale.getDefault() }
                ?: Locale.ENGLISH.also { tts.setLanguage(it) }
            "${lang.toLanguageTag()} (engine default${if (pick != null) "; ${pick.name} was refused" else "; no offline English voice found"})"
        }
        Log.d(TAG, "TTS voice: $voiceDescription")
    }

    /**
     * The voice applies to the next call on the engine, so picking it and making the call are one
     * step: the phone and the glasses may be served at the same time.
     */
    private fun withVoice(tts: TextToSpeech, l: Lang, call: () -> Int): Int = synchronized(voiceLock) {
        val v = voices?.get(l)
        if (v != null) tts.setVoice(v) else if (l == Lang.EN) tts.setLanguage(Locale.ENGLISH)
        call()
    }
    private val voiceLock = Any()

    /** Speaks on the phone, part after part; returns ms until audio actually started. With [toEnd], returns only once it has ended. */
    suspend fun speakOnPhone(parts: List<SpeechPart>, toEnd: Boolean = false, onStarted: (Long) -> Unit = {}): Long {
        if (parts.isEmpty()) return 0
        val t0 = SystemClock.elapsedRealtime()
        var end = CompletableDeferred<Unit>()
        var startedMs = 0L
        withEngine { tts ->
            val id = UUID.randomUUID().toString()
            val last = "$id-${parts.lastIndex}"
            if (toEnd) end = CompletableDeferred<Unit>().also { ended[last] = it }  // new for each attempt
            val onStart = CompletableDeferred<Unit>().also { started["$id-0"] = it }
            var rc = TextToSpeech.SUCCESS
            parts.forEachIndexed { i, p ->
                if (rc == TextToSpeech.SUCCESS) rc = withVoice(tts, p.lang) {
                    tts.speak(p.text, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "$id-$i")
                }
            }
            if (rc != TextToSpeech.SUCCESS) { started.remove("$id-0"); ended.remove(last); throw TtsFailure("Text-to-speech refused the sentence (code $rc)") }
            withTimeoutOrNull(START_TIMEOUT_MS) { onStart.await() }
                ?: run { started.remove("$id-0"); ended.remove(last); throw TtsFailure("phone speech didn't start") }
            startedMs = SystemClock.elapsedRealtime() - t0
            onStarted(startedMs)
        }
        if (toEnd) withTimeoutOrNull(SPEAK_TIMEOUT_MS + parts.sumOf { it.text.length } * MS_PER_CHAR) { end.await() }
        return startedMs
    }

    /** Renders [part] to PCM (engine's own sample rate) without playing it. */
    suspend fun synthesize(part: SpeechPart): Wav.Pcm = withEngine { tts ->
        val id = UUID.randomUUID().toString()
        val file = File(appContext.cacheDir, "tts-$id.wav")
        val finished = CompletableDeferred<Unit>().also { done[id] = it }
        try {
            val rc = withVoice(tts, part.lang) { tts.synthesizeToFile(part.text, Bundle(), file, id) }
            if (rc != TextToSpeech.SUCCESS) { done.remove(id); throw TtsFailure("Text-to-speech couldn't render the sentence (code $rc)") }
            withTimeoutOrNull(SYNTH_TIMEOUT_MS) { finished.await() }
                ?: run { done.remove(id); throw TtsFailure("rendering the sentence timed out") }
            Wav.parse(file.readBytes())
        } finally {
            file.delete()
        }
    }

    fun stopPhone() { runCatching { instance.tts.stop() } }

    companion object {
        private const val TAG = "TtsEngine"
        private const val INIT_TIMEOUT_MS = 5_000L
        private const val START_TIMEOUT_MS = 5_000L
        private const val SYNTH_TIMEOUT_MS = 10_000L
        private const val SPEAK_TIMEOUT_MS = 10_000L
        /** Generous: slow speech rates and Devanagari included. */
        private const val MS_PER_CHAR = 150L
    }
}
