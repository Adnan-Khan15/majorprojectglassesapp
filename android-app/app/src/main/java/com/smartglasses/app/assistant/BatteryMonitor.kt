package com.smartglasses.app.assistant

import android.os.SystemClock
import com.smartglasses.app.ble.Frames
import com.smartglasses.app.ble.GlassesEvent
import com.smartglasses.app.ble.GlassesLink
import com.smartglasses.app.ble.LinkState
import com.smartglasses.app.lang.Languages
import com.smartglasses.app.settings.AppSettings
import com.smartglasses.app.speech.SpeechOutput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The glasses' battery (firmware 0.9.0+) and the announcement when they connect.
 *
 * The phone never polls: it asks once per connection ([Frames.CMD_BATTERY_READ]); after that the
 * glasses report every 5 minutes by themselves, and at once when the battery becomes low. What is
 * spoken is decided by [BatteryTracker].
 */
class BatteryMonitor(
    private val scope: CoroutineScope,
    private val link: GlassesLink,
    private val speech: SpeechOutput,
    private val settings: AppSettings,
    private val languages: Languages,
) {
    private val tracker = BatteryTracker()
    private val _status = MutableStateFlow<BatteryStatus?>(null)
    /** Null while disconnected, or before the first report. */
    val status: StateFlow<BatteryStatus?> = _status.asStateFlow()
    private var connectJob: Job? = null

    fun start() {
        scope.launch {
            link.state.map { it is LinkState.Connected }.distinctUntilChanged().collect { connected ->
                connectJob?.cancel()
                synchronized(tracker) { tracker.reset() }
                _status.value = null
                if (connected) connectJob = scope.launch { announceConnected() }
            }
        }
        scope.launch {
            link.events.collect { e ->
                if (e !is GlassesEvent.Battery) return@collect
                val b = BatteryStatus(e.percent, e.millivolts, e.low, SystemClock.elapsedRealtime())
                link.log("Battery: " + (e.percent?.let { "$it % (${e.millivolts} mV)${if (e.low) ", LOW" else ""}" } ?: "unknown (no plausible voltage)"))
                val warn = synchronized(tracker) { tracker.onReading(b) }
                _status.value = b
                if (warn) {
                    languages.ready()
                    speech.say(BatteryTracker.lowWarning(b.percent!!, languages.voice))
                }
            }
        }
    }

    /** Once per connection: waits for the capabilities (so it plays on the glasses) and the battery level. */
    private suspend fun announceConnected() {
        val caps = withTimeoutOrNull(CAPS_WAIT_MS) { link.caps.first { it != null } }
        if (caps?.hasBattery == true && link.sendCommand(Frames.cmd(Frames.CMD_BATTERY_READ))) {
            withTimeoutOrNull(BATTERY_WAIT_MS) { _status.first { it != null } }
        }
        languages.ready()
        val u = synchronized(tracker) { tracker.connectAnnouncement(settings.announceStates.value, languages.voice) }
        if (u.parts.isNotEmpty()) speech.say(u)
    }

    companion object {
        private const val CAPS_WAIT_MS = 4_000L
        private const val BATTERY_WAIT_MS = 3_000L
    }
}
