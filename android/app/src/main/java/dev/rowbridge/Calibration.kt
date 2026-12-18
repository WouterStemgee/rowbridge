package dev.rowbridge

import android.content.Context

/** What the heart rate formula needs to know about the rider. Stored only on the phone. */
data class RiderProfile(val ageYears: Int, val weightKg: Double, val female: Boolean) {
    val isComplete: Boolean get() = ageYears in 10..100 && weightKg in 30.0..250.0

    fun save(context: Context) {
        prefs(context).edit()
            .putInt("rider_age", ageYears).putFloat("rider_weight", weightKg.toFloat()).putBoolean("rider_female", female)
            .apply()
    }

    companion object {
        fun load(context: Context): RiderProfile = prefs(context).let {
            RiderProfile(it.getInt("rider_age", 0), it.getFloat("rider_weight", 0f).toDouble(), it.getBoolean("rider_female", true))
        }

        private fun prefs(context: Context) = context.getSharedPreferences("rowbridge", Context.MODE_PRIVATE)
    }
}

/**
 * Best-guess rowing power from heart rate.
 * Energy use: Keytel et al. 2005 (J Sports Sci 23:289), kJ/min from heart rate, weight, age and sex;
 * typically within 10-20 % for steady, moderate-to-hard effort, and only meaningful above ~90 bpm.
 * Power on the handle: about 20 % of the energy used (gross efficiency of ergometer rowing, ~18-23 %).
 */
object HeartRatePower {
    const val GROSS_EFFICIENCY = 0.20
    const val MIN_HEART_RATE = 90

    fun metabolicWatts(heartRate: Int, rider: RiderProfile): Double {
        val kjPerMinute = if (rider.female) {
            -20.4022 + 0.4472 * heartRate - 0.1263 * rider.weightKg + 0.074 * rider.ageYears
        } else {
            -55.0969 + 0.6309 * heartRate + 0.1988 * rider.weightKg + 0.2017 * rider.ageYears
        }
        return kjPerMinute * 1000.0 / 60.0
    }

    fun rowingWatts(heartRate: Int, rider: RiderProfile): Double = metabolicWatts(heartRate, rider) * GROSS_EFFICIENCY
}

sealed interface CalibrationProgress {
    data class Waiting(val reason: String) : CalibrationProgress
    data class Settling(val level: Int, val remainingS: Int, val heartRate: Int) : CalibrationProgress
    data class Measuring(val level: Int, val remainingS: Int, val heartRate: Int, val levellingOff: Boolean) :
        CalibrationProgress
    data class Done(val level: Int, val factor: Double, val estimatedW: Int, val consoleW: Int) : CalibrationProgress
}

/**
 * Calibrates one resistance level at a time. At a fixed level a flywheel's real power and the
 * console's speed-based watts rise together, so one ratio per level is enough. The rider rows
 * steadily: 2 minutes for the heart rate to catch up with the effort, then at least 1 minute of
 * steady heart rate, which is compared with the console's watts over the same minute. Changing the
 * resistance starts on that level.
 */
class LevelCalibrator(private val rider: RiderProfile) {
    private class Sample(val atS: Double, val heartRate: Int, val consoleW: Int)

    private var level: Int? = null
    private var rowingSinceS: Double? = null
    private var lastActiveS: Double? = null
    private val window = ArrayDeque<Sample>()
    private val calibrated = mutableSetOf<Int>()
    private var progress: CalibrationProgress = CalibrationProgress.Waiting("Row steadily to start calibrating")

    fun feed(atS: Double, resistance: Int, consoleW: Int, heartRate: Int?): CalibrationProgress {
        if (resistance != level) {
            level = resistance
            restart("Row steadily to calibrate level $resistance")
        }
        if (resistance in calibrated) {
            return CalibrationProgress.Waiting(
                "Level $resistance is calibrated. Change the resistance to calibrate another level, or stop calibrating.",
            ).also { progress = it }
        }
        val active = consoleW > 0 && heartRate != null
        if (!active) {
            val pausedFor = lastActiveS?.let { atS - it } ?: Double.MAX_VALUE
            if (pausedFor > MAX_PAUSE_S) {
                restart(if (heartRate == null) "Waiting for the heart rate strap" else "Row steadily to calibrate level $resistance")
            }
            return progress // a short break, such as a lost strap reading, changes nothing
        }
        heartRate!!
        lastActiveS = atS
        val since = rowingSinceS ?: atS.also { rowingSinceS = it }
        val rowedS = atS - since
        if (rowedS < SETTLE_S) {
            return CalibrationProgress.Settling(resistance, (SETTLE_S + MEASURE_S - rowedS).toInt(), heartRate)
                .also { progress = it }
        }

        if (heartRate >= HeartRatePower.MIN_HEART_RATE) window.addLast(Sample(atS, heartRate, consoleW))
        while (window.isNotEmpty() && atS - window.first().atS > MEASURE_S) window.removeFirst()
        val spanS = if (window.isEmpty()) 0.0 else atS - window.first().atS
        val steady = heartRateIsSteady()
        if (spanS < MEASURE_S - SAMPLE_SLACK_S || !steady) {
            val remaining = (MEASURE_S - spanS).toInt().coerceAtLeast(0)
            return CalibrationProgress.Measuring(resistance, remaining, heartRate, levellingOff = !steady && remaining == 0)
                .also { progress = it }
        }

        val estimatedW = window.map { HeartRatePower.rowingWatts(it.heartRate, rider) }.average()
        val consoleAverageW = window.map { it.consoleW }.average()
        val factor = (estimatedW / consoleAverageW).coerceIn(MIN_FACTOR, MAX_FACTOR)
        calibrated += resistance
        return CalibrationProgress.Done(resistance, factor, estimatedW.toInt(), consoleAverageW.toInt())
            .also { progress = it }
    }

    /** Heart rate still climbing means it hasn't caught up with the effort yet. */
    private fun heartRateIsSteady(): Boolean {
        if (window.size < 6) return false
        val third = window.size / 3
        val early = window.take(third).map { it.heartRate }.average()
        val late = window.takeLast(third).map { it.heartRate }.average()
        return kotlin.math.abs(late - early) <= MAX_DRIFT_BPM
    }

    private fun restart(reason: String) {
        rowingSinceS = null
        lastActiveS = null
        window.clear()
        progress = CalibrationProgress.Waiting(reason)
    }

    companion object {
        const val SETTLE_S = 120.0
        const val MEASURE_S = 60.0
        const val MAX_PAUSE_S = 8.0
        const val MAX_DRIFT_BPM = 5.0
        const val MIN_FACTOR = 1.0
        const val MAX_FACTOR = 8.0
        private const val SAMPLE_SLACK_S = 2.0 // frames arrive every 0.3-1 s
    }
}

fun describe(progress: CalibrationProgress): String = when (progress) {
    is CalibrationProgress.Waiting -> progress.reason
    is CalibrationProgress.Settling ->
        "Calibrating level ${progress.level}: keep a steady pace · ${formatPace(progress.remainingS)} left · HR ${progress.heartRate}"
    is CalibrationProgress.Measuring ->
        if (progress.levellingOff) "Calibrating level ${progress.level}: waiting for the heart rate to level off · HR ${progress.heartRate}"
        else "Calibrating level ${progress.level}: measuring · ${formatPace(progress.remainingS.coerceAtLeast(1))} left · HR ${progress.heartRate}"
    is CalibrationProgress.Done ->
        "Level ${progress.level} calibrated: ×%.2f (about %d W from heart rate, %d W on the console). Change the resistance to calibrate another level."
            .format(progress.factor, progress.estimatedW, progress.consoleW)
}
