package com.smartglasses.app

import com.smartglasses.app.assistant.QuestionRouter
import com.smartglasses.app.assistant.QuestionRouter.Reply
import com.smartglasses.app.assistant.QuestionRouter.Transcript
import com.smartglasses.app.lang.Lang
import com.smartglasses.app.lang.Phrases
import com.smartglasses.app.reading.IntentMatcher
import com.smartglasses.app.reading.ReadIntent
import com.smartglasses.app.reading.SpokenGuard
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The race between the phone's recogniser and the model. The rule that matters: never a dose from the model. */
class QuestionRouterTest {
    private val never = 60_000L

    private fun route(
        said: String?, saidAfter: Long, model: Reply?, modelAfter: Long, medicine: Boolean = false, printed: String = "", grace: Long = 2_000,
        modelFails: Boolean = false,
    ) = runBlocking {
        val t = async { delay(saidAfter); said?.let { Transcript(IntentMatcher.match(it, medicine), it) } }
        val m = async { delay(modelAfter); if (modelFails) Result.failure(IllegalStateException("boom")) else Result.success(model) }
        try { QuestionRouter.route(t, m, { it }, { medicine }, { printed }, grace) } finally { t.cancel(); m.cancel() }
    }

    @Test
    fun readingRequestCancelsTheModel() {
        val d = route("read this", 10, Reply("read this", "It says hello."), never)
        assertEquals(ReadIntent.READ, d.intent)
        assertNull(d.model)
    }

    @Test
    fun doseQuestionIsNeverAnsweredByTheModelEvenIfItIsFirst() {
        // The model heard it right.
        var d = route("how many tablets should I take", 300, Reply("how many tablets should I take", "One is fine."), 10)
        assertEquals(ReadIntent.DOSE, d.intent); assertNull(d.model)
        // The model misheard it, but there is a medicine in view: wait for the transcript.
        d = route("how many should I take", 300, Reply("how many are there", "There is one strip."), 10, medicine = true)
        assertEquals(ReadIntent.DOSE, d.intent); assertNull(d.model)
        // The model misheard it and no medicine was seen, but its answer sounds like dosing: wait for the transcript.
        d = route("how many tablets should I take", 300, Reply("what is this", "Take two tablets twice a day."), 10)
        assertEquals(ReadIntent.DOSE, d.intent); assertNull(d.model)
    }

    /** What would be said if nothing but the model answers. */
    private fun spoken(d: QuestionRouter.Decision<Reply>) = SpokenGuard.modelAnswer(d.model!!.answer, Lang.EN, Lang.EN).text

    @Test
    fun aDosingAnswerIsNeverSpokenWhateverWasHeard() {
        val instead = Phrases.NO_DOSING_FROM_MODEL(Lang.EN)
        // Neither transcript shows a dose question.
        assertEquals(instead, spoken(route(null, 10, Reply("what is this", "Take two tablets twice a day."), 20)))
        // The transcript never comes, and no medicine was seen.
        assertEquals(instead, spoken(route("x", never, Reply("", "Take 1 tablet 3 times a day."), 10, grace = 50)))
        assertEquals(instead, spoken(route("x", never, Reply("where is it", "Five hundred milligrams."), 10, grace = 50)))
    }

    @Test
    fun hindiAndMarathiDosingAnswersAreStoppedToo() {
        for (a in listOf("दिन में दो बार लें।", "दिवसातून तीन वेळा घ्या.", "एक गोली लें।", "दोन गोळ्या घ्या."))
            assertEquals(a, Phrases.NO_DOSING_FROM_MODEL(Lang.EN), spoken(route(null, 10, Reply("यह क्या है", a), 20)))
    }

    @Test
    fun inventedNumberAboutAMedicineIsNotSpoken() {
        val d = route("is this the strong one", 10, Reply("is this the strong one", "Yes, it is 650 mg."), 50, medicine = true, printed = "Paracetamol Tablets 500 mg")
        assertEquals(ReadIntent.MEDICINE, d.intent); assertNull(d.model)
        val ok = route("what colour is this", 10, Reply("what colour is this", "It is white."), 50, medicine = true, printed = "Paracetamol Tablets 500 mg")
        assertNotNull(ok.model)
    }

    @Test
    fun ordinaryQuestionDoesNotWaitForTheTranscript() {
        val t0 = System.nanoTime()
        val d = route("where are my keys", never, Reply("where are my keys", "On the table."), 10)
        assertEquals(ReadIntent.NONE, d.intent)
        assertEquals("On the table.", d.model!!.answer)
        assertTrue("waited for the slow recogniser", (System.nanoTime() - t0) / 1_000_000 < 1_500)
    }

    @Test
    fun ordinaryTranscriptWaitsForTheModel() {
        val d = route("where are my keys", 5, Reply("where are my keys", "On the table."), 100)
        assertNotNull(d.model)
    }

    @Test
    fun aFailingModelDoesNotStopAReadingRequest() {
        assertEquals(ReadIntent.READ, route("read this", 100, null, 5, modelFails = true).intent)
        assertTrue(runCatching { route("where are my keys", 100, null, 5, modelFails = true) }.exceptionOrNull() is IllegalStateException)
    }

    @Test
    fun readingWorksWithoutAModel() = runBlocking {
        val d = QuestionRouter.route<Reply>(CompletableDeferred(Transcript(ReadIntent.EXPIRY, "when does it expire")), null, { it }, { true }, { "" }, 10)
        assertEquals(ReadIntent.EXPIRY, d.intent)
    }
}
