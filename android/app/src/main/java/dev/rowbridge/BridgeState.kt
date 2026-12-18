package dev.rowbridge

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

enum class RowerLink { SEARCHING, CONNECTING, CONNECTED, ASLEEP }

enum class StrapLink { OFF, SEARCHING, CONNECTING, CONNECTED }

/** Everything the screen and the notification show, as published by the running bridge. */
data class BridgeState(
    val running: Boolean = false,
    val rower: RowerLink = RowerLink.SEARCHING,
    val rowerName: String? = null,
    val phoneName: String = "",
    val advertising: Boolean = false,
    val advertisingProblem: String? = null,
    val appsReceiving: Int = 0,
    /** Live session values with the power factor applied: what the training app receives. */
    val rowing: RowingState? = null,
    val consoleWatts: Int = 0,
    val powerFactor: Double = 1.0,
    val strap: StrapLink = StrapLink.OFF,
    val strapName: String? = null,
    val strapHeartRate: Int? = null,
    val calibrating: Boolean = false,
    val calibration: CalibrationProgress? = null,
    val calibrationProblem: String? = null,
    /** Resistance level last asked of the console, until its frames show it (or it ignores it). */
    val requestedResistance: Int? = null,
    /** Power the training app's workout asks for right now, shown as a goal. */
    val targetPowerW: Int? = null,
    /** The training app's last Control Point command, decoded and raw, for testing which ones it sends. */
    val lastAppCommand: String? = null,
) {
    val isRowing: Boolean get() = rower == RowerLink.CONNECTED && (rowing?.strokeRateSpm ?: 0) > 0 && (rowing?.paceSPer500m ?: 0) > 0
    val heartRate: Int? get() = strapHeartRate ?: rowing?.heartRateBpm
    val resistance: Int? get() = rowing?.resistance?.takeIf { rower == RowerLink.CONNECTED && it > 0 }
}

object BridgeStatus {
    private val mutableState = MutableStateFlow(BridgeState())
    val state: StateFlow<BridgeState> = mutableState
    val current: BridgeState get() = mutableState.value

    fun update(change: (BridgeState) -> BridgeState) = mutableState.update(change)

    fun reset() {
        mutableState.value = BridgeState()
    }
}

fun formatPace(seconds: Int): String = if (seconds == 0) "-:--" else "%d:%02d".format(seconds / 60, seconds % 60)

fun formatDuration(seconds: Int): String =
    if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
    else "%d:%02d".format(seconds / 60, seconds % 60)

/** Metres below 10 km, kilometres with two decimals above. */
fun formatDistance(metres: Double): Pair<String, String> =
    if (metres < 10_000) "%.0f".format(metres) to "m" else "%.2f".format(metres / 1000) to "km"

fun describe(state: RowingState): String =
    "%s · %d spm · %d strokes · %.0f m · %s /500m · %d W · %d kcal".format(
        formatDuration(state.elapsedS), state.strokeRateSpm, state.strokeCount,
        state.distanceM, formatPace(state.paceSPer500m), state.powerW, state.energyKcal,
    )
