package dev.rowbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GuidanceTest {
    private val running = BridgeState(running = true, phoneName = "Pixel 8 Pro", advertising = true)

    @Test
    fun theNextStepFollowsWhatIsStillMissing() {
        assertEquals("Allow Bluetooth", nextStep(BridgeState(), bluetoothAllowed = false)?.title)
        assertEquals("Wake the rower", nextStep(running, bluetoothAllowed = true)?.title)
        val rowerOn = running.copy(rower = RowerLink.CONNECTED)
        assertEquals("Pair in your training app", nextStep(rowerOn, bluetoothAllowed = true)?.title)
        assertNull(nextStep(rowerOn.copy(appsReceiving = 1), bluetoothAllowed = true))
    }

    @Test
    fun aSleepingRowerIsExplainedRatherThanTreatedAsMissing() {
        val asleep = running.copy(rower = RowerLink.ASLEEP, appsReceiving = 1)
        assertEquals("The rower is asleep", nextStep(asleep, bluetoothAllowed = true)?.title)
        assertEquals("Asleep", rowerLabel(asleep).first)
    }

    @Test
    fun thePairingStepNamesThePhone() {
        val step = setupSteps(running.copy(rower = RowerLink.CONNECTED), bluetoothAllowed = true)[2]
        assertEquals(true, step.detail.contains("“Pixel 8 Pro”"))
        assertEquals("Waiting" to "Pair “Pixel 8 Pro”", appLabel(running))
        assertEquals("Receiving" to "1 app", appLabel(running.copy(appsReceiving = 1)))
    }

    @Test
    fun calibrationProgressRunsFromStartToFinish() {
        assertEquals(0f, calibrationFraction(CalibrationProgress.Settling(4, 180, 120)), 0.001f)
        assertEquals(0.5f, calibrationFraction(CalibrationProgress.Settling(4, 90, 130)), 0.001f)
        assertEquals(1f, calibrationFraction(CalibrationProgress.Done(4, 3.8, 112, 29)), 0.001f)
    }

    @Test
    fun numbersAreFormattedForTheScreen() {
        assertEquals("3:45", formatPace(225))
        assertEquals("12:05", formatDuration(725))
        assertEquals("1:02:03", formatDuration(3723))
        assertEquals("845" to "m", formatDistance(845.4))
        assertEquals("%.2f".format(12.35) to "km", formatDistance(12_345.0)) // in the phone's own number format
    }
}
