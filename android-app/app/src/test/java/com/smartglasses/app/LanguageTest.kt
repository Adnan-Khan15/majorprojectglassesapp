package com.smartglasses.app

import com.smartglasses.app.ai.AiAnswer
import com.smartglasses.app.ai.AnswerComposer
import com.smartglasses.app.ai.ComposeSettings
import com.smartglasses.app.ai.Confidence
import com.smartglasses.app.ai.Found
import com.smartglasses.app.assistant.LanguageDialog
import com.smartglasses.app.assistant.LanguageStep
import com.smartglasses.app.lang.Lang
import com.smartglasses.app.lang.OutputLanguage
import com.smartglasses.app.lang.Script
import com.smartglasses.app.lang.SpeechPart
import com.smartglasses.app.lang.Utterance
import com.smartglasses.app.reading.LanguageMatcher
import com.smartglasses.app.speech.SpeechOutput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LanguageTest {
    // ---- choosing ----

    @Test
    fun languageNamesInEitherScript() {
        for (s in listOf("English", "I want english please", "इंग्लिश", "अंग्रेज़ी", "इंग्रजी")) assertEquals(s, Lang.EN, LanguageMatcher.match(s))
        for (s in listOf("Hindi", "हिंदी", "हिन्दी", "hindi bolo")) assertEquals(s, Lang.HI, LanguageMatcher.match(s))
        for (s in listOf("Marathi", "मराठी", "marati")) assertEquals(s, Lang.MR, LanguageMatcher.match(s))
        for (s in listOf("", "yes", "Hindi or Marathi", null)) assertNull("$s", LanguageMatcher.match(s))
    }

    @Test
    fun oneTwoThreeTaps() {
        assertEquals(listOf(null, Lang.EN, Lang.HI, Lang.MR, null), (0..4).map { LanguageMatcher.fromTaps(it) })
    }

    @Test
    fun firstTimeAsksTwiceThenEnglish() {
        val d = LanguageDialog(firstTime = true)
        assertEquals(LanguageStep.WaitForTaps, d.heard(""))
        assertEquals(LanguageStep.AskAgain, d.silence())
        assertEquals(LanguageStep.WaitForTaps, d.heard("mumble"))
        assertEquals(LanguageStep.Chosen(Lang.EN), d.silence())
    }

    @Test
    fun changingLaterKeepsTheLanguageOnSilence() {
        val d = LanguageDialog(firstTime = false)
        assertEquals(LanguageStep.AskAgain, d.silence())
        assertEquals(LanguageStep.KeepCurrent, d.silence())
    }

    @Test
    fun voiceOrTapsChooseAtAnyPoint() {
        assertEquals(LanguageStep.Chosen(Lang.MR), LanguageDialog(true).heard("मराठी"))
        assertEquals(LanguageStep.Chosen(Lang.HI), LanguageDialog(true).taps(2))
        assertEquals(LanguageStep.WaitForTaps, LanguageDialog(true).taps(0))
    }

    // ---- is the model's reply in the language it was asked for? ----

    @Test
    fun replyLanguageCheck() {
        assertTrue(OutputLanguage.ok("एक नीला पेन जिस पर Pentel लिखा है", Lang.HI, "hi"))
        assertTrue(OutputLanguage.ok("एक निळा पेन ज्यावर Pentel लिहिलं आहे", Lang.MR, "mr"))
        assertFalse("English instead", OutputLanguage.ok("a blue pen with Pentel written on it", Lang.HI, "en"))
        assertFalse("transliterated", OutputLanguage.ok("ek neela pen", Lang.HI, "hi"))
        assertFalse("Hindi instead of Marathi", OutputLanguage.ok("मेज़ पर एक नीला पेन रखा हुआ है और पास में चाबी है", Lang.MR, "hi"))
        assertFalse("empty", OutputLanguage.ok("", Lang.HI, null))
        assertFalse("broken characters", OutputLanguage.ok("एक नी�ला पेन", Lang.HI, "hi"))
        assertFalse("loop", OutputLanguage.ok("पेन पेन पेन पेन पेन पेन", Lang.HI, "hi"))
        assertFalse("other script", OutputLanguage.ok("নীল কলম टेबल", Lang.HI, null))
    }

    @Test
    fun quotedPrintDoesNotCountAgainstTheLanguage() {
        // Rejected on the tester's phone (0.9.1, 2026-12-17) and redone in English: the English is the mug's print.
        assertTrue(OutputLanguage.ok("एक पांढरा कप ज्यावर \"Father You're the GREATEST World's Best\" असे लिहिलेले आहे.", Lang.MR, "mr"))
        assertTrue(OutputLanguage.ok("एक सफ़ेद मग जिस पर “Father You're the GREATEST World's Best” लिखा है।", Lang.HI, "hi"))
        assertFalse("only a quote is left", OutputLanguage.ok("\"a white mug with World's Best printed on it\"", Lang.MR, "en"))
        assertFalse("English around a quote", OutputLanguage.ok("a white mug that says \"पिता\"", Lang.HI, "en"))
        assertFalse("an apostrophe is not a quote", OutputLanguage.ok("a mug that's white and it's big", Lang.MR, "en"))
    }

    // ---- the safety rules hold in every language ----

    private fun say(answer: String, l: Lang) = AnswerComposer.composeAnswer(AiAnswer("", "", Found.YES, null, answer, Confidence.HIGH), null, ComposeSettings(lang = l))

    @Test
    fun neverSaysItIsSafeInHindiOrMarathi() {
        val hi = listOf("सड़क साफ है, आप पार कर सकते हैं।", "यह सुरक्षित है।", "रास्ता खाली है।", "आप जा सकते हैं।", "सीढ़ियाँ साफ़ हैं।")
        for (s in hi) assertEquals(s, "यह बताना मुमकिन नहीं कि यह सुरक्षित है या नहीं।", say(s, Lang.HI))
        val mr = listOf("रस्ता मोकळा आहे, तुम्ही ओलांडू शकता.", "हे सुरक्षित आहे.", "तुम्ही जाऊ शकता.")
        for (s in mr) assertEquals(s, "हे सुरक्षित आहे की नाही हे सांगता येत नाही.", say(s, Lang.MR))
    }

    @Test
    fun modelDistancesAreDroppedInHindiAndMarathi() {
        assertEquals("चाबी मेज़ पर है।", say("चाबी मेज़ पर है। वह 40 सेंटीमीटर दूर है।", Lang.HI))
        assertEquals("चावी टेबलावर आहे.", say("चावी टेबलावर आहे. ती ४० सेमी लांब आहे.", Lang.MR))
    }

    // ---- one voice per script ----

    @Test
    fun printedTextIsCutWhereTheScriptChanges() {
        assertEquals(listOf(SpeechPart("Crocin 500 mg", Lang.EN), SpeechPart("दिन में 2 बार", Lang.HI)), Script.split("Crocin 500 mg दिन में 2 बार", Lang.HI))
        assertEquals(listOf(SpeechPart("500", Lang.EN)), Script.split("500", Lang.MR))
    }

    @Test
    fun languageTagOfALine() {
        assertEquals(Lang.EN, Script.tag("Paracetamol Tablets", "hi", Lang.HI))
        assertEquals(Lang.MR, Script.tag("हे औषध मुलांपासून दूर ठेवा", "mr", Lang.HI))
        assertEquals(Lang.MR, Script.tag("गोळी जेवणानंतर घ्या आणि पाणी प्या", null, Lang.EN))
        assertEquals(Lang.HI, Script.tag("खाने के बाद लें", null, Lang.MR))
    }

    @Test
    fun longReadOutIsCutWithoutLosingWords() {
        val text = (1..200).joinToString(" ") { if (it % 9 == 0) "word$it." else "word$it" }
        val u = Utterance(listOf(SpeechPart(text, Lang.EN), SpeechPart("शेवटचं वाक्य", Lang.MR)))
        val pieces = SpeechOutput.pieces(u)
        assertTrue(pieces.size > 2)
        assertTrue(pieces.all { p -> p.sumOf { it.text.length } <= 350 })
        assertEquals(u.text, pieces.flatten().joinToString(" ") { it.text })
        assertEquals(Lang.MR, pieces.last().last().lang)
    }
}
