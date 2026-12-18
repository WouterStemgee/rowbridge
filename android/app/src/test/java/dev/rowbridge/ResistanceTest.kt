package dev.rowbridge

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ResistanceTest {
    @Test
    fun setResistanceMatchesQzsCommand() {
        val (first, second) = DomyosProtocol.setResistance(4)
        val bytes = first.bytes + second.bytes
        assertEquals(20, first.bytes.size)
        assertEquals(3, second.bytes.size)
        // QZ domyosrower::forceResistance: f0 ad, ff x15, 00 01 ff ff ff, sum; level in byte 10.
        assertArrayEquals(hex("f0ad" + "ff".repeat(8) + "04" + "ff".repeat(6) + "0001ffffff" + "91"), bytes)
        assertEquals(DomyosProtocol.checksum(bytes.copyOf(22)), bytes[22].toInt() and 0xFF)
        assertEquals(false, first.waitForReply)
        assertEquals(true, second.waitForReply)
    }

    @Test
    fun resistanceLevelsAreKeptInRange() {
        assertEquals(1, DomyosProtocol.setResistance(0)[0].bytes[10].toInt())
        assertEquals(15, DomyosProtocol.setResistance(40)[0].bytes[10].toInt())
    }

    @Test
    fun trainingAppTargetsAreDecoded() {
        // FTMS 1.0: one unsigned byte in tenths. Later revisions: signed 16-bit in tenths.
        assertEquals(Ftms.AppCommand.TargetResistance(5.0), Ftms.parseControlPoint(hex("0432")))
        assertEquals(Ftms.AppCommand.TargetResistance(12.0), Ftms.parseControlPoint(hex("047800")))
        assertEquals(Ftms.AppCommand.TargetPower(150), Ftms.parseControlPoint(hex("059600")))
        assertEquals(Ftms.AppCommand.Reset, Ftms.parseControlPoint(hex("01")))
        assertEquals(Ftms.AppCommand.Unsupported(0x11), Ftms.parseControlPoint(hex("110000000000")))
        assertNull(Ftms.parseControlPoint(hex("05")))
        assertEquals("Set target power to 150 W", Ftms.describe(Ftms.AppCommand.TargetPower(150)))
    }

    @Test
    fun supportedRangesAreAdvertised() {
        assertArrayEquals(hex("0a0096000a00"), Ftms.RESISTANCE_RANGE_VALUE) // levels 1-15 in steps of 1
        assertArrayEquals(hex("0000e8030100"), Ftms.POWER_RANGE_VALUE) // 0-1000 W in steps of 1 W
    }
}
