package dev.rowbridge

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Multiplier on the console's watts, which are estimated from flywheel speed alone and run low.
 * Per resistance level from a heart rate calibration where there is one; levels in between are
 * interpolated, levels outside use the nearest calibrated one. Without any calibration, the
 * rider's manual factor. Saved on the phone; the running bridge reads it on every update.
 */
object PowerFactor {
    const val MIN = 1.0
    const val MAX = 5.0
    const val STEP = 0.25
    private const val PREFS = "rowbridge"
    private const val KEY_MANUAL = "power_factor"
    private const val KEY_CALIBRATED = "calibrated_levels" // "4:3.100,6:2.800"

    @Volatile var manual: Double = MIN
        private set

    @Volatile var calibrated: Map<Int, Double> = emptyMap()
        private set

    /** (manual factor, calibrated levels), for screens that show them live. */
    private val mutableSettings = MutableStateFlow(MIN to emptyMap<Int, Double>())
    val settings: StateFlow<Pair<Double, Map<Int, Double>>> = mutableSettings

    private fun changed() {
        mutableSettings.value = manual to calibrated
    }

    fun load(context: Context) {
        val prefs = prefs(context)
        manual = prefs.getFloat(KEY_MANUAL, MIN.toFloat()).toDouble()
        calibrated = parse(prefs.getString(KEY_CALIBRATED, "") ?: "")
        changed()
    }

    /** Set the manual factor, rounded to [STEP] and kept in range, and save it. */
    fun setManual(context: Context, factor: Double) {
        manual = clamp(Math.round(factor / STEP) * STEP)
        prefs(context).edit().putFloat(KEY_MANUAL, manual.toFloat()).apply()
        changed()
    }

    /** Move the manual factor by [steps] (negative to lower it), keep it in range, save it. */
    fun change(context: Context, steps: Int): Double {
        manual = clamp(manual + steps * STEP)
        prefs(context).edit().putFloat(KEY_MANUAL, manual.toFloat()).apply()
        changed()
        return manual
    }

    fun saveCalibrated(context: Context, level: Int, factor: Double) {
        calibrated = calibrated + (level to factor)
        prefs(context).edit().putString(KEY_CALIBRATED, format(calibrated)).apply()
        changed()
    }

    fun clearCalibration(context: Context) {
        calibrated = emptyMap()
        prefs(context).edit().remove(KEY_CALIBRATED).apply()
        changed()
    }

    fun current(resistance: Int): Double = factorFor(resistance, calibrated, manual)

    fun label(): String =
        if (calibrated.isEmpty()) "Power factor ×%.2f".format(manual)
        else "Calibrated " + calibrated.toSortedMap().entries.joinToString(", ") { "L${it.key} ×%.2f".format(it.value) }

    fun clamp(factor: Double): Double = factor.coerceIn(MIN, MAX)

    fun factorFor(resistance: Int, calibrated: Map<Int, Double>, manual: Double): Double {
        calibrated[resistance]?.let { return it }
        val below = calibrated.keys.filter { it < resistance }.maxOrNull()
        val above = calibrated.keys.filter { it > resistance }.minOrNull()
        return when {
            below != null && above != null -> {
                val share = (resistance - below).toDouble() / (above - below)
                calibrated.getValue(below) + share * (calibrated.getValue(above) - calibrated.getValue(below))
            }
            below != null -> calibrated.getValue(below)
            above != null -> calibrated.getValue(above)
            else -> manual
        }
    }

    fun parse(text: String): Map<Int, Double> = text.split(',').mapNotNull { entry ->
        val parts = entry.split(':')
        if (parts.size != 2) return@mapNotNull null
        val level = parts[0].toIntOrNull() ?: return@mapNotNull null
        val factor = parts[1].toDoubleOrNull() ?: return@mapNotNull null
        level to factor
    }.toMap()

    fun format(levels: Map<Int, Double>): String =
        levels.toSortedMap().entries.joinToString(",") { "${it.key}:%.3f".format(Locale.ROOT, it.value) }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/** The state with a power factor applied to the watts. */
fun RowingState.withPowerFactor(factor: Double): RowingState = copy(powerW = (powerW * factor).roundToInt())
