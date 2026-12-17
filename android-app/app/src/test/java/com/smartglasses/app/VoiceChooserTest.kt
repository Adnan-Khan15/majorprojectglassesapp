package com.smartglasses.app

import com.smartglasses.app.lang.Lang
import com.smartglasses.app.speech.EngineVoices
import com.smartglasses.app.speech.VoiceChooser
import com.smartglasses.app.speech.VoiceChooser.GOOGLE
import com.smartglasses.app.speech.VoiceInfo
import com.smartglasses.app.speech.VoicePick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceChooserTest {
    private val samsungId = "com.samsung.SMT"
    private fun v(name: String, lang: String, country: String = "IN", net: Boolean = false, missing: Boolean = false, q: Int = 300) =
        VoiceInfo(name, lang, country, net, missing, q)
    private fun VoicePick?.names() = this?.let { it.engine to it.voice.name }

    /** Like the tester's phone: English and Hindi, no Marathi. */
    private val samsung = EngineVoices(samsungId, listOf(v("en-s", "en"), v("hi-s", "hi"), v("ko-s", "ko", "KR")))
    private val google = EngineVoices(GOOGLE, listOf(v("en-g", "en", q = 500), v("hi-g", "hi", q = 500),
        v("mr-g-local", "mr"), v("mr-g-network", "mr", net = true, q = 500)))

    @Test
    fun marathiGoesToGoogleAndTheRestStaysOnTheDefaultEngine() {
        assertTrue(VoiceChooser.needsGoogle(samsung, listOf(samsungId, GOOGLE)))
        val c = VoiceChooser.choose(samsung, google, "IN")
        assertEquals(samsungId to "en-s", c[Lang.EN].names())
        assertEquals(samsungId to "hi-s", c[Lang.HI].names())
        assertEquals(GOOGLE to "mr-g-local", c[Lang.MR].names())
    }

    @Test
    fun googleIsOnlyStartedWhenInstalledAndNeeded() {
        assertFalse("not installed", VoiceChooser.needsGoogle(samsung, listOf(samsungId)))
        assertFalse("already the default", VoiceChooser.needsGoogle(EngineVoices(GOOGLE, emptyList()), listOf(GOOGLE)))
        assertFalse("nothing missing", VoiceChooser.needsGoogle(google.copy(engine = samsungId), listOf(samsungId, GOOGLE)))
    }

    @Test
    fun networkVoicesAreNeverUsed() {
        val online = EngineVoices(GOOGLE, listOf(v("mr-g-network", "mr", net = true, q = 500)))
        assertNull(VoiceChooser.choose(samsung, online, "IN")[Lang.MR])
        assertTrue(VoiceChooser.onlyUnusable(listOf(samsung, online), Lang.MR))
        assertFalse("none at all", VoiceChooser.onlyUnusable(listOf(samsung), Lang.MR))
        // A default engine with only an online voice counts as one without.
        val half = samsung.copy(voices = samsung.voices + v("mr-s-network", "mr", net = true, q = 500))
        assertTrue(VoiceChooser.needsGoogle(half, listOf(samsungId, GOOGLE)))
        assertEquals(GOOGLE to "mr-g-local", VoiceChooser.choose(half, google, "IN")[Lang.MR].names())
    }

    @Test
    fun aVoiceThatIsNotDownloadedIsMissing() {
        val listed = EngineVoices(GOOGLE, listOf(v("mr-g-local", "mr", missing = true)))
        assertNull(VoiceChooser.choose(samsung, listed, "IN")[Lang.MR])
        assertTrue(VoiceChooser.onlyUnusable(listOf(samsung, listed), Lang.MR))
        assertNull("Google's engine didn't start", VoiceChooser.choose(samsung, null, "IN")[Lang.MR])
    }

    @Test
    fun indianEnglishFirstThenThePhonesCountryThenQuality() {
        fun pick(vararg x: VoiceInfo) = VoiceChooser.choose(EngineVoices(samsungId, x.toList()), null, "GB")[Lang.EN]?.voice?.name
        assertEquals("in", pick(v("us", "en", "US", q = 500), v("gb", "en", "GB", q = 500), v("in", "en", "IN", q = 100)))
        assertEquals("gb", pick(v("us", "en", "US", q = 500), v("gb", "en", "GB", q = 100)))
        assertEquals("au", pick(v("us", "en", "US", q = 100), v("au", "en", "AU", q = 400)))
        assertEquals("us", pick(v("us", "en", "US", q = 100), v("in", "en", "IN", net = true)))
    }

    @Test
    fun partsForOneEngineStayTogetherInOrder() {
        val runs = VoiceChooser.runs(listOf("a1", "a2", "b1", "a3")) { it.first() }
        assertEquals(listOf(listOf("a1", "a2"), listOf("b1"), listOf("a3")), runs)
        assertTrue(VoiceChooser.runs(emptyList<String>()) { it }.isEmpty())
    }
}
