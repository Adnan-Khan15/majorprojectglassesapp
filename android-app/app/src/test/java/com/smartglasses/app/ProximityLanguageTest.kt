package com.smartglasses.app

import com.smartglasses.app.ai.AnswerComposer
import com.smartglasses.app.ai.ComposeSettings
import com.smartglasses.app.ai.Prompts
import com.smartglasses.app.ai.YesNo
import com.smartglasses.app.ai.YesNoMatcher
import com.smartglasses.app.assistant.ProximityEffect
import com.smartglasses.app.assistant.ProximityTracker
import com.smartglasses.app.assistant.YesNoRecogniser
import com.smartglasses.app.audio.Wav
import com.smartglasses.app.ble.Frames
import com.smartglasses.app.ble.GlassesEvent
import com.smartglasses.app.ble.LinkState
import com.smartglasses.app.ble.TofReading
import com.smartglasses.app.lang.Lang
import com.smartglasses.app.lang.Languages
import com.smartglasses.app.lang.Phrases
import com.smartglasses.app.lang.SpeechPart
import com.smartglasses.app.lang.Utterance
import com.smartglasses.app.settings.AppSettings
import com.smartglasses.app.speech.GlassesSpeaker
import com.smartglasses.app.speech.SpeechLink
import com.smartglasses.app.speech.SpeechOutput
import com.smartglasses.app.speech.Voices
import com.smartglasses.app.voice.PhoneRecogniser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The tester's report (0.8.0): with proximity on, Hindi and Marathi answers were lost or in the wrong
 * language. The real speech output, speaker stream, language choice and alert flow against a board
 * that behaves like the firmware's speaker.cpp.
 */
class ProximityLanguageTest {
    /** Rings, credits and PLAY_* events as in speaker.cpp: a new START replaces a running stream and reports the old one as stopped. */
    private class Board(private val scope: CoroutineScope) : SpeechLink {
        override val state = MutableStateFlow<LinkState>(LinkState.Connected("glasses", 515))
        override val caps = MutableStateFlow<Frames.Caps?>(Frames.Caps(2, "0.8.1", 0xFFF, 16000, 400, 1, 1, 1, 100, 50, 500, RING, 16, 5, proximityOn = true))
        override val events = MutableSharedFlow<GlassesEvent>(extraBufferCapacity = 256)
        @Volatile var speaking = false
        private var ended = false
        private var written = 0
        private var player: Job? = null

        override suspend fun sendCommand(bytes: ByteArray) = true

        override suspend fun writeAudioFrame(frame: ByteArray): Boolean {
            val (h, data) = Frames.parseAudio(frame)!!
            if (h.isStart) {
                val old = player.takeIf { speaking }
                old?.cancel()
                speaking = true; ended = false; written = 0
                player = scope.launch {
                    if (old != null) { delay(5); events.emit(GlassesEvent.PlayDone(0, Frames.STREAM_SPEECH, 1, 0)) }
                    play()
                }
            }
            if (data.isNotEmpty()) written++
            if (h.isEnd) ended = true
            delay(1)
            return true
        }

        private suspend fun play() {
            events.emit(GlassesEvent.Credits(0, Frames.STREAM_SPEECH, RING))
            while (written < 16 && !ended) delay(1)
            events.emit(GlassesEvent.PlayStarted(0, Frames.STREAM_SPEECH))
            var played = 0
            while (true) {
                if (played < written) { played++; delay(2); if (played % 8 == 0) events.emit(GlassesEvent.Credits(0, Frames.STREAM_SPEECH, played + RING)) }
                else if (ended) break
                else delay(2)  // underrun: silence until more arrives
            }
            speaking = false
            events.emit(GlassesEvent.PlayDone(0, Frames.STREAM_SPEECH, 0, 0))
        }

        private companion object { const val RING = 80 }
    }

    private class FakeVoices : Voices {
        val rendered = mutableListOf<SpeechPart>()
        override fun hasVoice(l: Lang) = true
        override fun voiceStatus(l: Lang) = "fake"
        override suspend fun awaitVoices() = Unit
        override suspend fun synthesize(part: SpeechPart): Wav.Pcm { synchronized(rendered) { rendered += part }; return Wav.Pcm(ShortArray(16000 * 4) { (it % 50 * 100).toShort() }, 16000) }
        override suspend fun speakOnPhone(parts: List<SpeechPart>, toEnd: Boolean, onStarted: (Long) -> Unit): Long = error("must be spoken on the glasses")
        override fun stopPhone() = Unit
    }

    private class FakeStt : PhoneRecogniser {
        override val name = "fake"
        override val available = true
        override fun canRecognise(l: Lang) = true
        override suspend fun awaitSupport() = Unit
        override suspend fun transcribe(pcm16k: ShortArray, lang: Lang) = ""
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val board = Board(scope)
    private val voices = FakeVoices()
    private val settings = AppSettings(fakePrefs(mutableMapOf()))
    private val languages = Languages(settings, voices, FakeStt())
    private val speech = SpeechOutput(voices, GlassesSpeaker(board), board, settings, scope)
    private val tracker = ProximityTracker({ languages.voice })

    private fun test(block: suspend CoroutineScope.() -> Unit) = runBlocking { try { withTimeout(30_000) { block() } } finally { scope.cancel() } }

    /** As ProximityMonitor does it. */
    private fun on(e: GlassesEvent): List<ProximityEffect> = tracker.onEvent(e, 0).also { speech.hold("prompt", tracker.ui.holdSpeech) }

    private fun tapAnswer(l: Lang): Utterance {
        val phrase = when (l) { Lang.EN -> "a blue pen"; Lang.HI -> "एक नीला पेन"; Lang.MR -> "एक निळा पेन" }
        assertEquals(l, languages.answers)
        return Utterance(AnswerComposer.composeDescribe(phrase, TofReading(600, Frames.TOF_FLAG_VALID, 5, 5, 0), ComposeSettings(lang = languages.answers)), languages.answers)
    }

    private fun answerIsTheSame(l: Lang) = test {
        settings.language.set(l)
        val answer = tapAnswer(l)
        assertEquals("glasses", speech.say(answer).where)  // proximity off
        while (board.speaking) delay(5)

        tracker.onCaps(board.caps.value)
        // The photo has been taken, the answer is being worked out, and the alert comes first.
        val ask = on(GlassesEvent.ProxAlert(1, Frames.PROX_ALERT_PROMPT, 200)).filterIsInstance<ProximityEffect.Ask>().single()
        assertEquals(Phrases.CRITICAL_PROMPT(l), ask.text)
        val waiting = async { speech.say(answer) }
        assertEquals("glasses", speech.ask(Utterance(ask.text, languages.voice)).where)
        assertFalse("not over the question or into the open mic", waiting.isCompleted)
        tracker.onAsked(ask.alertId)
        on(GlassesEvent.RecordStart(1, Frames.STREAM_PROX_ANSWER))
        on(GlassesEvent.RecordStop(1, Frames.STREAM_PROX_ANSWER, 160, 1))
        delay(100)
        assertFalse("not before it is known what the wearer wants", board.speaking)
        on(GlassesEvent.ProxAlert(1, Frames.PROX_ALERT_NO_ANSWER, 200))
        val r = waiting.await()
        assertEquals("glasses", r.where)
        assertEquals(null, r.error)
        val parts = voices.rendered.filter { it.text == answer.text }
        assertEquals("rendered the same, by the same voice", listOf(l, l), parts.map { it.lang })
    }

    @Test fun englishAnswerIsTheSameWithProximityOn() = answerIsTheSame(Lang.EN)
    @Test fun hindiAnswerIsTheSameWithProximityOn() = answerIsTheSame(Lang.HI)
    @Test fun marathiAnswerIsTheSameWithProximityOn() = answerIsTheSame(Lang.MR)

    @Test
    fun theYesAndNoOfEachLanguageCount() = test {
        val said = mapOf(Lang.EN to ("yes" to "no"), Lang.HI to ("हाँ" to "नहीं"), Lang.MR to ("हो" to "नको"))
        for ((l, words) in said) for ((word, want) in listOf(words.first to YesNo.YES, words.second to YesNo.NO)) {
            // The phone recognises this language: it is asked in this language first.
            val asked = mutableListOf<Lang>()
            val phone = YesNoRecogniser.Phone({ true }) { x -> asked += x; if (x == l) word else "" }
            assertEquals(word, want, YesNoMatcher.match(YesNoRecogniser.hear(l, phone, preferModel = false, model = null)))
            assertEquals(l, asked.first())
            // It doesn't: the model hears it, and is told the language.
            var told: Lang? = null
            val english = YesNoRecogniser.Phone({ it == Lang.EN }) { if (l == Lang.EN) word else "huh" }
            assertEquals(word, want, YesNoMatcher.match(YesNoRecogniser.hear(l, english, preferModel = l == Lang.EN) { told = it; word }))
            assertEquals(l, told)
        }
    }

    @Test
    fun anEnglishYesAlsoCountsInHindiAndMarathi() = test {
        for (l in listOf(Lang.HI, Lang.MR)) {
            val phone = YesNoRecogniser.Phone({ true }) { if (it == Lang.EN) "yes" else "" }
            assertEquals(YesNo.YES, YesNoMatcher.match(YesNoRecogniser.hear(l, phone, preferModel = true) { error("the phone's recogniser was enough") }))
        }
    }

    @Test
    fun aBrokenOrSlowRecogniserIsNotTheEnd() = test {
        val broken = YesNoRecogniser.Phone({ true }) { if (it == Lang.HI) error("recogniser error 13") else "haan" }
        assertEquals(YesNo.YES, YesNoMatcher.match(YesNoRecogniser.hear(Lang.HI, broken, preferModel = true, model = null)))
        val slow = YesNoRecogniser.Phone({ true }) { if (it == Lang.HI) awaitCancellation() else "haan" }
        assertEquals(YesNo.YES, YesNoMatcher.match(YesNoRecogniser.hear(Lang.HI, slow, preferModel = true, model = null, passMs = 50)))
    }

    /** The cause of the ignored answers: the model was told to write everything down in English. */
    @Test
    fun theModelIsToldWhichLanguageItHears() {
        assertTrue(Prompts.transcribe(Lang.HI).contains("Hindi"))
        assertTrue(Prompts.transcribe(Lang.MR).contains("Marathi"))
        for (l in listOf(Lang.HI, Lang.MR)) {
            assertFalse(Prompts.transcribe(l).contains("in English."))
            assertTrue(Prompts.transcribe(l).contains("Do not translate"))
        }
    }

    /** "Yes" to the prompt takes a photo, which cancels an answer that is being spoken. */
    @Test
    fun theNextAnswerStaysOnTheGlassesAfterOneWasCutOff() = test {
        settings.language.set(Lang.HI)
        val first = launch(Dispatchers.Default) { speech.say(Utterance("पहला जवाब", Lang.HI)) }
        while (!board.speaking) delay(1)
        delay(60)
        first.cancel()  // a new photo arrived; nobody pressed the button, so the glasses weren't told to stop
        val r = speech.say(Utterance("दूसरा जवाब", Lang.HI))
        assertEquals(r.error, "glasses", r.where)
    }

    /** Otherwise the glasses play silence for ever: no more beeps, and no critical alert either. */
    @Test
    fun aCutOffAnswerLeavesTheSpeakerFree() = test {
        val first = launch(Dispatchers.Default) { speech.say(Utterance("पहला जवाब", Lang.HI)) }
        while (!board.speaking) delay(1)
        delay(60)
        first.cancel()
        withTimeout(5_000) { while (board.speaking) delay(5) }
    }

    /** Everything that waited for a prompt starts at the same moment: one after another, not mixed. */
    @Test
    fun twoWaitingSentencesDontBreakEachOther() = test {
        speech.hold("prompt", true)
        val a = async { speech.say(Utterance("एक", Lang.HI)) }
        val b = async { speech.say(Utterance("दोन", Lang.MR)) }
        delay(100)
        speech.hold("prompt", false)
        assertEquals("glasses", a.await().where)
        assertEquals("glasses", b.await().where)
        assertTrue(voices.rendered.map { it.lang }.containsAll(listOf(Lang.HI, Lang.MR)))
    }
}
