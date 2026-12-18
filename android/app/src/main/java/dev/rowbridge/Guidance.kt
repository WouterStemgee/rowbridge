package dev.rowbridge

/** One step of getting from "app opened" to "rowing in the training app". */
data class SetupStep(val title: String, val detail: String, val done: Boolean)

/** The three things a rider has to do, ticked off from the live state. */
fun setupSteps(state: BridgeState, bluetoothAllowed: Boolean): List<SetupStep> = listOf(
    SetupStep(
        title = "Allow Bluetooth",
        detail = "RowBridge uses Bluetooth to read the rower and to pass its data on to your training app.",
        done = bluetoothAllowed,
    ),
    SetupStep(
        title = "Wake the rower",
        detail = "Row a few strokes, then pull the handle to open the console menu and press OK to turn its Bluetooth on.",
        done = state.rower == RowerLink.CONNECTED,
    ),
    SetupStep(
        title = "Pair in your training app",
        detail = "In MyWhoosh (or another app), start a rowing session and pair “${state.phoneName.ifEmpty { "this phone" }}”, " +
            "not the Domyos rower. Accept the pairing request so it reconnects by itself next time.",
        done = state.appsReceiving > 0,
    ),
)

/** The first thing still to do, or null when everything is connected. */
fun nextStep(state: BridgeState, bluetoothAllowed: Boolean): SetupStep? {
    if (!state.running && bluetoothAllowed) return null
    if (state.rower == RowerLink.ASLEEP) {
        return SetupStep("The rower is asleep", "Start rowing to wake it. RowBridge reconnects by itself.", done = false)
    }
    return setupSteps(state, bluetoothAllowed).firstOrNull { !it.done }
}

/** Short label and explanation for each end of the bridge, for the connection overview. */
fun rowerLabel(state: BridgeState): Pair<String, String> = when (state.rower) {
    RowerLink.SEARCHING -> "Looking" to "Row and turn on its Bluetooth"
    RowerLink.CONNECTING -> "Connecting" to (state.rowerName ?: "Domyos rower")
    RowerLink.CONNECTED -> "Connected" to (state.resistance?.let { "Level $it" } ?: (state.rowerName ?: "Domyos rower"))
    RowerLink.ASLEEP -> "Asleep" to "Row to wake it"
}

fun appLabel(state: BridgeState): Pair<String, String> = when {
    state.appsReceiving > 0 -> "Receiving" to if (state.appsReceiving == 1) "1 app" else "${state.appsReceiving} apps"
    state.advertisingProblem != null -> "Not visible" to state.advertisingProblem
    state.advertising -> "Waiting" to "Pair “${state.phoneName}”"
    else -> "Starting" to "Getting ready"
}

/** 0..1 through the 3-minute calibration of the current level. */
fun calibrationFraction(progress: CalibrationProgress?): Float {
    val total = LevelCalibrator.SETTLE_S + LevelCalibrator.MEASURE_S
    return when (progress) {
        is CalibrationProgress.Settling -> ((total - progress.remainingS) / total).toFloat()
        is CalibrationProgress.Measuring ->
            if (progress.levellingOff) 0.95f else ((total - progress.remainingS) / total).toFloat()
        is CalibrationProgress.Done -> 1f
        else -> 0f
    }.coerceIn(0f, 1f)
}
