package com.smartglasses.app.assistant

import com.smartglasses.app.ai.ModelState
import com.smartglasses.app.ai.SceneDescriber
import com.smartglasses.app.ble.GlassesLink
import com.smartglasses.app.ble.LinkState
import com.smartglasses.app.lang.Languages
import com.smartglasses.app.lang.Phrase
import com.smartglasses.app.lang.Phrases
import com.smartglasses.app.lang.Utterance
import com.smartglasses.app.settings.AppSettings
import com.smartglasses.app.speech.SpeechOutput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Speaks state changes for a blind wearer (Settings → Announce status): glasses
 * disconnected, AI ready. Uses the same speech route as answers, so with the glasses
 * disconnected it falls back to the phone. "Glasses connected" is said by
 * [BatteryMonitor], in one sentence with the battery level.
 */
class StateAnnouncer(
    private val scope: CoroutineScope,
    private val link: GlassesLink,
    private val describer: SceneDescriber,
    private val speech: SpeechOutput,
    private val settings: AppSettings,
    private val languages: Languages,
) {
    private suspend fun say(p: Phrase) {
        languages.ready()
        speech.say(Utterance(p(languages.voice), languages.voice))
    }

    fun start() {
        scope.launch {
            var wasConnected = false
            link.state.map { it is LinkState.Connected }.distinctUntilChanged().collect { connected ->
                if (wasConnected && !connected && settings.announceStates.value) say(Phrases.DISCONNECTED)
                wasConnected = connected
            }
        }
        scope.launch {
            var announced = false
            describer.state.collect { s ->
                if (s is ModelState.Ready && !announced) {
                    announced = true
                    if (settings.announceStates.value) say(Phrases.AI_READY)
                }
                if (s !is ModelState.Ready) announced = false
            }
        }
    }
}
