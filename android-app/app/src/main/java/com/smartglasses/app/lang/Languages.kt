package com.smartglasses.app.lang

import com.smartglasses.app.settings.AppSettings
import com.smartglasses.app.speech.TtsEngine
import com.smartglasses.app.voice.AndroidOnDeviceStt

/**
 * The chosen language, and what this phone can really do in it. Each part falls back to English by
 * itself: no offline voice -> English speech, no offline recognition -> English commands.
 */
class Languages(private val settings: AppSettings, private val tts: TtsEngine, private val stt: AndroidOnDeviceStt) {
    val chosen: Lang get() = settings.language.value

    /** The language fixed phrases are spoken in. */
    val voice: Lang get() = chosen.takeIf { tts.hasVoice(it) } ?: Lang.EN

    fun canSpeak(l: Lang) = tts.hasVoice(l)

    /** The language speech is recognised in (English words are accepted as well, see AssistantSession). */
    val recognition: Lang get() = chosen.takeIf { stt.canRecognise(it) } ?: Lang.EN

    /** The language Gemma is asked to answer in. Needs a voice for it and the (experimental) setting. */
    val answers: Lang get() = voice.takeIf { it == Lang.EN || settings.descriptionsIn(it).value } ?: Lang.EN

    /** A voice for Devanagari print: its own language's, else the other one's; null = none on this phone. */
    fun devanagariVoice(l: Lang): Lang? = listOf(l, Lang.HI, Lang.MR).firstOrNull { it.usesDevanagari && tts.hasVoice(it) }

    /** Waits until voices and recognition languages are known. */
    suspend fun ready() { tts.awaitVoices(); stt.awaitSupport() }

    /** What to tell the wearer (in English, once per language) about missing parts of [l]. */
    fun missingNotes(l: Lang): List<String> = if (l == Lang.EN) emptyList() else buildList {
        if (!tts.hasVoice(l)) add(Phrases.VOICE_MISSING(Lang.EN, l.english))
        if (!stt.canRecognise(l)) add(Phrases.RECOGNITION_MISSING(Lang.EN, l.english))
    }
}
