package com.ridelink.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolTest {

    private fun statusFrame(body: String): ByteArray {
        val f = ByteArray(30)
        f[0] = Protocol.SOF
        val ascii = body.toByteArray(Charsets.ISO_8859_1)
        System.arraycopy(ascii, 0, f, 1, ascii.size)
        f[28] = Protocol.checksum(f)
        f[29] = Protocol.EOF
        return f
    }

    @Test
    fun parsesClusterStatus() {
        // Real captured V-STROM SX frame: spd=000, odo=018522, tripA=01726.8, tripB=02779.6, b23='Y', fuel='4', temp=66C, b26=FF, b27=FF
        val hex = "A5 37 30 30 30 30 31 38 35 32 32 30 31 37 32 36 38 30 32 37 37 39 36 59 34 42 FF FF 3D 7F"
        val f = hex.split(" ").map { it.toInt(16).toByte() }.toByteArray()
        val s = (Protocol.parse(f) as Protocol.Parsed.Status).status
        assertEquals(0, s.speedKmh)
        assertEquals(18522, s.odometerKm)
        assertEquals(1726.8, s.tripAKm, 1e-9)
        assertEquals(2779.6, s.tripBKm, 1e-9)
        assertEquals(4, s.fuelBars)
        assertEquals(66, s.engineTempC)
        assertNull(s.consumptionRaw)
        assertEquals(0x59, s.unknownByte23)
    }

    @Test
    fun parsesOptionalFuelCounterWhenNotFF() {
        val f = statusFrame("7042012345001234000567Y4")
        f[25] = 85 // 85 °C engine temp
        f[26] = 0x08
        f[27] = 0x01
        f[28] = Protocol.checksum(f)
        val s = (Protocol.parse(f) as Protocol.Parsed.Status).status
        assertEquals(85, s.engineTempC)
        assertEquals(0x0801, s.consumptionRaw)
    }

    @Test
    fun rejectsInvertedChecksum() {
        val f = statusFrame("7000000100000000000000004")
        f[28] = (Protocol.checksum(f).toInt().inv() and 0xFF).toByte()
        assertTrue(Protocol.parse(f) is Protocol.Parsed.Unknown)
    }

    @Test
    fun rejectsCorruptFrame() {
        val f = statusFrame("7000000100000000000000004")
        f[10] = 'X'.code.toByte()
        assertTrue(Protocol.parse(f) is Protocol.Parsed.Unknown)
    }

    @Test
    fun buildsPathBPhoneStatus() {
        val f = Protocol.phoneStatus(
            Protocol.PhoneStatus(30, true, 0, 2, 11, 18, 37, messagesCleared = false, missedCallsCleared = false),
        )
        assertEquals(30, f.size)
        assertEquals("1Y", String(f, 2, 2, Charsets.ISO_8859_1))
        assertEquals(0xFF.toByte(), f[4])
        assertEquals("2111837", String(f, 7, 7, Charsets.ISO_8859_1))
        assertEquals(1.toByte(), f[21])
        assertEquals(0.toByte(), f[22])
        assertEquals(1.toByte(), f[23])
        assertEquals(Protocol.checksum(f), f[28])
    }

    @Test
    fun zeroSignalUsesBinaryZero() {
        val f = Protocol.phoneStatus(
            Protocol.PhoneStatus(80, false, 90, 0, 9, 5, 0, messagesCleared = true, missedCallsCleared = true),
        )
        assertEquals("3N090", String(f, 2, 5, Charsets.ISO_8859_1))
        assertEquals(0.toByte(), f[7])
        assertEquals("YY", String(f, 14, 2, Charsets.ISO_8859_1))
    }

    @Test
    fun longNamesNeverBreakFraming() {
        val name = "Ünïcødé Rider With A Very Long Name Indeed"
        listOf(
            Protocol.riderName(name, true),
            Protocol.call("+91 98765 43210 12345 67890", Protocol.Source.PHONE, false),
            Protocol.missedCall(3, name, Protocol.Source.WHATSAPP),
            Protocol.message(2, name, Protocol.MessageKind.SMS, true),
        ).forEach {
            assertEquals(30, it.size)
            assertEquals(Protocol.SOF, it[0])
            assertEquals(Protocol.EOF, it[29])
        }
    }

    @Test
    fun formatsDistancesLikeOriginal() {
        assertEquals("0450" to 'M', Protocol.formatDistance(456))
        assertEquals("01.2" to 'K', Protocol.formatDistance(1234))
        assertEquals("25.3" to 'K', Protocol.formatDistance(25_399))
        assertEquals("0123" to 'K', Protocol.formatDistance(123_400))
    }

    @Test
    fun matchesOnlyVStromSxClusters() {
        assertTrue(Model.looksLikeCluster("SBM01000A1B2"))
        assertFalse(Model.looksLikeCluster("SBM11000A1B2"))
        assertFalse(Model.looksLikeCluster("SAS110000000"))
        assertFalse(Model.looksLikeCluster("SCE010000000"))
    }
}
