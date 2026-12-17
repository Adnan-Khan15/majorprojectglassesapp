package com.smartglasses.app.ui

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartglasses.app.glassesApp
import com.smartglasses.app.lang.Lang
import kotlinx.coroutines.launch

/** English / Hindi / Marathi, in that order. TalkBack reads each as a radio button. */
@Composable
fun LanguagePicker() {
    val app = LocalContext.current.glassesApp
    val lang by app.settings.language.state.collectAsStateWithLifecycle()
    val chosen by app.settings.languageChosen.state.collectAsStateWithLifecycle()
    Column(Modifier.selectableGroup()) {
        Lang.entries.forEach { l ->
            val selected = chosen && lang == l
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    .selectable(selected = selected, role = Role.RadioButton) { app.appScope.launch { app.languageMenu.choose(l) } }
                    .semantics { contentDescription = if (l == Lang.EN) l.english else "${l.english}, ${l.native}" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = selected, onClick = null)
                Text(if (l == Lang.EN) "  ${l.english}" else "  ${l.native} (${l.english})", style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
    if (!chosen) Text("Not chosen yet: English is used until then.", style = MaterialTheme.typography.bodySmall)
}

private fun open(context: Context, vararg actions: String) {
    for (a in actions) {
        try { context.startActivity(Intent(a).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return } catch (e: Exception) { Log.w("Language", "can't open $a", e) }
    }
}

/** What the phone can do offline in the chosen language, and how to add what's missing. */
@Composable
fun LanguageStatus() {
    val context = LocalContext.current
    val app = context.glassesApp
    val lang by app.settings.language.state.collectAsStateWithLifecycle()
    val recognition by app.androidStt.languages.collectAsStateWithLifecycle()
    var checked by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { app.languages.ready(); checked++ }
    fun checkAgain() = app.appScope.launch { app.tts.refreshVoices(); app.androidStt.refreshSupport(); checked++ }
    key(checked) {
        val voice = app.tts.hasVoice(lang)
        val hears = app.androidStt.canRecognise(lang)
        Text("Offline voice: " + if (voice) "ready" else "missing (speaking English instead)", style = MaterialTheme.typography.bodyMedium)
        Text("Offline speech recognition: " + when {
            lang == Lang.EN && !app.androidStt.available -> "not available on this phone (the AI model listens instead)"
            hears -> "ready"
            recognition?.isPending(lang) == true -> "downloading"
            else -> "missing (use English commands)"
        }, style = MaterialTheme.typography.bodyMedium)
        if (!voice) {
            Text("To add the ${lang.english} voice (needs the internet once; someone can help):\n" +
                "1. ${if (app.tts.googleInstalled()) "Update" else "Install"} \"Speech Services by Google\" in the Play Store.\n" +
                "2. Open the Text-to-speech settings with the button below. Choose \"Speech Services by Google\" as the engine and open its settings.\n" +
                "3. Tap \"Install voice data\", then \"${lang.english} (India)\", and download it.\n" +
                "4. Come back and tap Check again.\n" +
                "Afterwards the phone can go back to its own engine: this app uses Google's by itself for a language the other one lacks. " +
                "Only voices that work without the internet are used. The names differ a little between phones.", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(shape = Hud.button, onClick = { open(context, "com.android.settings.TTS_SETTINGS", Settings.ACTION_ACCESSIBILITY_SETTINGS) }) { Text("Open Text-to-speech settings") }
        }
        if (!hears && lang != Lang.EN) {
            val downloadable = app.androidStt.available && (recognition == null || recognition?.isDownloadable(lang) == true)
            Text("Voice commands: this phone can't recognise ${lang.english} offline" + (if (downloadable) " yet" else "") +
                ", so say them in English, for example \"read this\" or \"change language\".", style = MaterialTheme.typography.bodySmall)
            if (downloadable) {
                Text("You can ask the phone to download it. The phone does the download, not this app.", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(shape = Hud.button, onClick = { app.appScope.launch { app.androidStt.requestDownload(lang); app.androidStt.refreshSupport(); checked++ } }) { Text("Download ${lang.english} recognition") }
            }
        }
        if (!voice || !hears) OutlinedButton(shape = Hud.button, onClick = { checkAgain() }) { Text("Check again") }
    }
}

/** Diagnostics: every language this phone offers for speech in and out. */
@Composable
fun LanguageDiagnostics() {
    val app = LocalContext.current.glassesApp
    val recognition by app.androidStt.languages.collectAsStateWithLifecycle()
    var checked by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { app.languages.ready(); checked++ }
    Section("Voices and recognition languages") {
        key(checked) {
            val l = app.languages
            Text("Chosen ${l.chosen.english}: speaks ${l.voice.english}, recognises ${l.recognition.english}, AI answers in ${l.answers.english}")
            Lang.entries.forEach {
                val hears = when {
                    !app.androidStt.available -> "no"
                    recognition == null -> "unknown, the phone didn't say"
                    recognition?.isInstalled(it) == true -> "yes"
                    recognition?.isDownloadable(it) == true -> "no, can be downloaded"
                    else -> "no"
                }
                Text("${it.english}: ${app.tts.voiceStatus(it)}; on-device speech recognition: $hears", style = MaterialTheme.typography.bodySmall)
            }
            val r = recognition
            if (r == null) Text("Recognition languages: the phone didn't say", style = MaterialTheme.typography.bodySmall)
            else {
                Text("Installed: ${r.installed.joinToString().ifEmpty { "none" }}", style = MaterialTheme.typography.bodySmall)
                Text("Downloadable: ${r.downloadable.joinToString().ifEmpty { "none" }}", style = MaterialTheme.typography.bodySmall)
                if (r.pending.isNotEmpty()) Text("Downloading: ${r.pending.joinToString()}", style = MaterialTheme.typography.bodySmall)
            }
        }
        OutlinedButton(shape = Hud.button, onClick = { app.appScope.launch { app.tts.refreshVoices(); app.androidStt.refreshSupport(); checked++ } }) { Text("Check again") }
    }
}
