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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Android's offline TextToSpeech, used two ways: rendered to a WAV for the glasses'
 * speaker (synthesizeToFile), or spoken on the phone. One voice per language, only voices that
 * need no network. The phone's default engine is used wherever it has such a voice, Google's for
 * the other languages if it is installed ([VoiceChooser]).
 *
 * The app keeps its engines for its whole life, but a TTS service runs in another
 * process and its connection can be lost (the engine is killed or updated); after that,
 * every call returns ERROR (-1). So a refused or failed call shuts the engines down,
 * binds fresh ones and tries once more.
 */
class TtsEngine(context: Context, private val settings: AppSettings) : Voices {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val started = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val done = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    /** Phone speech that someone waits for to END: finished, failed or stopped. */
    private val ended = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

    /** A failure that a fresh engine may fix. */
    private class TtsFailure(message: String) : Exception(message)

    /** [stopPhone] interrupted the sentence while it was being rendered. Not a fault: don't restart the engine. */
    class SpeechStopped : Exception("speech was stopped")

    private class Instance(val tts: TextToSpeech, val status: CompletableDeferred<Int>) {
        /** Sentences this engine is speaking on the phone or has queued. */
        val onPhone: MutableSet<String> = ConcurrentHashMap.newKeySet()
        @Volatile var voices: Map<String, Voice> = emptyMap()
    }

    /** The engines that are running and who reads what. */
    private class Plan(val main: Instance, val google: Instance?, val listed: List<EngineVoices>, val picks: Map<Lang, VoicePick>) {
        private fun instance(p: VoicePick) = if (google != null && p.engine == VoiceChooser.GOOGLE) google else main
        private fun pick(l: Lang) = picks[l] ?: picks[Lang.EN]
        fun instanceFor(l: Lang): Instance = pick(l)?.let { instance(it) } ?: main
        fun voiceFor(l: Lang): Voice? = pick(l)?.let { instance(it).voices[it.voice.name] }
        val all get() = listOfNotNull(main, google)
    }

    private val listener = object : UtteranceProgressListener() {
        override fun onStart(id: String) { started.remove(id)?.complete(Unit) }
        override fun onDone(id: String) { gone(id); done.remove(id)?.complete(Unit); ended.remove(id)?.complete(Unit) }
        override fun onStop(id: String, interrupted: Boolean) {
            gone(id)
            started.remove(id)?.completeExceptionally(SpeechStopped())
            done.remove(id)?.completeExceptionally(SpeechStopped())
            ended.remove(id)?.complete(Unit)
        }
        @Deprecated("Deprecated in Java")
        override fun onError(id: String) = fail(id, "speech engine error")
        override fun onError(id: String, errorCode: Int) = fail(id, "speech engine error $errorCode")
    }

    private fun gone(id: String) { current?.all?.forEach { it.onPhone -= id } }

    private fun fail(id: String, msg: String) {
        gone(id)
        started.remove(id)?.completeExceptionally(TtsFailure(msg))
        done.remove(id)?.completeExceptionally(TtsFailure(msg))
        ended.remove(id)?.complete(Unit)
    }

    /** [engine] null = the phone's default one. */
    private fun newInstance(engine: String?): Instance {
        val status = CompletableDeferred<Int>()
        val tts = TextToSpeech(appContext, { status.complete(it) }, engine)
        tts.setOnUtteranceProgressListener(listener)
        return Instance(tts, status)
    }

    @Volatile private var main: Instance = newInstance(null)
    @Volatile private var current: Plan? = null
    private val planning = Mutex()

    // ---------------- what this phone can speak ----------------

    /** An offline voice for this language. English is assumed to exist (the engine's default at worst). */
    override fun hasVoice(l: Lang): Boolean = l == Lang.EN || current?.picks?.containsKey(l) == true

    /** For Diagnostics: the engine, and the offline voice or "missing". */
    override fun voiceStatus(l: Lang): String {
        val p = current ?: return "text-to-speech isn't ready"
        val pick = p.picks[l]
        if (pick != null) return "${engineLabel(pick.engine)}, offline voice: ${pick.voice.name}"
        val why = if (VoiceChooser.onlyUnusable(p.listed, l)) " (it only has voices that need the internet or aren't downloaded)" else ""
        return "${p.listed.joinToString(" and ") { engineLabel(it.engine) }}, offline voice: missing$why"
    }

    private fun engineLabel(pkg: String) = runCatching { main.tts.engines.firstOrNull { it.name == pkg }?.label }.getOrNull() ?: pkg

    /** Google's engine is on this phone, whether or not it is the default one. */
    fun googleInstalled(): Boolean = runCatching { main.tts.engines.any { it.name == VoiceChooser.GOOGLE } }.getOrDefault(false)

    /** Returns once the engines have listed their voices (or failed to start). */
    override suspend fun awaitVoices() {
        try { withPlan { } } catch (e: IllegalStateException) {
            if (e is CancellationException) throw e
            Log.w(TAG, "no voices", e)
        }
    }

    /** Looks again, e.g. after the user installed a voice or another engine. */
    suspend fun refreshVoices() { restart(main); awaitVoices() }

    // ---------------- engines ----------------

    /** Replaces the engines with new ones (once, even if several callers notice that [dead] failed). */
    private fun restart(dead: Instance) = synchronized(this) {
        if (main === dead) {
            (current?.all ?: listOf(dead)).forEach { i -> runCatching { i.tts.shutdown() } }
            current = null
            main = newInstance(null)
        }
    }

    private suspend fun start(i: Instance) {
        val status = withTimeoutOrNull(INIT_TIMEOUT_MS) { i.status.await() } ?: throw TtsFailure("text-to-speech didn't start")
        if (status != TextToSpeech.SUCCESS) throw TtsFailure("text-to-speech failed to start (code $status)")
    }

    private fun list(i: Instance, engine: String): EngineVoices {
        val voices = runCatching { i.tts.voices }.getOrNull().orEmpty().filterNotNull()
        i.voices = voices.associateBy { it.name }
        return EngineVoices(engine, voices.map { v ->
            // Samsung's engine uses three-letter codes ("hin", "IND").
            val language = Lang.entries.firstOrNull { l ->
                v.locale.language == l.code || v.locale.language == Locale(l.code).isO3Language
            }?.code ?: v.locale.language
            val country = if (v.locale.country == "IND") "IN" else v.locale.country
            VoiceInfo(v.name, language, country, v.isNetworkConnectionRequired,
                TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED in v.features.orEmpty(), v.quality)
        })
    }

    /** Google's engine next to the default one; null if it doesn't start, the other languages must still work. */
    private suspend fun startGoogle(): Instance? {
        val g = newInstance(VoiceChooser.GOOGLE)
        return try {
            start(g)
            g
        } catch (e: TtsFailure) {
            Log.w(TAG, "Google's engine didn't start", e)
            runCatching { g.tts.shutdown() }
            null
        }
    }

    private suspend fun plan(): Plan = planning.withLock {
        val m = main
        val p = current?.takeIf { it.main === m } ?: makePlan(m)
        p.all.forEach { it.tts.setSpeechRate(settings.speechRate.value) }
        p
    }

    private suspend fun makePlan(m: Instance): Plan {
        start(m)
        val default = list(m, runCatching { m.tts.defaultEngine }.getOrNull() ?: "default engine")
        val installed = runCatching { m.tts.engines.map { it.name } }.getOrDefault(emptyList())
        val google = if (VoiceChooser.needsGoogle(default, installed)) startGoogle() else null
        val extra = google?.let { list(it, VoiceChooser.GOOGLE) }
        val made = Plan(m, google, listOfNotNull(default, extra), VoiceChooser.choose(default, extra, Locale.getDefault().country))
        val stale = synchronized(this) { (main !== m).also { if (!it) current = made } }
        if (stale) {
            google?.tts?.shutdown()
            throw TtsFailure("text-to-speech was restarted")
        }
        Log.d(TAG, "voices: " + made.picks.entries.joinToString { "${it.key.code}=${it.value.engine}/${it.value.voice.name}" })
        return made
    }

    /** Runs [block]; on a [TtsFailure], once more on fresh engines. */
    private suspend fun <T> withPlan(block: suspend (Plan) -> T): T {
        val first = main
        try {
            return block(plan())
        } catch (e: TtsFailure) {
            Log.w(TAG, "TTS failed (${e.message}); restarting the engines and retrying", e)
            restart(first)
        }
        try {
            return block(plan())
        } catch (e: TtsFailure) {
            throw IllegalStateException("${e.message} (after a restart)", e)
        }
    }

    private val voiceLock = Any()

    /**
     * The voice applies to the next call on the engine, so picking it and making the call are one
     * step: the phone and the glasses may be served at the same time.
     */
    private fun withVoice(p: Plan, l: Lang, call: (TextToSpeech) -> Int): Int = synchronized(voiceLock) {
        val tts = p.instanceFor(l).tts
        val v = p.voiceFor(l)
        if (v != null) {
            if (tts.setVoice(v) != TextToSpeech.SUCCESS) throw TtsFailure("the voice ${v.name} was refused")
        } else {
            // The engine listed no offline English voice: its own default English, but never over the network.
            tts.setLanguage(Locale.ENGLISH)
            if (runCatching { tts.voice?.isNetworkConnectionRequired }.getOrNull() == true) throw TtsFailure("no offline English voice on this phone")
        }
        call(tts)
    }

    // ---------------- speaking ----------------

    /** The sentence being spoken, if its parts need different engines. */
    @Volatile private var mixed: Job? = null

    /** Speaks on the phone, part after part; returns ms until audio actually started. With [toEnd], returns only once it has ended. */
    override suspend fun speakOnPhone(parts: List<SpeechPart>, toEnd: Boolean, onStarted: (Long) -> Unit): Long {
        if (parts.isEmpty()) return 0
        mixed?.cancel()
        awaitVoices()
        val runs = VoiceChooser.runs(parts) { current?.instanceFor(it.lang) }
        if (runs.size == 1) return speakRun(parts, toEnd, onStarted)
        val begun = CompletableDeferred<Long>()
        val job = scope.launch {
            try {
                runs.forEachIndexed { i, run ->
                    speakRun(run, toEnd = true) { ms -> if (i == 0) { onStarted(ms); begun.complete(ms) } }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!begun.completeExceptionally(e)) Log.w(TAG, "the rest of the sentence wasn't spoken", e)
            }
        }
        job.invokeOnCompletion { begun.completeExceptionally(SpeechStopped()) }  // stopped before it began
        mixed = job
        val ms = begun.await()
        if (toEnd) job.join()
        return ms
    }

    /** [parts] that one engine reads. */
    private suspend fun speakRun(parts: List<SpeechPart>, toEnd: Boolean, onStarted: (Long) -> Unit): Long {
        val t0 = SystemClock.elapsedRealtime()
        var end = CompletableDeferred<Unit>()
        var startedMs = 0L
        withPlan { p ->
            val engine = p.instanceFor(parts[0].lang)
            // QUEUE_FLUSH only empties this engine's own queue.
            p.all.filter { it !== engine && it.onPhone.isNotEmpty() }.forEach { it.onPhone.clear(); it.tts.stop() }
            val id = UUID.randomUUID().toString()
            val last = "$id-${parts.lastIndex}"
            if (toEnd) end = CompletableDeferred<Unit>().also { ended[last] = it }  // new for each attempt
            val onStart = CompletableDeferred<Unit>().also { started["$id-0"] = it }
            try {
                parts.forEachIndexed { i, part ->
                    val rc = withVoice(p, part.lang) { tts ->
                        engine.onPhone += "$id-$i"
                        tts.speak(part.text, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "$id-$i")
                    }
                    if (rc != TextToSpeech.SUCCESS) throw TtsFailure("Text-to-speech refused the sentence (code $rc)")
                }
                withTimeoutOrNull(START_TIMEOUT_MS) { onStart.await() } ?: throw TtsFailure("phone speech didn't start")
            } catch (e: TtsFailure) {
                started.remove("$id-0")
                ended.remove(last)
                throw e
            }
            startedMs = SystemClock.elapsedRealtime() - t0
            onStarted(startedMs)
        }
        if (toEnd) withTimeoutOrNull(SPEAK_TIMEOUT_MS + parts.sumOf { it.text.length } * MS_PER_CHAR) { end.await() }
        return startedMs
    }

    /** Counts [stopPhone]: a rendering that was interrupted without one was only in another sentence's way. */
    private val stops = AtomicInteger()

    /**
     * Renders [part] to PCM (engine's own sample rate) without playing it. Phone speech in the same or the
     * other engine can throw it out of the queue; then it is rendered again.
     */
    override suspend fun synthesize(part: SpeechPart): Wav.Pcm {
        val before = stops.get()
        repeat(2) {
            try { return render(part) } catch (e: SpeechStopped) { if (stops.get() != before) throw e }
        }
        return render(part)
    }

    private suspend fun render(part: SpeechPart): Wav.Pcm = withPlan { p ->
        val id = UUID.randomUUID().toString()
        val file = File(appContext.cacheDir, "tts-$id.wav")
        val finished = CompletableDeferred<Unit>().also { done[id] = it }
        try {
            val rc = withVoice(p, part.lang) { it.synthesizeToFile(part.text, Bundle(), file, id) }
            if (rc != TextToSpeech.SUCCESS) throw TtsFailure("Text-to-speech couldn't render the sentence (code $rc)")
            withTimeoutOrNull(SYNTH_TIMEOUT_MS) { finished.await() } ?: throw TtsFailure("rendering the sentence timed out")
            Wav.parse(file.readBytes())
        } finally {
            done.remove(id)
            file.delete()
        }
    }

    override fun stopPhone() {
        stops.incrementAndGet()
        mixed?.cancel()
        (current?.all ?: listOf(main)).forEach { i -> i.onPhone.clear(); runCatching { i.tts.stop() } }
    }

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
