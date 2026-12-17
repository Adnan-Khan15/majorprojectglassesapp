package com.smartglasses.app.assistant

import com.smartglasses.app.reading.DosingText
import com.smartglasses.app.reading.IntentMatcher
import com.smartglasses.app.reading.ReadIntent
import com.smartglasses.app.reading.SpokenGuard
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Decides who answers a spoken question while the phone's recogniser and the model work at the
 * same time. If the transcript is a reading, medicine or dose request, the model's answer is
 * cancelled or ignored. An ordinary question is answered as soon as the model is done: it only
 * waits for the transcript when there is a medicine in the photo, the answer sounds like dosing,
 * or the model heard nothing. Pure apart from waiting (QuestionRouterTest).
 */
object QuestionRouter {
    data class Transcript(val intent: ReadIntent, val text: String)
    data class Reply(val heard: String, val answer: String)

    /** [model] is set only when nothing else answers (then [intent] is NONE). It still has to pass SpokenGuard.modelAnswer. */
    data class Decision<T>(val intent: ReadIntent, val heard: String?, val model: T?)

    /**
     * [transcript]: null = the phone couldn't recognise anything. [model]: null = no model on this phone.
     * A failed model only matters if the transcript turns out to be an ordinary question.
     */
    suspend fun <T : Any> route(
        transcript: Deferred<Transcript?>,
        model: Deferred<Result<T?>>?,
        reply: (T) -> Reply,
        medicineInView: suspend () -> Boolean,
        printed: suspend () -> String,
        graceMs: Long,
    ): Decision<T> {
        val early = if (model == null) transcript.await()
            else select { transcript.onAwait { it }; model.onAwait { if (it.isFailure) transcript.await() else null } }
        if (early != null && early.intent != ReadIntent.NONE) {
            model?.cancel()
            return Decision(early.intent, early.text, null)
        }
        val r = model?.await()?.getOrThrow() ?: return Decision(ReadIntent.NONE, (early ?: transcript.await())?.text, null)

        // The model has answered. It may have heard what the phone's recogniser missed, or have been first.
        val (heard, answer) = reply(r)
        val medicine = medicineInView()
        val dosing = DosingText.found(answer)
        var i = IntentMatcher.match(heard, medicine)
        if (i == ReadIntent.NONE && (medicine || dosing || heard.isBlank() || transcript.isCompleted)) {
            i = withTimeoutOrNull(graceMs) { transcript.await() }?.intent ?: ReadIntent.NONE
        }
        // A number about a medicine that isn't printed on it must not be spoken: read the label instead.
        if (i == ReadIntent.NONE && medicine && !SpokenGuard.allows(answer, printed())) i = ReadIntent.MEDICINE
        return Decision(i, heard, r.takeIf { i == ReadIntent.NONE })
    }
}
