package com.smartglasses.app

import android.app.Application
import com.smartglasses.app.ai.ModelActions
import com.smartglasses.app.ai.ModelStore
import com.smartglasses.app.ai.PrefsVerifiedCache
import com.smartglasses.app.ai.SceneDescriber
import com.smartglasses.app.assistant.AssistantSession
import com.smartglasses.app.assistant.BatteryMonitor
import com.smartglasses.app.assistant.LanguageMenu
import com.smartglasses.app.assistant.ProximityMonitor
import com.smartglasses.app.assistant.StateAnnouncer
import com.smartglasses.app.history.HistoryStore
import kotlinx.coroutines.launch
import com.smartglasses.app.ble.GlassesLink
import com.smartglasses.app.lang.Languages
import com.smartglasses.app.reading.OcrEngine
import com.smartglasses.app.reading.Reader
import com.smartglasses.app.settings.AppSettings
import com.smartglasses.app.speech.GlassesSpeaker
import com.smartglasses.app.speech.SpeechOutput
import com.smartglasses.app.speech.TtsEngine
import com.smartglasses.app.voice.AndroidOnDeviceStt
import com.smartglasses.app.voice.GlassesMicReceiver
import com.smartglasses.app.metrics.LatencyLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class GlassesApp : Application() {
    /** Process-wide scope: survives Activity recreation. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings by lazy { AppSettings(getSharedPreferences("settings", MODE_PRIVATE)) }
    val link by lazy { GlassesLink(this, appScope) }
    val modelStore by lazy {
        ModelStore(
            spec = ModelActions.loadSpec(this),
            internalDir = java.io.File(filesDir, "models"),
            // Developer drop-in: adb push the file here and it is used in place, no copy.
            dropInDir = getExternalFilesDir("models"),
            cache = PrefsVerifiedCache(getSharedPreferences("model_store", MODE_PRIVATE)),
        )
    }
    val modelActions by lazy { ModelActions(this, appScope, modelStore) }
    val ocr by lazy { OcrEngine() }
    val describer by lazy { SceneDescriber(this, appScope, modelStore, ocr::detect) }

    val tts by lazy { TtsEngine(this, settings) }
    /** Where every spoken sentence goes: glasses speaker, phone, or both (Settings). */
    val speech by lazy { SpeechOutput(tts, GlassesSpeaker(link), link, settings, appScope) }

    val latencyLog by lazy { LatencyLog(filesDir) }
    val androidStt by lazy { AndroidOnDeviceStt(this) }
    /** The chosen language and what this phone can do in it. */
    val languages by lazy { Languages(settings, tts, androidStt) }
    val languageMenu by lazy { LanguageMenu(appScope, link, speech, settings, languages, describer, androidStt) }
    val reader by lazy { Reader(ocr, describer, settings, languages) }
    val session by lazy { AssistantSession(appScope, link, describer, speech, latencyLog, settings, androidStt, ocr, reader, languages, languageMenu) }
    val history by lazy { HistoryStore(java.io.File(filesDir, "history"), appScope) }
    /** Proximity beeper: mirrors the glasses' state, critical alerts (card, vibration, TalkBack, prompt). */
    val proximity by lazy { ProximityMonitor(this, appScope, link, session, speech, settings, history, describer, androidStt, languages) }
    private val announcer by lazy { StateAnnouncer(appScope, link, describer, speech, settings, languages) }
    /** The glasses' battery (firmware 0.9.0+): shown on Home, said on connecting and when it runs low. */
    val battery by lazy { BatteryMonitor(appScope, link, speech, settings, languages) }
    /** Hold-to-talk audio, yes / no answers, the language answer and Diagnostics mic tests from the glasses' microphone. */
    val glassesMic by lazy { GlassesMicReceiver(link, appScope, session::glassesQuestionStarted, session::glassesQuestionAudio, proximity::onAnswerAudio, languageMenu::onAudio) }

    override fun onCreate() {
        super.onCreate()
        // Find + load the model immediately so it's ready by the first capture.
        describer.prepare()
        // Once per connection, push the app's settings to the glasses.
        link.onFirstCaps = { caps ->
            settings.connectCommands(caps).forEach { link.sendCommand(it) }
            languageMenu.onConnected(caps)  // last: asks only if no language was ever chosen
        }
        // Start the TTS engine now, not on the first capture, and find out which languages the phone has.
        appScope.launch { tts.awaitVoices() }
        appScope.launch { androidStt.refreshSupport() }
        session.start()
        glassesMic.start()
        history.load()
        appScope.launch { session.completed.collect { history.add(it) } }
        announcer.start()
        battery.start()
        proximity.start()
    }
}

val android.content.Context.glassesApp get() = applicationContext as GlassesApp
