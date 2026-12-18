package dev.rowbridge

import java.util.UUID

/**
 * Decathlon Domyos console protocol, as spoken by the Domyos 500B rower.
 * Ported from QZ (qdomyos-zwift), src/devices/domyosrower/domyosrower.cpp, via rowerbridge/domyos.py.
 * Commands go to the write characteristic; the console answers each poll with a 26-byte status frame.
 */
object DomyosProtocol {
    val SERVICE: UUID = UUID.fromString("49535343-fe7d-4ae5-8fa9-9fafd205e455")
    val WRITE_CHAR: UUID = UUID.fromString("49535343-8841-43f4-a8d4-ecbe34729bb3")
    val NOTIFY_CHAR: UUID = UUID.fromString("49535343-1e4d-4bd9-ba61-23c647249616")
    const val NAME_PREFIX = "DOMYOS-ROW"

    const val FRAME_START: Byte = 0xF0.toByte()
    const val STATUS_FRAME_LENGTH = 26

    val POLL: ByteArray = hex("f0ac9c")

    /**
     * QZ's btinit_changyow(startTape = false), one BLE write per entry: the start-up the Mac bridge used,
     * which leaves the console showing its own numbers. Long commands are split over two writes
     * (20 bytes each by default); the last one goes without its tail, exactly as QZ sends it.
     */
    val INIT_WRITES: List<Command> = listOf(
        Command(hex("f0c801b9"), waitForReply = true),
        Command(hex("f0c9b9"), waitForReply = true),
        Command(hex("f0a393"), waitForReply = true),
        Command(hex("f0a494"), waitForReply = true),
        Command(hex("f0a595"), waitForReply = true),
        Command(hex("f0ab9b"), waitForReply = true),
        Command(hex("f0c403b7"), waitForReply = true),
        Command(hex("f0adffffffffffffffffffffffffffffffff01ff"), waitForReply = false),
        Command(hex("ffff8b"), waitForReply = true), // turns on the console's Bluetooth icon
        Command(hex("f0cb020008ffffffffffffffffffffffffff0100"), waitForReply = false),
        Command(hex("0001ffffffffb6"), waitForReply = true), // shows the Bluetooth word on the console
        Command(hex("f0adffff0005ffffffffffffff0000ffffff01ff"), waitForReply = false),
    )

    /** QZ's start-up with startTape = true: completes the last command and starts a workout. Sent only on request. */
    val START_WORKOUT: List<Command> = INIT_WRITES + listOf(
        Command(hex("ffff94"), waitForReply = true),
        Command(hex("f0cbffffffffffffffffffffffff01001401ffff"), waitForReply = false),
        Command(hex("ffffffffffffbd"), waitForReply = true),
    )

    /** QZ's "stop tape": ends the workout on the console. Sent only on request. */
    val STOP_WORKOUT: List<Command> = listOf(Command(hex("f0c800b8"), waitForReply = true))

    const val MIN_RESISTANCE = 1
    const val MAX_RESISTANCE = 15

    /**
     * QZ's forceResistance for Domyos rowers: 23 bytes with the level at byte 10, sent as 20 + 3 bytes.
     * Levels outside 1-15 are clamped, as QZ does. Not yet confirmed on a 500B: the console's next
     * status frame (byte 14) shows whether it took the new level.
     */
    fun setResistance(level: Int): List<Command> {
        val bytes = hex("f0ad" + "ff".repeat(15) + "0001ffffff" + "00")
        bytes[10] = level.coerceIn(MIN_RESISTANCE, MAX_RESISTANCE).toByte()
        bytes[22] = checksum(bytes.copyOf(22)).toByte()
        return listOf(
            Command(bytes.copyOfRange(0, 20), waitForReply = false),
            Command(bytes.copyOfRange(20, 23), waitForReply = true),
        )
    }

    /** Domyos commands end with the low byte of the sum of all bytes before it. */
    fun checksum(data: ByteArray): Int = data.sumOf { it.toInt() and 0xFF } and 0xFF

    fun parseStatusFrame(frame: ByteArray): ConsoleReading {
        require(frame.size == STATUS_FRAME_LENGTH) {
            "status frame must be $STATUS_FRAME_LENGTH bytes, got ${frame.size}"
        }
        return ConsoleReading(
            strokeCount = frame.uint16BigEndian(2),
            paceSPer500m = frame.uint16BigEndian(6),
            strokeRateSpm = frame.uint8(9),
            energyKcal = frame.uint16BigEndian(10),
            consoleDistanceKm = frame.uint16BigEndian(12) / 10.0,
            resistance = frame.uint8(14),
            heartRateBpm = frame.uint8(18),
            workoutRunning = frame.uint8(24) == 1,
        )
    }
}

class Command(val bytes: ByteArray, val waitForReply: Boolean)

/** One status frame. Console distance counts in steps of 100 m (confirmed against the console). */
data class ConsoleReading(
    val strokeCount: Int,
    val paceSPer500m: Int,
    val strokeRateSpm: Int,
    val energyKcal: Int,
    val consoleDistanceKm: Double,
    val resistance: Int,
    val heartRateBpm: Int,
    /** Byte 24: 01 while the console runs a workout. After a reconnect it can be 00, and then it counts nothing. */
    val workoutRunning: Boolean = true,
)

/** Rebuilds status frames in case the console splits them over several notifications. */
class FrameAssembler {
    private var buffer = ByteArray(0)

    fun feed(chunk: ByteArray): ByteArray? {
        buffer = if (chunk.firstOrNull() == DomyosProtocol.FRAME_START) chunk.copyOf() else buffer + chunk
        if (buffer.size != DomyosProtocol.STATUS_FRAME_LENGTH) return null
        return buffer.also { buffer = ByteArray(0) }
    }
}

fun hex(text: String): ByteArray = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

private fun ByteArray.uint8(index: Int): Int = this[index].toInt() and 0xFF

private fun ByteArray.uint16BigEndian(index: Int): Int = (uint8(index) shl 8) or uint8(index + 1)
