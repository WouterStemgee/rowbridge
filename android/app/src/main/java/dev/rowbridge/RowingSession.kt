package dev.rowbridge

import kotlin.math.pow
import kotlin.math.roundToInt

private const val MAX_VALID_PACE = 65000 // QZ treats larger values as "no pace"

/** Concept2 power formula: watts = 2.8 * (metres per second)^3. The console reports the same value. */
fun wattsFromPace(paceSPer500m: Int): Double =
    if (paceSPer500m <= 0) 0.0 else 2.8 * (500.0 / paceSPer500m).pow(3)

data class RowingState(
    val strokeRateSpm: Int,
    val strokeCount: Int,
    val distanceM: Double,
    val paceSPer500m: Int, // 0 when not rowing
    val powerW: Int,
    val energyKcal: Int,
    val heartRateBpm: Int?,
    val elapsedS: Int,
    val resistance: Int = 0,
) {
    /** The same session totals with nothing happening right now: sent while the rower is away. */
    fun paused(): RowingState = copy(strokeRateSpm = 0, paceSPer500m = 0, powerW = 0)
}

/**
 * One workout, across reconnects. The console restarts its stroke and calorie counters when it
 * reconnects or restarts its workout, so those are carried on from where they were. Distance is
 * integrated from pace (like QZ) and time counts only while rowing, so pauses don't inflate either.
 */
class RowingSession(private val clockS: () -> Double = { System.nanoTime() / 1e9 }) {
    private var lastReadingAt: Double? = null
    private var distanceM = 0.0
    private var movingS = 0.0
    private val strokes = CarriedCounter()
    private val energy = CarriedCounter()
    var latest: RowingState = RowingState(0, 0, 0.0, 0, 0, 0, null, 0)
        private set

    fun update(reading: ConsoleReading): RowingState {
        val now = clockS()
        val pace = validPace(reading)
        val sinceLast = lastReadingAt?.let { now - it } ?: 0.0
        if (pace > 0 && sinceLast < MAX_GAP_S) {
            distanceM += (500.0 / pace) * sinceLast
            movingS += sinceLast
        }
        lastReadingAt = now

        latest = RowingState(
            strokeRateSpm = reading.strokeRateSpm,
            strokeCount = strokes.update(reading.strokeCount),
            distanceM = distanceM,
            paceSPer500m = pace,
            powerW = wattsFromPace(pace).roundToInt(),
            energyKcal = energy.update(reading.energyKcal),
            heartRateBpm = reading.heartRateBpm.takeIf { it > 0 },
            elapsedS = movingS.toInt(),
            resistance = reading.resistance,
        )
        return latest
    }

    /** The console was replaced or reconnected: its next counters start again from 0. */
    fun consoleRestarted() {
        strokes.restart()
        energy.restart()
        lastReadingAt = null
    }

    private fun validPace(reading: ConsoleReading): Int {
        val moving = reading.strokeRateSpm > 0 && reading.paceSPer500m in 1..MAX_VALID_PACE
        return if (moving) reading.paceSPer500m else 0
    }

    private companion object {
        const val MAX_GAP_S = 3.0 // longer gaps between readings are pauses or reconnects, not rowing
    }
}

/** A console counter that keeps counting when the console resets it to 0. */
private class CarriedCounter {
    private var carried = 0
    private var lastRaw = 0

    fun update(raw: Int): Int {
        if (raw < lastRaw) carried += lastRaw // the console started counting again from 0
        lastRaw = raw
        return carried + raw
    }

    fun restart() {
        carried += lastRaw
        lastRaw = 0
    }
}
