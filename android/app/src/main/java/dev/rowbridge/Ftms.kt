package dev.rowbridge

import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Bluetooth Fitness Machine Service (FTMS) encoding for a rower, ported from rowerbridge/ftms.py.
 * Layouts follow FTMS 1.0: Rower Data 4.8, Fitness Machine Feature 4.3, Control Point 4.16.
 */
object Ftms {
    fun sigUuid(shortUuid: Int): UUID = UUID.fromString("0000%04x-0000-1000-8000-00805f9b34fb".format(shortUuid))

    val SERVICE: UUID = sigUuid(0x1826)
    val FEATURE: UUID = sigUuid(0x2ACC)
    val ROWER_DATA: UUID = sigUuid(0x2AD1)
    val CONTROL_POINT: UUID = sigUuid(0x2AD9)
    val STATUS: UUID = sigUuid(0x2ADA)
    val CLIENT_CONFIG: UUID = sigUuid(0x2902)
    val RESISTANCE_RANGE: UUID = sigUuid(0x2AD6)
    val POWER_RANGE: UUID = sigUuid(0x2AD8)

    // Rower Data flag bits. Bit 0 ("More Data") stays 0: stroke rate and count are included.
    private const val TOTAL_DISTANCE = 1 shl 2
    private const val INSTANT_PACE = 1 shl 3
    private const val INSTANT_POWER = 1 shl 5
    private const val EXPENDED_ENERGY = 1 shl 8
    private const val HEART_RATE = 1 shl 9
    private const val ELAPSED_TIME = 1 shl 11

    private const val ENERGY_PER_HOUR_UNKNOWN = 0xFFFF
    private const val ENERGY_PER_MINUTE_UNKNOWN = 0xFF

    /**
     * Machine features: cadence, total distance, pace, expended energy, heart rate, elapsed time, power.
     * Target settings: resistance level and power, so training apps can send them.
     */
    val FEATURE_VALUE: ByteArray = run {
        val features = listOf(1, 2, 5, 9, 10, 12, 14).sumOf { 1 shl it }
        val targets = listOf(2, 3).sumOf { 1 shl it }
        littleEndian(features, 4) + littleEndian(targets, 4)
    }

    /** Supported Resistance Level Range (4.13): minimum, maximum and step, in tenths of a level. */
    val RESISTANCE_RANGE_VALUE: ByteArray =
        littleEndian(DomyosProtocol.MIN_RESISTANCE * 10, 2) + littleEndian(DomyosProtocol.MAX_RESISTANCE * 10, 2) + littleEndian(10, 2)

    /** Supported Power Range (4.15): 0-1000 W in steps of 1 W. */
    val POWER_RANGE_VALUE: ByteArray = littleEndian(0, 2) + littleEndian(1000, 2) + littleEndian(1, 2)

    /** Advertised FTMS service data: Flags (machine available) + Fitness Machine Type (bit 4 = rower). */
    val ADVERTISED_SERVICE_DATA: ByteArray = byteArrayOf(0x01, 0x10, 0x00)

    const val REQUEST_CONTROL = 0x00
    const val RESET = 0x01
    const val START_OR_RESUME = 0x07
    const val STOP_OR_PAUSE = 0x08
    const val SET_TARGET_RESISTANCE = 0x04
    const val SET_TARGET_POWER = 0x05
    private const val RESPONSE_CODE = 0x80
    private const val RESULT_SUCCESS = 0x01
    private const val RESULT_NOT_SUPPORTED = 0x02
    private const val RESULT_INVALID_PARAMETER = 0x03

    /** One Rower Data notification, at most 20 bytes so it fits any BLE link. */
    fun encodeRowerData(state: RowingState): ByteArray {
        var flags = TOTAL_DISTANCE or INSTANT_PACE or INSTANT_POWER or EXPENDED_ENERGY or ELAPSED_TIME
        if (state.heartRateBpm != null) flags = flags or HEART_RATE

        val out = ByteArrayOutputStream()
        out.writeUnsigned(flags, 2)
        out.writeUnsigned(state.strokeRateSpm * 2, 1) // resolution 0.5 strokes/min
        out.writeUnsigned(state.strokeCount, 2)
        out.writeUnsigned(state.distanceM.roundToInt(), 3)
        out.writeUnsigned(state.paceSPer500m, 2)
        out.writeSigned16(state.powerW)
        out.writeUnsigned(state.energyKcal, 2)
        out.writeUnsigned(ENERGY_PER_HOUR_UNKNOWN, 2)
        out.writeUnsigned(ENERGY_PER_MINUTE_UNKNOWN, 1)
        state.heartRateBpm?.let { out.writeUnsigned(it, 1) }
        out.writeUnsigned(state.elapsedS, 2)
        return out.toByteArray()
    }

    /** What a training app asked for through the Control Point. */
    sealed interface AppCommand {
        data object RequestControl : AppCommand
        data object Reset : AppCommand
        data object StartOrResume : AppCommand
        data object StopOrPause : AppCommand
        data class TargetResistance(val level: Double) : AppCommand
        data class TargetPower(val watts: Int) : AppCommand
        data class Unsupported(val opCode: Int) : AppCommand
    }

    /** Decodes a Control Point write; null for an empty or truncated one. */
    fun parseControlPoint(request: ByteArray): AppCommand? {
        val opCode = request.firstOrNull()?.toInt()?.and(0xFF) ?: return null
        return when (opCode) {
            REQUEST_CONTROL -> AppCommand.RequestControl
            RESET -> AppCommand.Reset
            START_OR_RESUME -> AppCommand.StartOrResume
            STOP_OR_PAUSE -> AppCommand.StopOrPause
            // FTMS 1.0 sends one unsigned byte; later revisions a signed 16-bit value. Both in tenths.
            SET_TARGET_RESISTANCE -> when (request.size) {
                2 -> AppCommand.TargetResistance((request[1].toInt() and 0xFF) / 10.0)
                in 3..Int.MAX_VALUE -> AppCommand.TargetResistance(signed16(request, 1) / 10.0)
                else -> null
            }
            SET_TARGET_POWER -> if (request.size >= 3) AppCommand.TargetPower(signed16(request, 1)) else null
            else -> AppCommand.Unsupported(opCode)
        }
    }

    /** Answer to a Control Point write, or null for an empty write. */
    fun controlPointResponse(request: ByteArray): ByteArray? {
        val opCode = request.firstOrNull()?.toInt()?.and(0xFF) ?: return null
        val result = when (parseControlPoint(request)) {
            null -> RESULT_INVALID_PARAMETER
            is AppCommand.Unsupported -> RESULT_NOT_SUPPORTED
            else -> RESULT_SUCCESS
        }
        return byteArrayOf(RESPONSE_CODE.toByte(), opCode.toByte(), result.toByte())
    }

    fun describe(command: AppCommand): String = when (command) {
        AppCommand.RequestControl -> "Request control"
        AppCommand.Reset -> "Reset"
        AppCommand.StartOrResume -> "Start or resume"
        AppCommand.StopOrPause -> "Stop or pause"
        is AppCommand.TargetResistance -> "Set resistance to %.1f".format(command.level)
        is AppCommand.TargetPower -> "Set target power to ${command.watts} W"
        is AppCommand.Unsupported -> "Unsupported command 0x%02x".format(command.opCode)
    }

    private fun signed16(bytes: ByteArray, index: Int): Int =
        ((bytes[index].toInt() and 0xFF) or (bytes[index + 1].toInt() shl 8)).toShort().toInt()
}

private fun littleEndian(value: Int, size: Int): ByteArray = ByteArray(size) { (value shr (8 * it)).toByte() }

private fun ByteArrayOutputStream.writeUnsigned(value: Int, size: Int) {
    val max = (1L shl (8 * size)) - 1
    write(littleEndian(value.toLong().coerceIn(0, max).toInt(), size))
}

private fun ByteArrayOutputStream.writeSigned16(value: Int) =
    write(littleEndian(value.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()), 2))
