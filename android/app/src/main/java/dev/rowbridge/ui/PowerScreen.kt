package dev.rowbridge.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.rowbridge.BridgeState
import dev.rowbridge.CalibrationProgress
import dev.rowbridge.PowerFactor
import dev.rowbridge.RiderProfile
import dev.rowbridge.StrapLink
import dev.rowbridge.calibrationFraction
import dev.rowbridge.formatPace

@Composable
fun PowerScreen(state: BridgeState, factors: Pair<Double, Map<Int, Double>>, padding: PaddingValues, actions: AppActions) {
    val (manual, calibrated) = factors
    Column(
        Modifier
            .verticalScroll(rememberScrollState())
            .padding(padding)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PowerNow(state)
        FactorsByLevel(calibrated, manual, state.resistance)
        if (state.calibrating) CalibrationProgressCard(state, actions) else CalibrationSetup(state, actions)
        ManualFactor(manual, calibrated.isNotEmpty())
        if (calibrated.isNotEmpty()) ClearCalibration()
        Text(
            "Heart rate gives a personal best guess, typically within about 20 %. For real accuracy, compare " +
                "with a calibrated ergometer such as a Concept2 and set the factor by hand.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun PowerNow(state: BridgeState) {
    Section("Power estimate") {
        Text(
            "The console works out power from flywheel speed only and reads far too low. RowBridge multiplies " +
                "it by a factor for each resistance level.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (state.isRowing) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Flow("Console", "${state.consoleWatts} W", Modifier.weight(1f))
                Text("× %.2f".format(state.powerFactor), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                Flow("Sent", "${state.rowing?.powerW ?: 0} W", Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Flow(label: String, value: String, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = TabularNumbers.copy(fontSize = 28.sp))
    }
}

/** One bar per resistance level: solid where calibrated, faint where interpolated. */
@Composable
private fun FactorsByLevel(calibrated: Map<Int, Double>, manual: Double, currentLevel: Int?) {
    Section("Factor per level") {
        if (calibrated.isEmpty()) {
            Text(
                "Not calibrated yet: every level uses ×%.2f.".format(manual),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@Section
        }
        val levels = 1..maxOf(8, calibrated.keys.max(), currentLevel ?: 0)
        val factors = levels.associateWith { PowerFactor.factorFor(it, calibrated, manual) }
        val highest = factors.values.max()
        val colors = MaterialTheme.colorScheme
        Row(Modifier.fillMaxWidth().height(150.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            levels.forEach { level ->
                val factor = factors.getValue(level)
                val isCalibrated = level in calibrated
                Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        "%.1f".format(factor),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isCalibrated) colors.primary else colors.onSurfaceVariant,
                    )
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .fillMaxHeight((factor / highest).toFloat())
                                .background(
                                    if (isCalibrated) colors.primary else colors.primary.copy(alpha = 0.22f),
                                    RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp, bottomStart = 3.dp, bottomEnd = 3.dp),
                                ),
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    val current = level == currentLevel
                    Box(
                        Modifier
                            .size(22.dp)
                            .then(if (current) Modifier.background(colors.tertiary, CircleShape) else Modifier),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "$level",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (current) colors.onTertiary else colors.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        Text(
            "Solid bars are calibrated; the others are filled in from them." +
                (currentLevel?.let { " The highlighted level is the one you're on." } ?: ""),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun CalibrationSetup(state: BridgeState, actions: AppActions) {
    val context = LocalContext.current
    val saved = remember { RiderProfile.load(context) }
    var age by rememberSaveable { mutableStateOf(saved.ageYears.takeIf { it > 0 }?.toString() ?: "") }
    var weight by rememberSaveable { mutableStateOf(saved.weightKg.takeIf { it > 0 }?.let { "%.0f".format(it) } ?: "") }
    var female by rememberSaveable { mutableStateOf(saved.female) }
    val profile = RiderProfile(age.toIntOrNull() ?: 0, weight.replace(',', '.').toDoubleOrNull() ?: 0.0, female)
    fun save(updated: RiderProfile) = updated.save(context)

    Section("Calibrate with heart rate") {
        Steps(
            "Wear a Bluetooth heart rate strap (it can stay paired with your training app).",
            "Enter your details below. They stay on this phone.",
            "Tap Start and row steadily, at a moderate effort, for about 3 minutes.",
            "Change the resistance and repeat to calibrate another level.",
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = age, onValueChange = { text -> age = text.filter(Char::isDigit).take(3); save(profile.copy(ageYears = age.toIntOrNull() ?: 0)) },
                label = { Text("Age") }, suffix = { Text("years") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = weight,
                onValueChange = { text ->
                    weight = text.filter { it.isDigit() || it == '.' || it == ',' }.take(5)
                    save(profile.copy(weightKg = weight.replace(',', '.').toDoubleOrNull() ?: 0.0))
                },
                label = { Text("Weight") }, suffix = { Text("kg") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                modifier = Modifier.weight(1f),
            )
        }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            listOf(true to "Female", false to "Male").forEachIndexed { index, (value, label) ->
                SegmentedButton(
                    selected = female == value,
                    onClick = { female = value; save(profile.copy(female = value)) },
                    shape = SegmentedButtonDefaults.itemShape(index, 2),
                ) { Text(label) }
            }
        }
        val problem = when {
            !state.running -> "Turn the bridge on first."
            !profile.isComplete -> "Enter your age and weight to start."
            else -> state.calibrationProblem
        }
        Button(
            onClick = actions::startCalibration,
            enabled = state.running && profile.isComplete,
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) {
            Icon(Icons.Outlined.MonitorHeart, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Start calibration")
        }
        if (problem != null) {
            Text(problem, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Steps(vararg steps: String) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        steps.forEachIndexed { index, step ->
            Row(verticalAlignment = Alignment.Top) {
                Box(
                    Modifier.size(24.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("${index + 1}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
                }
                Spacer(Modifier.width(12.dp))
                Text(step, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}

@Composable
private fun CalibrationProgressCard(state: BridgeState, actions: AppActions) {
    val progress = state.calibration
    val done = progress is CalibrationProgress.Done ||
        (progress is CalibrationProgress.Waiting && progress.reason.contains("is calibrated"))
    val colors = MaterialTheme.colorScheme
    Section("Calibrating", containerColor = colors.secondaryContainer) {
        Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(
                progress = { if (done) 1f else calibrationFraction(progress) },
                modifier = Modifier.size(180.dp),
                strokeWidth = 12.dp,
                trackColor = colors.surfaceContainerHighest,
            )
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                when {
                    done -> Icon(Icons.Outlined.CheckCircle, contentDescription = null, Modifier.size(48.dp), tint = colors.primary)
                    progress is CalibrationProgress.Settling ->
                        Text(formatPace(progress.remainingS), style = TabularNumbers.copy(fontSize = 40.sp))
                    progress is CalibrationProgress.Measuring && !progress.levellingOff ->
                        Text(formatPace(progress.remainingS.coerceAtLeast(1)), style = TabularNumbers.copy(fontSize = 40.sp))
                    else -> Icon(Icons.Outlined.Bolt, contentDescription = null, Modifier.size(40.dp).pulsing(true))
                }
                state.resistance?.let { Text("Level $it", style = MaterialTheme.typography.titleMedium) }
            }
        }
        Text(
            calibrationHeadline(progress, done),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            calibrationDetail(progress, done),
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        StrapRow(state)
        FilledTonalButton(onClick = actions::stopCalibration, modifier = Modifier.fillMaxWidth().height(52.dp)) {
            Text(if (done) "Done" else "Stop calibrating")
        }
    }
}

private fun calibrationHeadline(progress: CalibrationProgress?, done: Boolean): String = when {
    progress is CalibrationProgress.Done -> "Level ${progress.level} calibrated: × %.2f".format(progress.factor)
    done -> "This level is calibrated"
    progress is CalibrationProgress.Settling -> "Warming up"
    progress is CalibrationProgress.Measuring && progress.levellingOff -> "Waiting for your heart rate to settle"
    progress is CalibrationProgress.Measuring -> "Measuring"
    else -> "Start rowing"
}

private fun calibrationDetail(progress: CalibrationProgress?, done: Boolean): String = when {
    progress is CalibrationProgress.Done ->
        "About ${progress.estimatedW} W from your heart rate, ${progress.consoleW} W on the console. " +
            "Change the resistance to calibrate another level, or tap Done."
    done -> "Change the resistance to calibrate another level, or tap Done."
    progress is CalibrationProgress.Settling -> "Keep a steady pace while your heart rate catches up with the effort."
    progress is CalibrationProgress.Measuring && progress.levellingOff -> "Keep the same pace. This finishes once it stops climbing."
    progress is CalibrationProgress.Measuring -> "Keep the same pace for the last minute."
    progress is CalibrationProgress.Waiting -> progress.reason
    else -> "Row steadily at the level you want to calibrate."
}

@Composable
private fun StrapRow(state: BridgeState) {
    val text = when (state.strap) {
        StrapLink.CONNECTED -> (state.strapName ?: "Heart rate strap") + (state.strapHeartRate?.let { " · $it bpm" } ?: "")
        StrapLink.CONNECTING -> "Connecting to ${state.strapName ?: "the strap"}…"
        StrapLink.SEARCHING -> "Looking for your heart rate strap. Wear it so it wakes up."
        StrapLink.OFF -> "Heart rate strap off"
    }
    Row(
        Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Outlined.Favorite, contentDescription = null,
            tint = if (state.strap == StrapLink.CONNECTED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.pulsing(state.strap == StrapLink.CONNECTED),
        )
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun ManualFactor(manual: Double, calibrated: Boolean) {
    val context = LocalContext.current
    var value by remember(manual) { mutableFloatStateOf(manual.toFloat()) }
    Section("Set a factor by hand") {
        Caption(Icons.Outlined.Tune, if (calibrated) "Not used while there is a calibration" else "Used for every level")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Slider(
                value = value,
                onValueChange = { value = it },
                onValueChangeFinished = { PowerFactor.setManual(context, value.toDouble()) },
                valueRange = PowerFactor.MIN.toFloat()..PowerFactor.MAX.toFloat(),
                steps = ((PowerFactor.MAX - PowerFactor.MIN) / PowerFactor.STEP).toInt() - 1,
                enabled = !calibrated,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(16.dp))
            Text("× %.2f".format(value), style = TabularNumbers.copy(fontSize = 22.sp))
        }
    }
}

@Composable
private fun ClearCalibration() {
    val context = LocalContext.current
    var confirming by remember { mutableStateOf(false) }
    TextButton(onClick = { confirming = true }, modifier = Modifier.fillMaxWidth()) {
        Text("Clear calibration", color = MaterialTheme.colorScheme.error)
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Clear the calibration?") },
            text = { Text("The factors for every level are removed and the factor you set by hand is used again.") },
            confirmButton = {
                TextButton(onClick = { confirming = false; PowerFactor.clearCalibration(context) }) {
                    Text("Clear", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("Cancel") } },
        )
    }
}
