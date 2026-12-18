package dev.rowbridge.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.TrackChanges
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Numbers
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Rowing
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Straighten
import androidx.compose.material.icons.outlined.TabletAndroid
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Waves
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.rowbridge.BridgeState
import dev.rowbridge.DomyosProtocol
import dev.rowbridge.RowerLink
import dev.rowbridge.appLabel
import dev.rowbridge.formatDistance
import dev.rowbridge.formatDuration
import dev.rowbridge.formatPace
import dev.rowbridge.nextStep
import dev.rowbridge.rowerLabel

@Composable
fun RowScreen(state: BridgeState, padding: PaddingValues, actions: AppActions) {
    Column(
        Modifier
            .verticalScroll(rememberScrollState())
            .padding(padding)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!state.running) {
            BridgeOff(actions)
            return@Column
        }
        ConnectionChain(state)
        nextStep(state, bluetoothAllowed = true)?.let { step ->
            Hint(title = step.title, detail = step.detail)
        }
        PowerAndPace(state)
        Resistance(state, actions)
        Metrics(state)
        NewSessionButton(actions)
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun BridgeOff(actions: AppActions) {
    Section {
        Box(
            Modifier
                .size(72.dp)
                .background(MaterialTheme.colorScheme.secondaryContainer, CircleShape)
                .align(Alignment.CenterHorizontally),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.PowerSettingsNew, null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
        }
        Text(
            "The bridge is off",
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        Text(
            "Turn it on to pass the rower's data on to your training app. It keeps running with the screen off.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(onClick = actions::startBridge, modifier = Modifier.fillMaxWidth().height(56.dp)) {
            Text("Start bridge", style = MaterialTheme.typography.titleMedium)
        }
    }
}

/** Rower → this phone → training app, each with its state; links are solid once data flows. */
@Composable
private fun ConnectionChain(state: BridgeState) {
    val (rowerStatus, rowerDetail) = rowerLabel(state)
    val (appStatus, appDetail) = appLabel(state)
    val rowerOk = state.rower == RowerLink.CONNECTED
    val appOk = state.appsReceiving > 0
    Section {
        Row(verticalAlignment = Alignment.Top) {
            Endpoint(
                icon = Icons.Outlined.Rowing, title = "Rower", status = rowerStatus, detail = rowerDetail,
                tone = if (rowerOk) Tone.Ok else Tone.Waiting, modifier = Modifier.weight(1f),
            )
            Link(ok = rowerOk, modifier = Modifier.weight(0.45f).padding(top = 27.dp))
            Endpoint(
                icon = Icons.Outlined.Smartphone, title = "This phone", status = "Bridging", detail = state.phoneName,
                tone = Tone.Ok, modifier = Modifier.weight(1f),
            )
            Link(ok = appOk, modifier = Modifier.weight(0.45f).padding(top = 27.dp))
            Endpoint(
                icon = Icons.Outlined.TabletAndroid, title = "Training app", status = appStatus, detail = appDetail,
                tone = when {
                    appOk -> Tone.Ok
                    state.advertisingProblem != null -> Tone.Problem
                    else -> Tone.Waiting
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

private enum class Tone { Ok, Waiting, Problem }

@Composable
private fun Endpoint(icon: ImageVector, title: String, status: String, detail: String, tone: Tone, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val (container, content) = when (tone) {
        Tone.Ok -> colors.primary to colors.onPrimary
        Tone.Waiting -> colors.surfaceContainerHighest to colors.onSurfaceVariant
        Tone.Problem -> colors.errorContainer to colors.onErrorContainer
    }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(56.dp)
                .pulsing(tone == Tone.Waiting)
                .background(container, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.height(8.dp))
        Text(title, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
        Text(
            status,
            style = MaterialTheme.typography.titleSmall,
            color = when (tone) {
                Tone.Ok -> colors.primary
                Tone.Waiting -> colors.onSurface
                Tone.Problem -> colors.error
            },
        )
        Text(
            detail,
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Link(ok: Boolean, modifier: Modifier) {
    val color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier.height(4.dp)) {
        drawLine(
            color = color,
            start = Offset(0f, size.height / 2),
            end = Offset(size.width, size.height / 2),
            strokeWidth = size.height,
            cap = StrokeCap.Round,
            pathEffect = if (ok) null else PathEffect.dashPathEffect(floatArrayOf(10f, 12f)),
        )
    }
}

@Composable
fun Hint(title: String, detail: String) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        ),
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.Top) {
            Icon(Icons.Outlined.Lightbulb, contentDescription = null, modifier = Modifier.padding(top = 2.dp))
            Spacer(Modifier.width(14.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(detail, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** The two numbers a rower watches: big enough to read from the seat. */
@Composable
private fun PowerAndPace(state: BridgeState) {
    val rowing = state.rowing
    val active = state.isRowing && rowing != null
    val colors = MaterialTheme.colorScheme
    Card(
        colors = CardDefaults.cardColors(containerColor = colors.primaryContainer, contentColor = colors.onPrimaryContainer),
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(20.dp)) {
            Row {
                BigValue(
                    icon = Icons.Outlined.Bolt, label = "Power",
                    value = if (active) "${rowing!!.powerW}" else "–", unit = "W", modifier = Modifier.weight(1f),
                )
                BigValue(
                    icon = Icons.Outlined.Speed, label = "Pace",
                    value = if (active) formatPace(rowing!!.paceSPer500m) else "–", unit = "/500m", modifier = Modifier.weight(1f),
                )
            }
            state.targetPowerW?.let { target ->
                Spacer(Modifier.height(12.dp))
                TargetPower(target, if (active) rowing!!.powerW else null)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = when {
                    active && state.powerFactor != 1.0 ->
                        "Console ${state.consoleWatts} W × %.2f".format(state.powerFactor) + (state.resistance?.let { " · level $it" } ?: "")
                    active -> "Power as the console reports it"
                    state.rower == RowerLink.CONNECTED -> "Paused · start rowing"
                    else -> "Waiting for the rower"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onPrimaryContainer.copy(alpha = 0.75f),
            )
        }
    }
}

/** The training app's workout target, and how far off it the rider is. */
@Composable
private fun TargetPower(target: Int, current: Int?) {
    val colors = MaterialTheme.colorScheme
    val difference = current?.minus(target)
    Row(
        Modifier
            .fillMaxWidth()
            .background(colors.onPrimaryContainer.copy(alpha = 0.08f), MaterialTheme.shapes.large)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.TrackChanges, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text("Target $target W", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        if (difference != null) {
            Text(
                when {
                    kotlin.math.abs(difference) <= TARGET_TOLERANCE_W -> "On target"
                    difference < 0 -> "${-difference} W under"
                    else -> "$difference W over"
                },
                style = MaterialTheme.typography.titleSmall,
            )
        }
    }
}

private const val TARGET_TOLERANCE_W = 5

/** The console's resistance level, adjustable from the phone. */
@Composable
private fun Resistance(state: BridgeState, actions: AppActions) {
    val connected = state.rower == RowerLink.CONNECTED
    val level = state.rowing?.resistance?.takeIf { connected && it > 0 }
    val shown = state.requestedResistance ?: level
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Caption(Icons.Outlined.Tune, "Resistance")
                Text(
                    shown?.let { "Level $it" } ?: "–",
                    style = TabularNumbers.copy(fontSize = 30.sp, lineHeight = 34.sp),
                )
                if (state.requestedResistance != null) {
                    Text(
                        "Setting the console…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            FilledTonalIconButton(
                onClick = { shown?.let { actions.setResistance(it - 1) } },
                enabled = shown != null && shown > DomyosProtocol.MIN_RESISTANCE,
                modifier = Modifier.size(56.dp),
            ) { Icon(Icons.Outlined.Remove, contentDescription = "Lower resistance") }
            Spacer(Modifier.width(12.dp))
            FilledTonalIconButton(
                onClick = { shown?.let { actions.setResistance(it + 1) } },
                enabled = shown != null && shown < DomyosProtocol.MAX_RESISTANCE,
                modifier = Modifier.size(56.dp),
            ) { Icon(Icons.Outlined.Add, contentDescription = "Raise resistance") }
        }
    }
}

@Composable
private fun BigValue(icon: ImageVector, label: String, value: String, unit: String, modifier: Modifier) {
    Column(modifier) {
        Caption(icon, label, color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = TabularNumbers.copy(fontSize = 56.sp, lineHeight = 60.sp, fontWeight = FontWeight.Bold))
            Spacer(Modifier.width(4.dp))
            Text(unit, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 10.dp))
        }
    }
}

@Composable
private fun Metrics(state: BridgeState) {
    val rowing = state.rowing
    val (distance, distanceUnit) = formatDistance(rowing?.distanceM ?: 0.0)
    val tiles = listOf(
        Metric(Icons.Outlined.Waves, "Stroke rate", if (state.isRowing) "${rowing?.strokeRateSpm}" else "–", "spm"),
        Metric(Icons.Outlined.Timer, "Time", formatDuration(rowing?.elapsedS ?: 0), ""),
        Metric(Icons.Outlined.Straighten, "Distance", distance, distanceUnit),
        Metric(Icons.Outlined.Numbers, "Strokes", "${rowing?.strokeCount ?: 0}", ""),
        Metric(Icons.Outlined.LocalFireDepartment, "Calories", "${rowing?.energyKcal ?: 0}", "kcal"),
        Metric(Icons.Outlined.FavoriteBorder, "Heart rate", state.heartRate?.toString() ?: "–", "bpm"),
    )
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        tiles.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEach { MetricTile(it, Modifier.weight(1f)) }
            }
        }
    }
}

private data class Metric(val icon: ImageVector, val label: String, val value: String, val unit: String)

@Composable
private fun MetricTile(metric: Metric, modifier: Modifier) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = MaterialTheme.shapes.extraLarge,
        modifier = modifier,
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Caption(metric.icon, metric.label)
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(metric.value, style = TabularNumbers.copy(fontSize = 30.sp, lineHeight = 34.sp))
                if (metric.unit.isNotEmpty()) {
                    Spacer(Modifier.width(4.dp))
                    Text(
                        metric.unit, style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 5.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun NewSessionButton(actions: AppActions) {
    var confirming by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { confirming = true }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
        Icon(Icons.Outlined.RestartAlt, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text("New session")
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            icon = { Icon(Icons.Outlined.RestartAlt, contentDescription = null) },
            title = { Text("Start a new session?") },
            text = { Text("Time, distance, strokes and calories start again from zero. Your training app keeps its own record.") },
            confirmButton = { TextButton(onClick = { confirming = false; actions.newSession() }) { Text("New session") } },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("Cancel") } },
        )
    }
}
