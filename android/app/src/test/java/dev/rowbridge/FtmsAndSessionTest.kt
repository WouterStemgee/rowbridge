package dev.rowbridge

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Expected bytes come from the Python bridge (rowerbridge/ftms.py), which MyWhoosh-style decoders accept. */
class FtmsAndSessionTest {

    private val rowing = RowingState(
        strokeRateSpm = 24, strokeCount = 132, distanceM = 845.4, paceSPer500m = 125,
        powerW = 179, energyKcal = 45, heartRateBpm = 140, elapsedS = 192,
    )

    @Test
    fun rowerDataMatchesThePythonBridge() {
        assertArrayEquals(hex("2c0b3084004d03007d00b3002d00ffffff8cc000"), Ftms.encodeRowerData(rowing))
        assertArrayEquals(hex("2c093084004d03007d00b3002d00ffffffc000"), Ftms.encodeRowerData(rowing.copy(heartRateBpm = null)))
    }

    @Test
    fun rowerDataFitsInOneDefaultBlePacket() {
        assertEquals(true, Ftms.encodeRowerData(rowing).size <= 20)
    }

    @Test
    fun featureValueMatchesThePythonBridge() {
        // The Python bridge's features, plus resistance and power targets (target setting bits 2 and 3).
        assertArrayEquals(hex("265600000c000000"), Ftms.FEATURE_VALUE)
    }

    @Test
    fun controlPointAcceptsSessionCommandsAndRejectsTheRest() {
        assertArrayEquals(hex("800001"), Ftms.controlPointResponse(hex("00")))
        assertArrayEquals(hex("800701"), Ftms.controlPointResponse(hex("07")))
        assertArrayEquals(hex("800501"), Ftms.controlPointResponse(hex("056400"))) // set target power
        assertArrayEquals(hex("801102"), Ftms.controlPointResponse(hex("110000000000"))) // bike simulation
        assertArrayEquals(hex("800503"), Ftms.controlPointResponse(hex("05"))) // target power without a value
        assertNull(Ftms.controlPointResponse(ByteArray(0)))
    }

    @Test
    fun twoMinuteSplitIsAbout203Watts() {
        assertEquals(202.5, wattsFromPace(120), 0.5) // Concept2 publishes 2:00 /500m as 203 W
        assertEquals(0.0, wattsFromPace(0), 0.0)
    }

    private fun moving(strokes: Int = 1, kcal: Int = 0) = ConsoleReading(strokes, 125, 24, kcal, 0.0, 1, 0)

    @Test
    fun distanceAndTimeAccumulateOnlyWhileRowing() {
        var now = 100.0
        val session = RowingSession { now }
        session.update(moving())
        repeat(10) {
            now += 1
            session.update(moving())
        }
        val afterTen = session.latest
        assertEquals(40.0, afterTen.distanceM, 0.001) // 4 m/s for 10 s
        assertEquals(10, afterTen.elapsedS)
        assertNull(afterTen.heartRateBpm)

        now += 1
        val stopped = session.update(moving().copy(strokeRateSpm = 0, paceSPer500m = 0))
        assertEquals(40.0, stopped.distanceM, 0.001)
        assertEquals(10, stopped.elapsedS)
        assertEquals(0, stopped.powerW)
    }

    @Test
    fun aLongGapIsAPauseNotRowing() {
        var now = 100.0
        val session = RowingSession { now }
        session.update(moving())
        now += 60 // console asleep or reconnecting
        val afterGap = session.update(moving())
        assertEquals(0.0, afterGap.distanceM, 0.001)
        assertEquals(0, afterGap.elapsedS)
    }

    @Test
    fun strokesAndCaloriesCarryOnWhenTheConsoleRestartsItsCounters() {
        val session = RowingSession { 0.0 }
        session.update(moving(strokes = 40, kcal = 6))
        session.consoleRestarted()
        val afterReconnect = session.update(moving(strokes = 2, kcal = 0))
        assertEquals(42, afterReconnect.strokeCount)
        assertEquals(6, afterReconnect.energyKcal)

        val consoleResetWithoutReconnect = session.update(moving(strokes = 1, kcal = 0))
        assertEquals(43, consoleResetWithoutReconnect.strokeCount)
    }

    @Test
    fun powerFactorScalesOnlyTheWatts() {
        val scaled = rowing.withPowerFactor(2.5)
        assertEquals(448, scaled.powerW) // 179 W x 2.5, rounded
        assertEquals(rowing.paceSPer500m, scaled.paceSPer500m)
        assertEquals(rowing.distanceM, scaled.distanceM, 0.0)
        assertEquals(1.0, PowerFactor.clamp(0.5), 0.0)
        assertEquals(5.0, PowerFactor.clamp(9.0), 0.0)
    }

    @Test
    fun pausedKeepsTotalsButShowsNoEffort() {
        val paused = rowing.paused()
        assertEquals(132, paused.strokeCount)
        assertEquals(0, paused.powerW)
        assertEquals(0, paused.paceSPer500m)
    }
}
