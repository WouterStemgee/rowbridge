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

    // Rower Data flag bits. Bit 0 ("More Data") stays 0: stroke rate and count are included.
    private const val TOTAL_DISTANCE = 1 shl 2
    private const val INSTANT_PACE = 1 shl 3
    private const val INSTANT_POWER = 1 shl 5
    private const val EXPENDED_ENERGY = 1 shl 8
    private const val HEART_RATE = 1 shl 9
    private const val ELAPSED_TIME = 1 shl 11

    private const val ENERGY_PER_HOUR_UNKNOWN = 0xFFFF
    private const val ENERGY_PER_MINUTE_UNKNOWN = 0xFF

    /** Cadence, total distance, pace, expended energy, heart rate, elapsed time, power; no target settings. */
    val FEATURE_VALUE: ByteArray = run {
        val features = listOf(1, 2, 5, 9, 10, 12, 14).sumOf { 1 shl it }
        littleEndian(features, 4) + ByteArray(4)
    }

    /** Advertised FTMS service data: Flags (machine available) + Fitness Machine Type (bit 4 = rower). */
    val ADVERTISED_SERVICE_DATA: ByteArray = byteArrayOf(0x01, 0x10, 0x00)

    const val REQUEST_CONTROL = 0x00
    const val RESET = 0x01
    const val START_OR_RESUME = 0x07
    const val STOP_OR_PAUSE = 0x08
    private val ACCEPTED_OP_CODES = setOf(REQUEST_CONTROL, RESET, START_OR_RESUME, STOP_OR_PAUSE)
    private const val RESPONSE_CODE = 0x80
    private const val RESULT_SUCCESS = 0x01
    private const val RESULT_NOT_SUPPORTED = 0x02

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

    /** Answer to a Control Point write, or null for an empty write. */
    fun controlPointResponse(request: ByteArray): ByteArray? {
        val opCode = request.firstOrNull()?.toInt()?.and(0xFF) ?: return null
        val result = if (opCode in ACCEPTED_OP_CODES) RESULT_SUCCESS else RESULT_NOT_SUPPORTED
        return byteArrayOf(RESPONSE_CODE.toByte(), opCode.toByte(), result.toByte())
    }
}

private fun littleEndian(value: Int, size: Int): ByteArray = ByteArray(size) { (value shr (8 * it)).toByte() }

private fun ByteArrayOutputStream.writeUnsigned(value: Int, size: Int) {
    val max = (1L shl (8 * size)) - 1
    write(littleEndian(value.toLong().coerceIn(0, max).toInt(), size))
}

private fun ByteArrayOutputStream.writeSigned16(value: Int) =
    write(littleEndian(value.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()), 2))
