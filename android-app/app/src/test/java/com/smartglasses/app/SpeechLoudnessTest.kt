package com.smartglasses.app

import com.smartglasses.app.audio.SpeechLoudness
import com.smartglasses.app.settings.AppSettings
import com.smartglasses.app.settings.SpeechLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin

class SpeechLoudnessTest {
    private val rate = 16000

    /** Speech-like test signal: 250 Hz + 1.2 kHz + 2.5 kHz, in 4 "syllables" of different loudness, peak ~0.3 FS. */
    private fun fakeSpeech(): ShortArray {
        val syllables = listOf(1.0, 0.35, 0.7, 0.2)  // loud, quiet, medium, very quiet
        val per = rate / 4
        return ShortArray(per * syllables.size) { i ->
            val s = syllables[i / per]
            val pos = (i % per).toDouble() / per
            val env = sin(PI * pos)  // each syllable swells and fades
            val v = 0.5 * sin(2 * PI * 250 * i / rate) + 0.35 * sin(2 * PI * 1200 * i / rate) + 0.15 * sin(2 * PI * 2500 * i / rate)
            (0.3 * s * env * v * 32767).toInt().toShort()
        }
    }

    private fun bandRms(x: ShortArray, from: Int, to: Int) = SpeechLoudness.rmsDbfs(x.copyOfRange(from, to))

    @Test
    fun speechGetsMuchLouderWithoutClipping() {
        val input = fakeSpeech()
        val out = SpeechLoudness.process(input)
        val gainDb = SpeechLoudness.rmsDbfs(out) - SpeechLoudness.rmsDbfs(input)
        assertTrue("RMS gain only $gainDb dB", gainDb >= 10)
        assertTrue("samples must stay inside full scale", out.all { abs(it.toInt()) <= 32767 })
        assertEquals(input.size, out.size)
    }

    @Test
    fun quietSyllablesComeUpTowardsLoudOnes() {
        val input = fakeSpeech()
        val out = SpeechLoudness.process(input)
        val q = rate / 4
        val spreadIn = bandRms(input, 0, q) - bandRms(input, 3 * q, 4 * q)    // loud vs very quiet syllable
        val spreadOut = bandRms(out, 0, q) - bandRms(out, 3 * q, 4 * q)
        assertTrue("compression should narrow the loud/quiet gap ($spreadIn -> $spreadOut dB)", spreadOut < spreadIn - 4)
    }

    @Test
    fun bassIsCutRelativeToSpeechBand() {
        val n = rate
        val mixed = ShortArray(n) { i -> (6000 * sin(2 * PI * 80 * i / rate) + 6000 * sin(2 * PI * 2000 * i / rate)).toInt().toShort() }
        val out = SpeechLoudness.process(mixed)
        // Goertzel-free check: correlate with each frequency
        fun level(x: ShortArray, hz: Int): Double {
            var re = 0.0; var im = 0.0
            for (i in 2000 until x.size) { re += x[i] * kotlin.math.cos(2 * PI * hz * i / rate); im += x[i] * sin(2 * PI * hz * i / rate) }
            return kotlin.math.sqrt(re * re + im * im)
        }
        val ratioIn = level(mixed, 2000) / level(mixed, 80)
        val ratioOut = level(out, 2000) / level(out, 80)
        assertTrue("80 Hz should drop by > 12 dB relative to 2 kHz", ratioOut > ratioIn * 4)
    }

    private val sentences = listOf(
        "Glasses connected. There is a chair in front of you, about one metre away.",
        "Paracetamol tablets, 500 milligrams. Keep out of reach of children.",
        "चश्मा जुड़ गया। आपके सामने एक कुर्सी है, लगभग एक मीटर दूर।",
        "चष्मा जोडला गेला. तुमच्या समोर एक खुर्ची आहे, साधारण एक मीटरवर.",
    )

    /** Estimated average power into 8 ohm: a full-scale sine is 1.615 W at the amp's 9 dB gain (datasheet, see MAX_CEILING), and is at -3.01 dBFS RMS. */
    private fun watts(rmsDbfs: Double) = 1.615 * (AppSettings.MAX_CEILING / 100.0).pow(2) * 10.0.pow((rmsDbfs + 3.01) / 10)

    @Test
    fun eachLevelIsLouderOnAverageButNeverAtThePeaksAndStaysWithinTheSpeakersOneWatt() {
        val gains = SpeechLevel.entries.associateWith { mutableListOf<Double>() }
        for ((n, s) in sentences.withIndex()) {
            val input = FakeVoice.say(s, pitch = if (n % 2 == 0) 120.0 else 200.0)
            val normal = SpeechLoudness.rmsDbfs(SpeechLoudness.process(input, SpeechLevel.NORMAL))
            for (level in SpeechLevel.entries) {
                val out = SpeechLoudness.process(input, level)
                val rms = SpeechLoudness.rmsDbfs(out)
                val loudest = (0..(out.size - rate / 2) step rate / 20).maxOf { bandRms(out, it, it + rate / 2) }
                gains.getValue(level) += rms - normal
                println("LOUDNESS %-10s sentence %d: input %.1f dBFS, output %.1f dBFS, %+.1f dB over normal, %.2f W average, %.2f W in the loudest half second".format(
                    level, n + 1, SpeechLoudness.rmsDbfs(input), rms, rms - normal, watts(rms), watts(loudest)))
                assertTrue("peaks stay within full scale", out.all { abs(it.toInt()) <= 32767 })
                assertTrue("$level: ${watts(loudest)} W", watts(loudest) < 1.0)
            }
        }
        val loud = gains.getValue(SpeechLevel.LOUD).average()
        val extra = gains.getValue(SpeechLevel.EXTRA_LOUD).average()
        println("LOUDNESS mean gain over normal: loud %+.1f dB, extra loud %+.1f dB".format(loud, extra))
        assertTrue("loud $loud dB", loud in 3.5..5.5)
        assertTrue("extra loud $extra dB", extra in 5.0..7.0)
    }

    @Test
    fun silenceStaysSilentAndLimiterIsBounded() {
        for (l in SpeechLevel.entries) assertTrue(SpeechLoudness.process(ShortArray(1600), l).all { it.toInt() == 0 })
        assertTrue(SpeechLoudness.softLimit(5.0) <= 1.0)
        assertTrue(SpeechLoudness.softLimit(0.9) in 0.8..1.0)
        assertEquals(0.5, SpeechLoudness.softLimit(0.5), 1e-9)
        assertEquals(-SpeechLoudness.softLimit(0.95), SpeechLoudness.softLimit(-0.95), 1e-12)
    }
}
