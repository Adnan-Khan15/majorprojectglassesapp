package com.smartglasses.app

import com.smartglasses.app.reading.IntentMatcher
import com.smartglasses.app.reading.ReadIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IntentTest {
    private fun all(want: ReadIntent, vararg said: String) = said.forEach { assertEquals(it, want, IntentMatcher.match(it)) }

    @Test fun read() = all(ReadIntent.READ, "read this", "Can you read it for me?", "What is written here", "what does it say", "ye kya likha hai", "kya likha hai", "padho",
        "he kay lihila aahe", "vacha", "यह क्या लिखा है", "पढ़ो", "इसे पढ़िए", "हे काय लिहिलं आहे", "वाचा")

    @Test fun readAll() = all(ReadIntent.READ_ALL, "read all", "Read everything.", "read the rest", "sab padho", "सब पढ़ो", "पूरा पढ़ो", "sagla vacha", "सगळं वाचा", "रीड ऑल")

    @Test fun medicine() = all(ReadIntent.MEDICINE, "what medicine is this", "which tablet is this", "yeh kaun si dawai hai", "यह कौन सी दवा है", "हे कोणतं औषध आहे", "ही कोणती गोळी आहे")

    @Test fun expiry() = all(ReadIntent.EXPIRY, "when does it expire", "is this expired", "what's the expiry date", "एक्सपायरी कब है", "याची मुदत कधी संपते", "expiry kab hai")

    @Test fun dose() = all(ReadIntent.DOSE, "how many times a day", "how many should I take", "how much of this do I take", "can I take this", "what is the dose", "should I take it before food",
        "kitni goli leni hai", "din mein kitni baar", "दिन में कितनी बार लेनी है", "कितनी गोली खानी है", "खुराक क्या है", "किती गोळ्या घ्यायच्या", "दिवसातून किती वेळा", "kiti golya ghyaychya")

    @Test fun changeLanguage() = all(ReadIntent.CHANGE_LANGUAGE, "change language", "Change the language please", "bhasha badlo", "भाषा बदलो", "भाषा बदला", "भाषा बदलें")

    @Test fun ordinaryQuestions() = all(ReadIntent.NONE, "where are my keys", "what is in front of me", "how many people are there", "what colour is this", "is there a chair", "which bus is this",
        "मेरी चाबी कहाँ है", "समोर काय आहे", "kitne log hain", "is the door open", "where is my pillow", "what is for lunch", "are you ready", "how many chairs are there", "", "   ")

    @Test
    fun howManyWithAMedicineInViewIsADose() {
        assertEquals(ReadIntent.DOSE, IntentMatcher.match("how many", medicineInView = true))
        assertEquals(ReadIntent.NONE, IntentMatcher.match("how many", medicineInView = false))
        assertEquals(ReadIntent.NONE, IntentMatcher.match("what colour is it", medicineInView = true))
    }
}
