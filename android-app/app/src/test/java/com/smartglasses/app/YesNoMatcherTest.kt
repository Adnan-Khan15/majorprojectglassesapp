package com.smartglasses.app

import com.smartglasses.app.ai.AnswerComposer
import com.smartglasses.app.ai.YesNo
import com.smartglasses.app.ai.YesNoMatcher
import org.junit.Assert.assertEquals
import org.junit.Test

/** The spoken answer to "Want to know what it is?" (critical proximity prompt). */
class YesNoMatcherTest {
    private fun check(want: YesNo, vararg heard: String?) = heard.forEach { assertEquals("\"$it\"", want, YesNoMatcher.match(it)) }

    @Test
    fun everyListedWordMatchesOnItsOwnInAnyCase() {
        YesNoMatcher.YES.forEach { check(YesNo.YES, it, it.uppercase(), " $it. ") }
        YesNoMatcher.NO.forEach { check(YesNo.NO, it, it.uppercase(), "$it!") }
    }

    @Test
    fun theAgreedWordsAreInTheList() {
        check(YesNo.YES, "yes", "yeah", "yep", "ok", "okay", "sure", "show", "what", "what is it", "describe", "haan", "ha", "ho")
        check(YesNo.NO, "no", "nope", "ignore", "leave it", "nahi", "nako")
    }

    @Test
    fun hindiAndMarathiInEitherScript() {
        check(YesNo.YES, "Haan", "haan, batao", "हाँ", "हां बताओ", "हो", "Ho, sang")
        check(YesNo.NO, "Nahi", "nahi chahiye", "नहीं", "नाही", "नको", "Nako re")
    }

    @Test
    fun sentences() {
        check(YesNo.YES, "Yes, what is that?", "yes what is that", "What's that?", "Okay, show me.", "Please describe it")
        check(YesNo.NO, "No thanks.", "no, thank you", "Please ignore it", "Just leave it.")
    }

    @Test
    fun aRefusalWinsOverAYesWord() = check(YesNo.NO, "ok, leave it", "no, it's okay", "what? no")

    @Test
    fun onlyWholeWordsCount() =
        check(YesNo.UNKNOWN, "I know", "nothing", "now", "hot", "hat", "shower", "yesterday", "notice", "somewhat", "leave", "it")

    @Test
    fun silenceAndUnrelatedSpeechAreUnknown() = check(YesNo.UNKNOWN, null, "", "   ", "...", "the traffic is heavy today", "🙂")

    /** Why the mic must only open after the question has finished: hearing it would count as a yes. */
    @Test
    fun theQuestionItselfContainsAYesWord() = check(YesNo.YES, AnswerComposer.criticalPrompt())
}
