package com.smartglasses.app

import com.smartglasses.app.ai.AnswerComposer
import com.smartglasses.app.lang.Lang
import com.smartglasses.app.lang.Phrases
import com.smartglasses.app.reading.DosingText
import com.smartglasses.app.reading.IntentMatcher
import com.smartglasses.app.reading.ReadIntent
import com.smartglasses.app.reading.SpokenGuard
import com.smartglasses.app.settings.Units
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every answer from the model passes SpokenGuard.modelAnswer before it is spoken: no dosing content, in any language. */
class DosingGuardTest {
    private fun blocked(vararg s: String) = s.forEach { assertTrue("not blocked: $it", DosingText.found(it)) }
    private fun allowed(vararg s: String) = s.forEach { assertFalse("wrongly blocked: $it", DosingText.found(it)) }

    @Test
    fun englishAmounts() = blocked(
        "It is 500 mg.", "It says 500mg on the box.", "About 2.5 ml.", "A 50 mcg inhaler.", "Use 5 g of the cream.", "Inject 10 units.", "It's 400 IU.",
        "One tablet.", "You can have two paracetamol tablets.", "Two of these pills.", "1 capsule", "3 drops in each eye.", "Two eye drops.", "One drop.", "Two puffs.",
        "five hundred milligrams", "Ten millilitres of syrup.", "Half a tablet, or half tablet.", "One teaspoon.", "a five-hundred-milligram tablet", "twenty units",
    )

    @Test
    fun englishHowOftenAndTake() = blocked(
        "Three times a day.", "Use it twice daily.", "Once a day.", "3 times per day", "Every 6 hours.", "every six hours", "Every 4 to 6 hours.", "every few hours", "8 hourly",
        "The dosage is on the back.", "That is a high dose.", "Take 2.", "Take one now.", "You should take two.", "Take up to four.", "Take the tablet with water.",
        "Take it after food.", "The label says 1-0-1.", "Swallow one.", "Take one tablet twice a day.", "It is used three times a day.",
    )

    @Test
    fun hindi() = blocked(
        "यह 500 मिग्रा है।", "५०० मि.ग्रा.", "500 एमजी", "पाँच सौ मिलीग्राम", "ढाई मिली", "दस मिलीलीटर सिरप", "5 ग्राम", "दस यूनिट", "एक गोली", "दो गोलियाँ", "दो पैरासिटामोल गोलियां",
        "तीन बूँदें", "दो बूंद", "दो पफ", "एक कैप्सूल", "आधी टैबलेट", "डेढ़ गोली", "दिन में तीन बार", "दिन में ३ बार लें।", "रोज दो बार", "दो बार रोज", "हर छह घंटे में", "हर 6 घंटे बाद",
        "हर चार से छह घंटे", "सही खुराक क्या है", "दवा की मात्रा ज़्यादा है", "एक लें।", "दो चम्मच लें", "गोली खाने के बाद लें", "गोली लीजिए।", "दो लीजिए",
    )

    @Test
    fun marathi() = blocked(
        "हे 500 मिग्रॅ आहे.", "500 मिलिग्रॅम", "५०० मिलीग्रॅम", "पाचशे मिलिग्रॅम", "अडीच मिली", "पाच ग्रॅम", "दहा युनिट", "एक गोळी", "दोन गोळ्या", "दोन गोळ्यांचा", "अर्धी गोळी", "दीड गोळी",
        "तीन थेंब", "दोन पफ", "एक कॅप्सूल", "एक टॅबलेट", "दिवसातून तीन वेळा", "दिवसातून ३ वेळा", "रोज दोन वेळा", "दर सहा तासांनी", "दर 8 तासांनी", "योग्य डोस", "औषधाची मात्रा जास्त आहे",
        "एक घ्या.", "दोन घ्याव्यात.", "दोन चमचे घ्या", "गोळी जेवणानंतर घ्या",
    )

    @Test
    fun ordinaryAnswersPass() = allowed(
        "About 2 metres away.", "It's about 2 metres away.", "There are 3 people.", "Three people are sitting at a table.", "Two men and one woman.", "There are two pens.", "It is a white box of tablets.",
        "A person holding a tablet computer.", "Three people with tablets.", "The bus number is 42.", "The clock shows ten past five.", "It is 5:30.", "Room 12, second floor.", "It costs 50 rupees.",
        "Take two steps forward.", "Take 3 steps to your left.", "Take one small step left.", "Take a seat.", "Take the second door.", "It takes 5 minutes.", "There is a 3 foot drop ahead.", "One drop ahead, be careful.",
        "A 5G router.", "One mug is on the left.", "Four green bags.", "A pill bottle is next to the glass.", "Two pillows on the bed.", "Two gates.", "The date is 12-05-2026.", "The date is 1-2-2026.",
        "The keys are on the table.", "I can't give dosing advice.", "The sign says open every day.", "Once you pass the door, turn left.", "The train leaves in two hours.", "One dog. Tablets are on the table.",
    )

    @Test
    fun ordinaryHindiAndMarathiAnswersPass() = allowed(
        "लगभग 2 मीटर दूर।", "यहाँ तीन लोग हैं।", "मेज़ पर दो पेन हैं।", "दो गोल मेज़ हैं।", "एक आदमी गोली का डिब्बा पकड़े है।", "दो कदम आगे लें।", "एक कदम बाईं ओर लें।", "बस नंबर 42 है।",
        "घड़ी में पाँच बजे हैं।", "एक प्लेट में खाना है।", "पानी की बोतल मेज पर है।", "दो घंटे बाद ट्रेन है।",
        "सुमारे 2 मीटर अंतरावर.", "तिथे तीन लोक आहेत.", "टेबलावर दोन पेन आहेत.", "दोन पावले पुढे घ्या.", "एक गोल टेबल आहे.", "एक माणूस आणि दोन मुलं आहेत.", "चाव्या टेबलावर आहेत.", "दोन चमचे टेबलावर आहेत.",
    )

    /** The sensor's own distances are added before the guard runs: they must never trip it. */
    @Test
    fun noSpokenDistanceIsBlocked() {
        for (l in Lang.entries) for (u in Units.entries) for (mm in 10..1200 step 5) allowed(AnswerComposer.formatDistance(mm, u, l))
        for (l in Lang.entries) allowed(Phrases.ON_LEFT(l), Phrases.ON_RIGHT(l), Phrases.ABOVE(l), Phrases.BELOW(l), Phrases.NO_DISTANCE(l), Phrases.CANT_TELL_SAFE(l), Phrases.NOT_SURE(l))
    }

    @Test
    fun theReplacementIsInTheUsersLanguage() {
        for (l in Lang.entries) {
            // Even when the model had fallen back to English.
            val u = SpokenGuard.modelAnswer("Take two tablets.", Lang.EN, l)
            assertEquals(Phrases.NO_DOSING_FROM_MODEL(l), u.text)
            assertEquals(l, u.parts.single().lang)
            // The words it tells the wearer to say really start the reader.
            assertEquals(ReadIntent.READ, IntentMatcher.match(u.text.substringAfter('"').substringBefore('"')))
        }
        assertEquals("I can't give dosing advice. Hold and say \"read this\" to hear what's printed on the label.", Phrases.NO_DOSING_FROM_MODEL(Lang.EN))
        val ok = SpokenGuard.modelAnswer("The keys are on the table.", Lang.EN, Lang.HI)
        assertEquals("The keys are on the table.", ok.text)
        assertEquals(Lang.EN, ok.parts.single().lang)
    }
}
