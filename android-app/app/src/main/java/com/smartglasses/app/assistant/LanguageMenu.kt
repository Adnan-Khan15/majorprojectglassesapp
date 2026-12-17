package com.smartglasses.app.assistant

import android.util.Log
import com.smartglasses.app.ai.SceneDescriber
import com.smartglasses.app.ble.Frames
import com.smartglasses.app.ble.GlassesEvent
import com.smartglasses.app.ble.GlassesLink
import com.smartglasses.app.lang.Lang
import com.smartglasses.app.lang.Languages
import com.smartglasses.app.lang.Phrase
import com.smartglasses.app.lang.Phrases
import com.smartglasses.app.lang.SpeechPart
import com.smartglasses.app.lang.Utterance
import com.smartglasses.app.reading.LanguageMatcher
import com.smartglasses.app.settings.AppSettings
import com.smartglasses.app.speech.SpeechOutput
import com.smartglasses.app.voice.AndroidOnDeviceStt
import com.smartglasses.app.voice.AudioCheck
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** What the language question does next. */
sealed interface LanguageStep {
    data class Chosen(val lang: Lang) : LanguageStep
    /** Nothing recognised: the taps still count for a while. */
    data object WaitForTaps : LanguageStep
    data object AskAgain : LanguageStep
    /** Asked by voice and no answer: everything stays as it is. */
    data object KeepCurrent : LanguageStep
    /** Interrupted: critical alert, disconnected, or picked in the app. */
    data object Ended : LanguageStep
}

/** Decisions of the language question, without any speech or Bluetooth. Pure (LanguageTest). */
class LanguageDialog(private val firstTime: Boolean) {
    private var asked = 1

    fun heard(text: String?): LanguageStep = LanguageMatcher.match(text)?.let { LanguageStep.Chosen(it) } ?: LanguageStep.WaitForTaps
    fun taps(n: Int): LanguageStep = LanguageMatcher.fromTaps(n)?.let { LanguageStep.Chosen(it) } ?: LanguageStep.WaitForTaps
    /** Neither voice nor taps. Repeated once; then English the first time, or no change. */
    fun silence(): LanguageStep = when {
        asked < TIMES -> { asked++; LanguageStep.AskAgain }
        firstTime -> LanguageStep.Chosen(Lang.EN)
        else -> LanguageStep.KeepCurrent
    }

    private companion object { const val TIMES = 2 }
}

/**
 * Asks for the language on the glasses: spoken question in all three languages, then a listen
 * window, with 1 / 2 / 3 taps as the alternative at any moment. While it runs the glasses are in
 * their menu state, so taps only select.
 */
class LanguageMenu(
    private val scope: CoroutineScope,
    private val link: GlassesLink,
    private val speech: SpeechOutput,
    private val settings: AppSettings,
    private val languages: Languages,
    private val describer: SceneDescriber,
    private val androidStt: AndroidOnDeviceStt,
) {
    private var job: Job? = null
    private val audio = Channel<ShortArray?>(Channel.CONFLATED)

    /** The menu's listen window (GlassesMicReceiver). Null = cancelled by a press, or nothing arrived. */
    fun onAudio(pcm: ShortArray?) { audio.trySend(pcm) }

    /** First connection without a language: ask. Tries again after a critical alert or at the next connection. */
    fun onConnected(caps: Frames.Caps) {
        if (settings.languageChosen.value || !caps.hasMenu) return
        start(firstTime = true)
    }

    @Synchronized
    fun start(firstTime: Boolean) {
        if (job?.isActive == true) return
        job = scope.launch {
            var tries = 0
            while (run(firstTime) == Outcome.INTERRUPTED && firstTime && tries++ < 3) {
                delay(RETRY_AFTER_ALERT_MS)
                if (settings.languageChosen.value || link.caps.value?.hasMenu != true) break
            }
        }
    }

    private enum class Outcome { DONE, INTERRUPTED }

    private suspend fun run(firstTime: Boolean): Outcome = coroutineScope {
        languages.ready()
        while (audio.tryReceive().isSuccess) Unit
        val taps = Channel<Int>(Channel.UNLIMITED)
        val ended = Channel<Unit>(Channel.CONFLATED)
        val opened = Channel<Unit>(Channel.CONFLATED)
        val listener = launch(start = CoroutineStart.UNDISPATCHED) {
            link.events.collect { e ->
                if (e is GlassesEvent.Menu) when (e.phase) {
                    Frames.MENU_PHASE_OPEN -> opened.trySend(Unit)
                    Frames.MENU_PHASE_TAPS -> taps.trySend(e.value)
                    Frames.MENU_PHASE_ENDED -> if (e.value != Frames.MENU_END_PHONE) ended.trySend(Unit)
                }
            }
        }
        val gone = launch { link.caps.first { it == null }; ended.trySend(Unit) }
        // Picked in the app meanwhile: the question is settled.
        val before = settings.languageChosen.value to settings.language.value
        val inApp = launch { while (settings.languageChosen.value to settings.language.value == before) delay(200); ended.trySend(Unit) }
        speech.hold(WHO, true)
        var outcome = Outcome.INTERRUPTED
        try {
            if (!link.sendCommand(Frames.cmdMenu(true, MENU_TIMEOUT_S)) || withTimeoutOrNull(OPEN_TIMEOUT_MS) { opened.receive() } == null) {
                return@coroutineScope Outcome.INTERRUPTED
            }
            val dialog = LanguageDialog(firstTime)
            var chosen: Lang? = null
            while (true) {
                val question = async { listenOnce() }
                var step: LanguageStep = select {
                    taps.onReceive { dialog.taps(it) }
                    question.onAwait { dialog.heard(it) }
                    ended.onReceive { LanguageStep.Ended }
                }
                question.cancel()
                if (step == LanguageStep.WaitForTaps) {
                    step = withTimeoutOrNull(TAPS_WAIT_MS) {
                        select<LanguageStep> { taps.onReceive { dialog.taps(it) }; ended.onReceive { LanguageStep.Ended } }
                    } ?: dialog.silence()
                    if (step == LanguageStep.WaitForTaps) step = dialog.silence()
                }
                // "Change language" cut short by a critical alert: say which language it stays, once the alert is over.
                if (step == LanguageStep.Ended && !firstTime && link.caps.value != null && settings.language.value == before.second) step = LanguageStep.KeepCurrent
                when (step) {
                    LanguageStep.Ended -> return@coroutineScope if (settings.languageChosen.value) Outcome.DONE else Outcome.INTERRUPTED
                    is LanguageStep.Chosen -> { chosen = step.lang; break }
                    LanguageStep.KeepCurrent -> break
                    else -> link.sendCommand(Frames.cmdMenu(true, MENU_TIMEOUT_S))  // asking again: a fresh timeout
                }
            }
            outcome = Outcome.DONE
            inApp.cancel()
            withContext(NonCancellable) { link.sendCommand(Frames.cmdMenu(false)) }
            speech.hold(WHO, false)
            if (chosen != null) choose(chosen) else speech.say(Utterance(Phrases.LANGUAGE_SET(languages.voice, nameOf(languages.chosen, languages.voice)), languages.voice))
            outcome
        } finally {
            speech.hold(WHO, false)
            listener.cancel(); gone.cancel(); inApp.cancel()
            if (outcome != Outcome.DONE) withContext(NonCancellable) { link.sendCommand(Frames.cmdMenu(false)) }
        }
    }

    /** Asks, opens the mic once the question has ended, and returns what was heard ("" = nothing). */
    private suspend fun listenOnce(): String {
        speech.ask(question())
        while (audio.tryReceive().isSuccess) Unit
        if (!link.sendCommand(Frames.cmdU8(Frames.CMD_MENU_LISTEN, LISTEN_S))) return ""
        val pcm = withTimeoutOrNull(LISTEN_S * 1000L + AUDIO_MARGIN_MS) { audio.receive() } ?: return ""
        if (!AudioCheck.isSpeechLikely(pcm)) return ""
        return recognise(pcm)
    }

    /** The word may be said in any of the languages, so each available recogniser gets a go until one names a language. */
    private suspend fun recognise(pcm: ShortArray): String {
        var last = ""
        if (androidStt.available) {
            for (l in Lang.entries.filter { androidStt.canRecognise(it) }) {
                last = attempt { androidStt.transcribe(pcm, l) } ?: continue
                if (LanguageMatcher.match(last) != null) break
            }
        } else if (describer.gemmaHearsAudio) {
            last = attempt { describer.transcribeWithGemma(pcm) } ?: ""
        }
        link.log("Language: heard \"$last\"")
        return last
    }

    private suspend fun attempt(block: suspend () -> String): String? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "recognising the language failed", e)
        null
    }

    /** Each language in its own voice; without that voice, in English (which can still say "Hindi"). */
    private fun question(): Utterance {
        fun part(p: Phrase, l: Lang) = if (languages.canSpeak(l)) SpeechPart(p(l), l) else SpeechPart(p(Lang.EN), Lang.EN)
        return Utterance(listOf(part(Phrases.ASK_ENGLISH, Lang.EN), part(Phrases.ASK_HINDI, Lang.HI), part(Phrases.ASK_MARATHI, Lang.MR), part(Phrases.ASK_TAPS, Lang.EN)))
    }

    private fun nameOf(l: Lang, spokenIn: Lang) = if (spokenIn == l) l.native else l.english

    /** Sets the language (glasses, SetupWizard or Settings), confirms it in that language and mentions missing parts once. */
    suspend fun choose(l: Lang) {
        settings.language.set(l)
        settings.languageChosen.set(true)
        languages.ready()
        val v = languages.voice
        var u = Utterance(Phrases.LANGUAGE_SET(v, nameOf(l, v)), v)
        val spoken = settings.missingNoteSpoken(l)
        val notes = languages.missingNotes(l)
        if (notes.isNotEmpty() && !spoken.value) {
            notes.forEach { u += Utterance(it, Lang.EN) }
            spoken.set(true)
        }
        link.log("Language: ${l.english}; voice ${v.english}, recognition ${languages.recognition.english}, answers ${languages.answers.english}")
        speech.say(u)
    }

    private companion object {
        const val TAG = "LanguageMenu"
        const val WHO = SpeechOutput.HOLD_LANGUAGE
        const val LISTEN_S = 5
        const val AUDIO_MARGIN_MS = 4_000L
        const val TAPS_WAIT_MS = 6_000L
        const val OPEN_TIMEOUT_MS = 3_000L
        /** The glasses leave the menu by themselves after this long without us. */
        const val MENU_TIMEOUT_S = 90
        const val RETRY_AFTER_ALERT_MS = 20_000L
    }
}
