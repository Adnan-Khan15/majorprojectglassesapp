package com.smartglasses.app

import com.smartglasses.app.lang.Lang
import com.smartglasses.app.lang.Phrases
import com.smartglasses.app.lang.Script
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PhrasesTest {
    @Test
    fun everyPhraseExistsInAllThreeLanguages() {
        assertTrue(Phrases.ALL.size > 80)
        val slots = Regex("""\{\d}""")
        for (p in Phrases.ALL) {
            for (l in Lang.entries) assertTrue("${p.key} ${l.code}", p.raw(l).isNotBlank())
            assertTrue("${p.key}: Hindi isn't in Devanagari", Script.devanagariLetters(p.hi) > 0 || p.hi.all { !it.isLetter() })
            assertTrue("${p.key}: Marathi isn't in Devanagari", Script.devanagariLetters(p.mr) > 0 || p.mr.all { !it.isLetter() })
            assertEquals("${p.key}: English contains Devanagari", 0, Script.devanagariLetters(p.en))
            val want = slots.findAll(p.en).map { it.value }.toSet()
            assertEquals("${p.key} hi", want, slots.findAll(p.hi).map { it.value }.toSet())
            assertEquals("${p.key} mr", want, slots.findAll(p.mr).map { it.value }.toSet())
        }
    }

    @Test
    fun placeholdersAreFilled() = assertFalse(Phrases.EXPIRES(Lang.MR, "मार्च 2027").contains("{"))

    /** The list a teammate checks. To rewrite it after changing a phrase: UPDATE_PHRASES=1 ./gradlew testOfflineDebugUnitTest --tests '*PhrasesTest*' */
    @Test
    fun reviewListIsUpToDate() {
        val text = buildString {
            append("# Spoken phrases: Hindi and Marathi wording to check\n\n")
            append("Generated from `android-app/app/src/main/java/com/smartglasses/app/lang/Phrases.kt`: don't edit this file, change the phrase there. ")
            append("The Hindi and Marathi wording is a first version that no native speaker has checked yet.\n\n")
            append("These are spoken aloud to someone who can't see the screen, so they should sound natural, be short and be clear. `{0}` is filled in by the app. ")
            append("Please write a better wording, or \"ok\", in the last column.\n\n")
            append("| Key | English | Hindi | Marathi | Better wording / ok |\n|---|---|---|---|---|\n")
            for (p in Phrases.ALL) append("| ${p.key} | ${p.en.trim()} | ${p.hi.trim()} | ${p.mr.trim()} | |\n")
        }
        val f = generateSequence(File(".").absoluteFile) { it.parentFile }.map { File(it, "docs/PHRASES_REVIEW.md") }.first { it.parentFile.isDirectory }
        if (System.getenv("UPDATE_PHRASES") != null) f.writeText(text)
        assertTrue("docs/PHRASES_REVIEW.md is missing", f.exists())
        assertEquals("docs/PHRASES_REVIEW.md is out of date", text, f.readText().replace("\r\n", "\n"))
    }
}
