package com.smartglasses.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartglasses.app.ai.AnswerComposer
import com.smartglasses.app.assistant.ProximityAlert
import com.smartglasses.app.assistant.ProximityUi
import com.smartglasses.app.glassesApp

fun zoneName(zone: Int?): String = when (zone) {
    0 -> "clear"; 1 -> "slow beeps"; 2 -> "medium beeps"; 3 -> "fast beeps"; 4 -> "critical"; else -> "-"
}

/** Home: the beeper's switch. The glasses own the state; this asks them and shows what they report. */
@Composable
fun ProximityQuickToggle() {
    val app = LocalContext.current.glassesApp
    val ui by app.proximity.ui.collectAsStateWithLifecycle()
    if (!ui.supported) return
    val units = app.settings.units.value
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).semantics(mergeDescendants = true) {
            stateDescription = if (ui.on) "on" else "off"
        }.hudPanel(Hud.chip, brackets = false).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Proximity beeper", style = MaterialTheme.typography.titleMedium)
            Text(
                when {
                    ui.sensorFault -> "Distance sensor fault: see Diagnostics"
                    !ui.on -> "Off. Triple-tap the glasses button to switch it on."
                    else -> "On · " + zoneName(ui.zone) + (ui.distanceMm?.let { " · " + AnswerComposer.formatDistance(it, units) } ?: "")
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (ui.sensorFault) StatusColors.bad else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = ui.on, onCheckedChange = { app.proximity.setOn(it) },
            modifier = Modifier.semantics { contentDescription = "Proximity beeper" })
    }
}

/** Home: the CRITICAL card, prominent while a prompt is open and until it is dismissed. */
@Composable
fun CriticalAlertCard() {
    val app = LocalContext.current.glassesApp
    val ui by app.proximity.ui.collectAsStateWithLifecycle()
    val a = ui.alert ?: return
    val units = app.settings.units.value
    val bg = if (a.finished) MaterialTheme.colorScheme.errorContainer else Color(0xFFB00020)
    val fg = if (a.finished) MaterialTheme.colorScheme.onErrorContainer else Color.White
    Column(
        Modifier.fillMaxWidth().clip(Hud.panel).background(bg)
            .border(2.dp, if (a.finished) StatusColors.bad.copy(alpha = 0.6f) else StatusColors.bad, Hud.panel).padding(16.dp)
            // TalkBack reads the outcome. Not the open prompt: the phone would say "yes or no" into the
            // glasses' open mic (the alert itself is announced by ProximityMonitor, the question is spoken).
            .semantics { if (!a.open) liveRegion = LiveRegionMode.Assertive },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(if (a.open) "CRITICAL: object very close" else "Critical alert", color = fg,
            style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        val dist = if (a.distanceMm in 1..AnswerComposer.MAX_RELIABLE_MM) AnswerComposer.formatDistance(a.distanceMm, units) else "not reliable"
        Text("Distance when the alert went off: $dist", color = fg, style = MaterialTheme.typography.bodyLarge)
        Text(statusLine(a), color = fg, style = MaterialTheme.typography.titleMedium)
        a.description?.let { Text("“$it”", color = fg, style = MaterialTheme.typography.titleLarge) }
        if (a.finished) OutlinedButton(shape = Hud.button, border = BorderStroke(1.dp, fg.copy(alpha = 0.7f)),
            onClick = { app.proximity.dismissAlert() }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text("Dismiss", color = fg)
        }
    }
}

private fun statusLine(a: ProximityAlert) = when (a.status) {
    ProximityAlert.Status.WAITING -> "Want to know what it is? Say yes or no after the tone, or tap the glasses button for yes."
    ProximityAlert.Status.LISTENING -> "Listening: say yes or no, or tap the glasses button for yes."
    ProximityAlert.Status.CHECKING -> "Checking what you said…"
    ProximityAlert.Status.SHOWING -> "Showing: taking a photo and measuring…"
    ProximityAlert.Status.SHOWN -> if (a.description != null) "Shown:" else "Shown, but the photo couldn't be described."
    ProximityAlert.Status.IGNORED_VOICE -> "Ignored (said no)"
    ProximityAlert.Status.NO_ANSWER -> "Ignored (no answer)"
    ProximityAlert.Status.CANCELLED -> "Cancelled."
    ProximityAlert.Status.LINK_LOST -> "The glasses disconnected during the alert."
}

/** Diagnostics: live zone / distance and sensor faults reported by the glasses. */
@Composable
fun ProximityDiagnostics() {
    val app = LocalContext.current.glassesApp
    val ui: ProximityUi by app.proximity.ui.collectAsStateWithLifecycle()
    Section("Proximity beeper") {
        if (!ui.supported) {
            Text("These glasses don't have the proximity beeper (firmware older than 0.7.0), or none are connected.")
            return@Section
        }
        Text("Mode: ${if (ui.on) "on" else "off"} (always off when the glasses start)")
        Text("Zone: ${zoneName(ui.zone)} · distance ${ui.distanceMm?.let { "$it mm" } ?: "no target"} · closing ${ui.closingMmS} mm/s",
            style = MaterialTheme.typography.titleMedium)
        Text("Zone and distance update when the zone changes (the glasses don't stream every reading).",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ui.faultLine?.let { Text(it, color = if (ui.sensorFault) StatusColors.bad else MaterialTheme.colorScheme.onSurface) }
    }
}
