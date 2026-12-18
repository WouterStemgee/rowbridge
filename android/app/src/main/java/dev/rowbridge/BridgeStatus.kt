package dev.rowbridge

/** Latest status lines from the running bridge, read by the screen twice a second. */
object BridgeStatus {
    @Volatile var running = false
    @Volatile var rower = ""
    @Volatile var app = ""
    @Volatile var rowing = ""
    @Volatile var calibrating = false
    @Volatile var calibration = ""
    @Volatile var heartRate = ""

    fun reset() {
        running = false
        rower = ""
        app = ""
        rowing = ""
        calibrating = false
        calibration = ""
        heartRate = ""
    }

    fun summary(): String =
        if (!running) "Stopped. Tap Start, then row with the console's Bluetooth on."
        else listOf(rower, app, heartRate, calibration, rowing).filter { it.isNotEmpty() }.joinToString("\n\n")
}

fun formatPace(seconds: Int): String = if (seconds == 0) "-:--" else "%d:%02d".format(seconds / 60, seconds % 60)

fun describe(state: RowingState): String =
    "%02d:%02d · %d spm · %d strokes\n%.0f m · %s /500m · %d W · %d kcal".format(
        state.elapsedS / 60, state.elapsedS % 60, state.strokeRateSpm, state.strokeCount,
        state.distanceM, formatPace(state.paceSPer500m), state.powerW, state.energyKcal,
    )
