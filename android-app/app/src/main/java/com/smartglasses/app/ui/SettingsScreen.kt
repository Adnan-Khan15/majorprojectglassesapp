package com.smartglasses.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartglasses.app.ai.ModelDownloader
import com.smartglasses.app.ble.Frames
import com.smartglasses.app.glassesApp
import com.smartglasses.app.lang.Lang
import com.smartglasses.app.settings.AnswerLength
import com.smartglasses.app.settings.AppSettings
import com.smartglasses.app.settings.CameraRotation
import com.smartglasses.app.settings.DistanceRegion
import com.smartglasses.app.settings.Pref
import com.smartglasses.app.settings.SpeakOn
import com.smartglasses.app.settings.SpeechLevel
import com.smartglasses.app.settings.SttEngine
import com.smartglasses.app.settings.Units
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <E : Enum<E>> Choice(title: String, pref: Pref<E>, options: List<Pair<E, String>>, onChange: (E) -> Unit = {}) {
    val v by pref.state.collectAsStateWithLifecycle()
    Column {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (e, label) ->
                FilterChip(selected = v == e, onClick = { pref.set(e); onChange(e) }, label = { Text(label) },
                    modifier = Modifier.heightIn(min = 48.dp))
            }
        }
    }
}

@Composable
private fun Toggle(title: String, explain: String, pref: Pref<Boolean>, onChange: (Boolean) -> Unit = {}) {
    val v by pref.state.collectAsStateWithLifecycle()
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(explain, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = v, onCheckedChange = { pref.set(it); onChange(it) }, modifier = Modifier.semantics { contentDescription = title })
    }
}

@Composable
private fun IntSlider(title: String, pref: Pref<Int>, range: IntRange, step: Int, unit: String, onDone: (Int) -> Unit = {}) =
    IntSlider(title, pref, range, step, { "$it$unit" }, onDone)

@Composable
private fun IntSlider(title: String, pref: Pref<Int>, range: IntRange, step: Int, label: (Int) -> String, onDone: (Int) -> Unit = {}) {
    val v by pref.state.collectAsStateWithLifecycle()
    Column {
        Text("$title: ${label(v)}", style = MaterialTheme.typography.bodyLarge)
        Slider(
            value = v.toFloat(), valueRange = range.first.toFloat()..range.last.toFloat(),
            steps = (range.last - range.first) / step - 1,
            onValueChange = { pref.set((it / step).roundToInt() * step) },
            onValueChangeFinished = { onDone(pref.value) },
            modifier = Modifier.semantics { contentDescription = "$title ${label(v)}" },
        )
    }
}

@Composable
fun SettingsScreen() {
    val app = LocalContext.current.glassesApp
    val s = app.settings
    val link = app.link
    val scope = rememberCoroutineScope()
    val rate by s.speechRate.state.collectAsStateWithLifecycle()
    val ceiling by s.glassesCeiling.state.collectAsStateWithLifecycle()
    fun send(bytes: ByteArray) = scope.launch { link.sendCommand(bytes) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Settings", style = MaterialTheme.typography.headlineMedium)

        Section("Speech") {
            Choice("Speak on", s.speakOn, listOf(SpeakOn.GLASSES to "Glasses", SpeakOn.PHONE to "Phone", SpeakOn.BOTH to "Both"))
            IntSlider("Glasses volume", s.glassesVolume, 0..100, 10, " %") { send(Frames.cmdU8(Frames.CMD_SET_VOLUME, it)) }
            IntSlider("Loudness ceiling (protects the 1 W speaker)", s.glassesCeiling, 10..AppSettings.MAX_CEILING, 5, " %") {
                send(Frames.cmdSetParam(Frames.PARAM_CEILING, it))
            }
            if (ceiling > 50) Text("Above 50 %: listen for distortion, and check the glasses don't restart (brownout).", color = StatusColors.bad,
                style = MaterialTheme.typography.bodySmall)
            Column {
                Text("Speech rate: %.1fx".format(rate), style = MaterialTheme.typography.bodyLarge)
                Slider(value = rate, valueRange = 0.6f..1.6f, steps = 9, onValueChange = { s.speechRate.set((it * 10).toInt() / 10f) },
                    modifier = Modifier.semantics { contentDescription = "Speech rate %.1f".format(rate) })
            }
            Choice("Speech loudness", s.speechLevel,
                listOf(SpeechLevel.NORMAL to "Normal", SpeechLevel.LOUD to "Loud", SpeechLevel.EXTRA_LOUD to "Extra loud"))
            Text("On the glasses' speaker. Louder levels sound denser; if speech crackles, go one level down.", style = MaterialTheme.typography.bodySmall)
            IntSlider("Glasses microphone gain", s.micGainX10, 5..80, 5, { "%.1fx".format(it / 10f) }) {
                send(Frames.cmdSetParam(Frames.PARAM_MIC_GAIN_X10, it))
            }
            Toggle("Announce status", "Say \"glasses connected\", \"AI ready\" and similar out loud", s.announceStates)
        }

        Section("Language") { LanguagePicker(); LanguageStatus() }

        Section("Reading labels and print") {
            Toggle("Read print on a tap", "A tap on a medicine, prescription or page of print reads it out. Off: a tap always describes; asking \"read this\" still works.", s.readingSummary)
            Toggle("Strict dose check", "A medicine strength is only spoken if both text recognisers read the same one. Leave this on; off is for testing.", s.strictDoseCheck)
        }

        Section("Answers") {
            listOf(Lang.HI, Lang.MR).forEach { l ->
                Toggle("Descriptions in my language (experimental): ${l.english}", "When ${l.english} is chosen, the AI answers in ${l.english}. Off: the AI answers in English.", s.descriptionsIn(l))
            }
            Choice("Answer length", s.answerLength, listOf(AnswerLength.BRIEF to "Brief", AnswerLength.DETAILED to "Detailed"))
            Choice("Units", s.units, listOf(Units.METRIC to "Centimetres / metres", Units.IMPERIAL to "Inches / feet"))
            Choice("Speech recogniser", s.sttEngine, listOf(SttEngine.GEMMA_AUDIO to "Gemma (hears audio)", SttEngine.ANDROID_ON_DEVICE to "Android on-device"))
        }

        Section("Button and distance") {
            IntSlider("Hold time for a question", s.holdMs, 300..1500, 100, " ms") { send(Frames.cmdSetParam(Frames.PARAM_HOLD_MS, it)) }
            Choice("Distance is given for things", s.distanceRegion,
                listOf(DistanceRegion.CENTER_ONLY to "In the centre", DistanceRegion.CENTER_COLUMN to "In the middle column"))
            val off by s.tofOffsetMm.state.collectAsStateWithLifecycle()
            val sc by s.tofScale.state.collectAsStateWithLifecycle()
            Text("Distance calibration: scale %.3f, offset %d mm (set it in Diagnostics → ToF calibration)".format(sc, off),
                style = MaterialTheme.typography.bodySmall)
        }

        ProximitySettings(s)

        Section("Camera") {
            Choice("Rotate photos from the glasses", s.cameraRotation, listOf(
                CameraRotation.NONE to "None", CameraRotation.CW_90 to "90° clockwise",
                CameraRotation.CW_180 to "180°", CameraRotation.CW_270 to "90° anticlockwise"))
        }

        Section("Glasses link") {
            Toggle("Fast photo transfer", "Send photos as notifications (~12x faster in testing). Turn off to compare.", s.fastPhotos) {
                send(Frames.cmdSetParam(Frames.PARAM_IMAGE_MODE, if (it) 1 else 0))
            }
        }

        Section("AI model") {
            ModelSetupCard(wifiOnly = s.downloadWifiOnly.value)
            if (ModelDownloader.AVAILABLE) Toggle("Download on Wi-Fi only", "The model is 2.59 GB", s.downloadWifiOnly)
        }
    }
}

@Composable
private fun ProximitySettings(s: com.smartglasses.app.settings.AppSettings) {
    val app = LocalContext.current.glassesApp
    val scope = rememberCoroutineScope()
    val ui by app.proximity.ui.collectAsStateWithLifecycle()
    var problem by remember { mutableStateOf<String?>(null) }
    val push: (Int) -> Unit = { problem = app.proximity.pushConfig() }
    Section("Proximity beeper") {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Proximity beeper", style = MaterialTheme.typography.bodyLarge)
                Text(if (ui.supported) "Beeps faster as things get closer; works even when the phone is away. Always off when the glasses start. Triple-tap the button to switch it."
                    else "Needs glasses firmware 0.7.0 or newer, connected.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = ui.on, enabled = ui.supported, onCheckedChange = { app.proximity.setOn(it) },
                modifier = Modifier.semantics { contentDescription = "Proximity beeper" })
        }
        Text("Zones (closer than):", style = MaterialTheme.typography.bodyLarge)
        IntSlider("Slow beeps", s.proxSlowMm, 600..2000, 50, " mm", push)
        IntSlider("Medium beeps", s.proxMediumMm, 300..1500, 50, " mm", push)
        IntSlider("Fast beeps", s.proxFastMm, 200..1000, 50, " mm", push)
        IntSlider("Critical alert", s.proxCriticalMm, 100..600, 50, " mm", push)
        IntSlider("Hysteresis (stops flicker at a boundary)", s.proxHystMm, 0..150, 10, " mm", push)
        IntSlider("Readings in a row before an alert", s.proxDebounceN, 1..10, 1, "", push)
        IntSlider("After an alert, listen for yes / no for", s.proxListenS, 2..8, 1, " s", push)
        IntSlider("No new alert for at least", s.proxCooldownS, 5..60, 5, " s", push)
        IntSlider("Fast-approach escalation above (0 = off)", s.proxApproachMmS, 0..3000, 100, " mm/s", push)
        IntSlider("Ranging time per reading", s.proxBudgetMs, 20..100, 1, " ms", push)
        IntSlider("Multi-tap window (a single tap waits this long)", s.tapGapMs, 250..800, 50, " ms") {
            scope.launch { app.link.sendCommand(Frames.cmdSetParam(Frames.PARAM_TAP_GAP_MS, it)) }
        }
        problem?.let { Text("Not sent to the glasses: $it", color = StatusColors.bad, style = MaterialTheme.typography.bodySmall) }
        Text("The sensor sees a narrow cone straight ahead (about 25°). Glass, black or shiny surfaces, bright sunlight and " +
            "low obstacles below head height may not be detected. Don't rely on it alone.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
