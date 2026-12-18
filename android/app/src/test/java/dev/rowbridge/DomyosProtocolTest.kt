package dev.rowbridge

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DomyosProtocolTest {

    private fun statusFrame(strokes: Int = 0, pace: Int = 0, spm: Int = 0, kcal: Int = 0, distanceX10: Int = 0): ByteArray {
        val frame = ByteArray(DomyosProtocol.STATUS_FRAME_LENGTH)
        frame[0] = 0xF0.toByte()
        frame[1] = 0xBC.toByte()
        frame[2] = (strokes shr 8).toByte(); frame[3] = strokes.toByte()
        frame[6] = (pace shr 8).toByte(); frame[7] = pace.toByte()
        frame[9] = spm.toByte()
        frame[10] = (kcal shr 8).toByte(); frame[11] = kcal.toByte()
        frame[12] = (distanceX10 shr 8).toByte(); frame[13] = distanceX10.toByte()
        frame[14] = 5
        frame[18] = 140.toByte()
        frame[24] = 1 // workout running, as in every frame of a normal session
        return frame
    }

    @Test
    fun shortCommandsCarryAValidChecksum() {
        val commands = (DomyosProtocol.START_WORKOUT + DomyosProtocol.STOP_WORKOUT).map { it.bytes }
            .filter { it[0] == DomyosProtocol.FRAME_START && it.size <= 4 } + listOf(DomyosProtocol.POLL)
        for (command in commands) {
            assertEquals(command.last().toInt() and 0xFF, DomyosProtocol.checksum(command.copyOf(command.size - 1)))
        }
    }

    @Test
    fun splitCommandsCarryAValidChecksumWhenJoined() {
        val writes = DomyosProtocol.START_WORKOUT.map { it.bytes }
        for ((head, tail) in listOf(7 to 8, 9 to 10, 11 to 12, 13 to 14)) {
            val command = writes[head] + writes[tail]
            assertEquals(DomyosProtocol.checksum(command.copyOf(command.size - 1)), command.last().toInt() and 0xFF)
        }
    }

    @Test
    fun parsesQzByteOffsets() {
        val reading = DomyosProtocol.parseStatusFrame(statusFrame(strokes = 132, pace = 125, spm = 24, kcal = 45, distanceX10 = 3))
        assertEquals(ConsoleReading(132, 125, 24, 45, 0.3, 5, 140), reading)
    }

    @Test
    fun parsesARealFrameFromTheRower() {
        // Captured from a Domyos 500B console: stroke 21, 3:59 /500m, 26 spm, 3 kcal.
        val reading = DomyosProtocol.parseStatusFrame(hex("f0bc0015632400ef001a000300000400010000003d0000000197"))
        assertEquals(21, reading.strokeCount)
        assertEquals(239, reading.paceSPer500m)
        assertEquals(26, reading.strokeRateSpm)
        assertEquals(3, reading.energyKcal)
        assertEquals(4, reading.resistance)
        assertEquals(true, reading.workoutRunning)
    }

    @Test
    fun recognisesAConsoleThatIsNotRunningAWorkout() {
        // Captured after a reconnect: alive (resistance 4) but byte 24 is 00 and it counts nothing.
        val reading = DomyosProtocol.parseStatusFrame(hex("f0bc" + "00".repeat(12) + "04" + "0001000000" + "51" + "000000" + "00" + "02"))
        assertEquals(false, reading.workoutRunning)
        assertEquals(4, reading.resistance)
    }

    @Test
    fun assemblerJoinsAFrameSplitOverTwoNotifications() {
        val frame = statusFrame(strokes = 7)
        val assembler = FrameAssembler()
        assertNull(assembler.feed(frame.copyOfRange(0, 20)))
        assertArrayEquals(frame, assembler.feed(frame.copyOfRange(20, frame.size)))
    }

    @Test
    fun assemblerSkipsShortRepliesBeforeAStatusFrame() {
        val frame = statusFrame(strokes = 3)
        val assembler = FrameAssembler()
        assertNull(assembler.feed(hex("f0c9b9")))
        assertArrayEquals(frame, assembler.feed(frame))
    }
}
