package com.smartglasses.app

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * A small formant synthesiser: speech-like audio from a sentence, the same on every run. Voiced sounds are
 * pulses through three resonances, s-like sounds are noise, stops are a gap and a burst, spaces and
 * punctuation are pauses. Not intelligible, but with speech's peaks, gaps and loud/quiet syllables.
 */
object FakeVoice {
    private const val RATE = 16000
    private class Sound(val ms: Int, val level: Double, val voice: Double, val noise: Double, val f: DoubleArray)

    private fun vowel(level: Double, vararg f: Double) = Sound(110, level, 1.0, 0.02, f)
    private val A = vowel(1.0, 700.0, 1200.0, 2500.0)
    private val E = vowel(0.8, 450.0, 1900.0, 2600.0)
    private val I = vowel(0.55, 300.0, 2200.0, 2900.0)
    private val O = vowel(0.8, 500.0, 900.0, 2400.0)
    private val U = vowel(0.5, 320.0, 800.0, 2300.0)
    private val NASAL = Sound(65, 0.3, 1.0, 0.0, doubleArrayOf(280.0, 1100.0, 2300.0))
    private val HISS = Sound(85, 0.25, 0.0, 1.0, doubleArrayOf(2500.0, 4500.0, 6000.0))
    private val GAP = Sound(45, 0.0, 0.0, 0.0, doubleArrayOf(500.0, 1500.0, 2500.0))
    private val BURST = Sound(15, 0.4, 0.0, 1.0, doubleArrayOf(600.0, 1800.0, 3500.0))
    private val SHORT_PAUSE = Sound(40, 0.0, 0.0, 0.0, GAP.f)
    private val PAUSE = Sound(250, 0.0, 0.0, 0.0, GAP.f)

    private fun sounds(ch: Char): List<Sound> = when (ch.lowercaseChar()) {
        'a', 'अ', 'आ', 'ा' -> listOf(A)
        'e', 'ए', 'ऐ', 'े', 'ै' -> listOf(E)
        'i', 'y', 'इ', 'ई', 'ि', 'ी' -> listOf(I)
        'o', 'ओ', 'औ', 'ो', 'ौ' -> listOf(O)
        'u', 'w', 'उ', 'ऊ', 'ु', 'ू' -> listOf(U)
        'm', 'n', 'l', 'r', 'v', 'म', 'न', 'ण', 'ल', 'ळ', 'र', 'व', 'य', 'ं' -> listOf(NASAL)
        's', 'f', 'h', 'z', 'x', 'श', 'ष', 'स', 'ह', 'फ' -> listOf(HISS)
        ' ' -> listOf(SHORT_PAUSE)
        '.', ',', '।' -> listOf(PAUSE)
        '्', '़' -> emptyList()
        else -> listOf(GAP, BURST)
    }

    private fun isDevanagariConsonant(c: Char) = c in 'क'..'ह'

    fun say(text: String, pitch: Double): ShortArray {
        val seq = text.flatMapIndexed { i, c ->
            // Devanagari consonants carry an "a" unless a vowel sign or a halant follows.
            val next = text.getOrNull(i + 1)
            val inherent = isDevanagariConsonant(c) && (next == null || next !in '\u093c'..'\u094d') && next != ' '
            if (inherent) sounds(c) + A else sounds(c)
        }
        val rnd = Random(1)
        val out = ArrayList<Double>()
        val y1 = DoubleArray(3); val y2 = DoubleArray(3)
        val f = doubleArrayOf(500.0, 1500.0, 2500.0)
        var level = 0.0; var voice = 0.0; var noise = 0.0; var phase = 0.0; var glottal = 0.0
        seq.forEachIndexed { n, s ->
            val stress = 0.65 + 0.35 * sin(n * 0.9)
            for (i in 0 until RATE * s.ms / 1000) {
                // Glide to the next sound within about 10 ms.
                level += (s.level * stress - level) * 0.006
                voice += (s.voice - voice) * 0.006
                noise += (s.noise - noise) * 0.006
                for (k in 0..2) f[k] += (s.f[k] - f[k]) * 0.004
                phase += pitch * (1.1 - 0.2 * n / seq.size) / RATE
                var pulse = 0.0
                if (phase >= 1) { phase -= 1; pulse = 1.0 }
                glottal = 0.85 * glottal + pulse
                val src = voice * glottal + noise * 0.25 * (rnd.nextDouble() * 2 - 1)
                var sum = 0.0
                for (k in 0..2) {
                    val r = exp(-PI * (80.0 + 50 * k) / RATE)
                    val y = src * (1 - r) * 4 + 2 * r * cos(2 * PI * f[k] / RATE) * y1[k] - r * r * y2[k]
                    y2[k] = y1[k]; y1[k] = y
                    sum += y / (1 + k)
                }
                out += sum * level
            }
        }
        val peak = out.maxOf { abs(it) }
        return ShortArray(out.size) { (out[it] / peak * 0.5 * 32767).toInt().toShort() }
    }
}
