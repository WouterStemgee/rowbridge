package dev.rowbridge.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.rowbridge.BridgeState
import dev.rowbridge.setupSteps

private val troubles = listOf(
    "The rower isn't found" to
        "Row a few strokes so the console wakes up, then pull the handle to open its menu and press OK to turn " +
        "Bluetooth on. Close other apps that connect to the rower (Decathlon, Kinomap, QZ): it accepts only one.",
    "My training app shows 0 W" to
        "You probably paired the Domyos rower itself. Pair this phone's name instead; the rower can stay unpaired.",
    "My training app doesn't list this phone" to
        "Keep the bridge on, start a rowing session in the app and search again. If it still doesn't show, turn " +
        "Bluetooth off and on on the tablet, or forget this phone in the tablet's Bluetooth settings and pair again.",
    "The console counts 0 strokes" to
        "Give it a few seconds: RowBridge restarts the console's workout by itself. Otherwise use " +
        "Start workout on console below.",
    "Power looks too low or too high" to
        "Calibrate with your heart rate on the Power tab, or set a factor by hand there.",
    "Data stops when the screen is off" to
        "RowBridge runs in the background with a notification. If your phone still stops it, allow RowBridge to " +
        "run unrestricted in Android's battery settings for the app.",
)

@Composable
fun HelpScreen(state: BridgeState, versionName: String, padding: PaddingValues, actions: AppActions) {
    Column(
        Modifier
            .verticalScroll(rememberScrollState())
            .padding(padding)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Section("Getting started") {
            setupSteps(state, bluetoothAllowed = true).forEachIndexed { index, step ->
                Checklist(index + 1, step.title, step.detail, step.done)
            }
        }
        Section("Troubleshooting") {
            troubles.forEachIndexed { index, (question, answer) ->
                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Expandable(question, answer)
            }
        }
        Section("Console") {
            Text(
                "RowBridge starts a workout on the console by itself when it needs to. You rarely need these.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = actions::startConsoleWorkout, enabled = state.running, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Outlined.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Start workout")
                }
                OutlinedButton(onClick = actions::stopConsoleWorkout, enabled = state.running, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Outlined.Stop, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Stop workout")
                }
            }
            Text(
                "Last command from your training app: " + (state.lastAppCommand ?: "none yet"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Section("About") {
            Text(
                "RowBridge $versionName passes a Decathlon Domyos rower's data on as a standard Bluetooth fitness " +
                    "machine, so apps such as MyWhoosh can use it. Free and open source under the GPL-3.0. The Domyos " +
                    "protocol comes from QZ (qdomyos-zwift). Not affiliated with Decathlon, Domyos or MyWhoosh.",
                style = MaterialTheme.typography.bodyMedium,
            )
            LinkRow("Source code and issues") { actions.openUrl(REPOSITORY) }
            LinkRow("QZ (qdomyos-zwift)") { actions.openUrl("https://github.com/cagnulein/qdomyos-zwift") }
        }
        Spacer(Modifier.height(8.dp))
    }
}

const val REPOSITORY = "https://github.com/WouterStemgee/rowbridge"

@Composable
private fun Checklist(number: Int, title: String, detail: String, done: Boolean) {
    val colors = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.Top) {
        Box(
            Modifier
                .size(28.dp)
                .background(if (done) colors.primary else colors.surfaceContainerHighest, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (done) Icon(Icons.Outlined.Check, contentDescription = "Done", tint = colors.onPrimary, modifier = Modifier.size(18.dp))
            else Text("$number", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.padding(top = 3.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = if (done) colors.primary else colors.onSurface)
            if (!done) Text(detail, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun Expandable(question: String, answer: String) {
    var open by rememberSaveable(question) { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .clickable { open = !open }
            .animateContentSize()
            .padding(vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(question, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = if (open) "Collapse" else "Expand")
        }
        if (open) {
            Text(
                answer,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

@Composable
private fun LinkRow(label: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
    }
}
