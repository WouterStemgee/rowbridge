package dev.rowbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CalibrationTest {
    private val rider = RiderProfile(ageYears = 30, weightKg = 60.0, female = true)

    @Test
    fun keytelFormulaGivesRowingWattsFromHeartRate() {
        // Female: -20.4022 + 0.4472*140 - 0.1263*60 + 0.074*30 = 36.848 kJ/min = 614.1 W; 20 % on the handle.
        assertEquals(122.8, HeartRatePower.rowingWatts(140, rider), 0.1)
        // Male, 35 y, 80 kg, 150 bpm: 62.502 kJ/min = 1041.7 W -> 208.3 W.
        assertEquals(208.3, HeartRatePower.rowingWatts(150, RiderProfile(35, 80.0, female = false)), 0.1)
    }

    @Test
    fun aSteadyThreeMinutesCalibratesTheLevel() {
        val calibrator = LevelCalibrator(rider)
        var progress: CalibrationProgress = CalibrationProgress.Waiting("")
        for (second in 0..60) progress = calibrator.feed(second.toDouble(), 4, 30, 140)
        assertTrue(progress is CalibrationProgress.Settling)
        for (second in 61..185) {
            progress = calibrator.feed(second.toDouble(), 4, 30, 140)
            if (progress is CalibrationProgress.Done) break
        }
        progress as CalibrationProgress.Done
        assertEquals(4, progress.level)
        assertEquals(122.8 / 30, progress.factor, 0.01)
        assertTrue(calibrator.feed(186.0, 4, 30, 140) is CalibrationProgress.Waiting) // level 4 is done
    }

    @Test
    fun aClimbingHeartRateIsNotUsedUntilItLevelsOff() {
        val calibrator = LevelCalibrator(rider)
        var progress: CalibrationProgress = CalibrationProgress.Waiting("")
        for (second in 0..240) progress = calibrator.feed(second.toDouble(), 4, 30, 100 + second / 4)
        assertTrue(progress is CalibrationProgress.Measuring && progress.levellingOff)
    }

    @Test
    fun changingTheResistanceStartsOverOnTheNewLevel() {
        val calibrator = LevelCalibrator(rider)
        for (second in 0..150) calibrator.feed(second.toDouble(), 4, 30, 140)
        val progress = calibrator.feed(151.0, 6, 32, 140) as CalibrationProgress.Settling
        assertEquals(6, progress.level)
        assertEquals(180, progress.remainingS)
    }

    @Test
    fun aShortDropOutDoesNotRestartButAStopDoes() {
        val calibrator = LevelCalibrator(rider)
        for (second in 0..100) calibrator.feed(second.toDouble(), 4, 30, 140)
        calibrator.feed(102.0, 4, 30, null) // strap reading missed
        val resumed = calibrator.feed(103.0, 4, 30, 140) as CalibrationProgress.Settling
        assertTrue(resumed.remainingS < 90)
        calibrator.feed(104.0, 4, 0, 140)
        calibrator.feed(120.0, 4, 0, 140) // stopped rowing for 16 s
        val restarted = calibrator.feed(121.0, 4, 30, 140) as CalibrationProgress.Settling
        assertEquals(180, restarted.remainingS)
    }

    @Test
    fun levelsWithoutTheirOwnCalibrationUseTheirNeighbours() {
        val levels = mapOf(2 to 3.0, 6 to 5.0)
        assertEquals(3.0, PowerFactor.factorFor(2, levels, 1.5), 0.0)
        assertEquals(4.0, PowerFactor.factorFor(4, levels, 1.5), 1e-9)
        assertEquals(3.0, PowerFactor.factorFor(1, levels, 1.5), 0.0)
        assertEquals(5.0, PowerFactor.factorFor(8, levels, 1.5), 0.0)
        assertEquals(1.5, PowerFactor.factorFor(4, emptyMap(), 1.5), 0.0)
    }

    @Test
    fun calibratedLevelsSurviveSavingAndLoading() {
        val levels = mapOf(6 to 2.8, 4 to 3.1)
        assertEquals("4:3.100,6:2.800", PowerFactor.format(levels))
        assertEquals(levels, PowerFactor.parse(PowerFactor.format(levels)))
        assertEquals(emptyMap<Int, Double>(), PowerFactor.parse(""))
    }

    @Test
    fun heartRateMeasurementIsReadInBothFormats() {
        assertEquals(72, HeartRateLink.parseMeasurement(hex("0048")))
        assertEquals(300, HeartRateLink.parseMeasurement(hex("012c01")))
        assertEquals(140, HeartRateLink.parseMeasurement(hex("168c0402"))) // with RR intervals, as a TICKR sends
        assertNull(HeartRateLink.parseMeasurement(hex("00")))
    }

    @Test
    fun strapsAreRecognisedByName() {
        assertTrue(HeartRateLink.looksLikeAStrap("TICKR 8C1F"))
        assertTrue(HeartRateLink.looksLikeAStrap("HRM-Pro:123456"))
        assertTrue(!HeartRateLink.looksLikeAStrap("Domyos-ROW-1234"))
        assertTrue(!HeartRateLink.looksLikeAStrap(null))
    }
}
