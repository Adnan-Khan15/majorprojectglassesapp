package com.smartglasses.app.assistant

import com.smartglasses.app.ai.YesNo
import com.smartglasses.app.ai.YesNoMatcher
import com.smartglasses.app.lang.Lang
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

/**
 * Recognises the answer to a critical prompt. In Hindi and Marathi the phone's own recogniser goes
 * first: in the chosen language, then in English ("yes" always works). The model is the backup. It
 * answers one request at a time, so it may still be busy with a question, and the glasses only wait
 * 12 s. In English the recogniser from Settings is used. Pure apart from waiting.
 */
object YesNoRecogniser {
    class Phone(val canRecognise: (Lang) -> Boolean, val transcribe: suspend (Lang) -> String)

    /** [phone] / [model]: null = not on this phone. Returns what was heard ("" = nothing); throws if every recogniser failed. */
    suspend fun hear(chosen: Lang, phone: Phone?, preferModel: Boolean, passMs: Long = PASS_MS, model: (suspend (Lang) -> String)?): String {
        val onPhone = if (phone == null) emptyList() else listOf(chosen, Lang.EN).distinct().filter(phone.canRecognise).map { l ->
            suspend { withTimeout(passMs) { phone.transcribe(l) } }
        }
        val byModel = if (model == null) emptyList() else listOf(suspend { model(chosen) })
        val passes = if (chosen != Lang.EN) onPhone + byModel else if (preferModel) byModel.ifEmpty { onPhone } else onPhone.ifEmpty { byModel }
        check(passes.isNotEmpty()) { "No speech recogniser available on this phone" }
        var heard: String? = null
        var failure: Exception? = null
        for (pass in passes) {
            try {
                val text = pass()
                if (YesNoMatcher.match(text) != YesNo.UNKNOWN) return text
                if (heard.isNullOrBlank()) heard = text
            } catch (e: TimeoutCancellationException) {
                failure = e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = e
            }
        }
        return heard ?: throw IllegalStateException("every recogniser failed: ${failure?.message}", failure)
    }

    /** A yes or no is short. Two of these and the model must fit into ProximityMonitor's limit. */
    private const val PASS_MS = 3_500L
}
