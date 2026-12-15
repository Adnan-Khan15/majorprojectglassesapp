package com.smartglasses.app.speech

import com.smartglasses.app.lang.Lang

/** One voice of a text-to-speech engine. [language] "en", [country] "IN" (two letters, "" = unknown). */
data class VoiceInfo(
    val name: String, val language: String, val country: String,
    val needsNetwork: Boolean, val notInstalled: Boolean, val quality: Int = 0,
) {
    /** The only voices the app ever uses, even when the phone is online. */
    val offline get() = !needsNetwork && !notInstalled
}

data class EngineVoices(val engine: String, val voices: List<VoiceInfo>)

data class VoicePick(val engine: String, val voice: VoiceInfo)

/**
 * Which engine and voice reads which language. The phone's default engine reads everything it has an
 * offline voice for; Google's engine, if installed, fills the gaps (Samsung's has no Marathi). Pure.
 */
object VoiceChooser {
    const val GOOGLE = "com.google.android.tts"

    private fun best(voices: List<VoiceInfo>, l: Lang, homeCountry: String): VoiceInfo? =
        voices.filter { it.offline && it.language == l.code }
            .maxWithOrNull(compareBy<VoiceInfo> { when (it.country) { "IN" -> 2; homeCountry -> 1; else -> 0 } }.thenBy { it.quality })

    /** Is it worth starting Google's engine next to the default one? */
    fun needsGoogle(default: EngineVoices, installed: Collection<String>): Boolean =
        default.engine != GOOGLE && GOOGLE in installed && Lang.entries.any { best(default.voices, it, "") == null }

    /** A language that is missing here has no offline voice in any engine. */
    fun choose(default: EngineVoices, google: EngineVoices?, homeCountry: String): Map<Lang, VoicePick> = buildMap {
        for (l in Lang.entries) for (e in listOfNotNull(default, google)) {
            val voice = best(e.voices, l, homeCountry) ?: continue
            put(l, VoicePick(e.engine, voice))
            break
        }
    }

    /** Only online (or not yet downloaded) voices: worth telling the helper, never used. */
    fun onlyUnusable(engines: List<EngineVoices>, l: Lang): Boolean =
        engines.flatMap { it.voices }.filter { it.language == l.code }.let { v -> v.isNotEmpty() && v.none { it.offline } }

    /** Neighbouring items with the same [key] together: each engine has its own queue, so one speaks its run to the end before the next. */
    fun <T, K> runs(items: List<T>, key: (T) -> K): List<List<T>> {
        val out = mutableListOf<MutableList<T>>()
        for (i in items) if (out.isNotEmpty() && key(out.last().last()) == key(i)) out.last() += i else out += mutableListOf(i)
        return out
    }
}
