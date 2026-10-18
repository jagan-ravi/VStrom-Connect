package com.ridelink.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolTest {

    private fun statusFrame(body: String, inverted: Boolean): ByteArray {
        val f = ByteArray(30)
        f[0] = Protocol.SOF
        val ascii = body.toByteArray(Charsets.ISO_8859_1)
        System.arraycopy(ascii, 0, f, 1, ascii.size)
        f[28] = Protocol.checksum(f, inverted)
        f[29] = Protocol.EOF
        return f
    }

    @Test
    fun parsesClusterStatus() {
        // type '7', speed 042, odo 012345, tripA 00123.4, tripB 00056.7, byte23 '0', fuel '4', consumption 0x000801
        val f = statusFrame("7042012345001234000567045", inverted = false)
        f[25] = 0; f[26] = 0x08; f[27] = 0x01
        f[28] = Protocol.checksum(f, false)
        val s = (Protocol.parse(f) as Protocol.Parsed.Status).status
        assertEquals(42, s.speedKmh)
        assertEquals(12345, s.odometerKm)
        assertEquals(123.4, s.tripAKm, 1e-9)
        assertEquals(56.7, s.tripBKm, 1e-9)
        assertEquals(4, s.fuelBars)
        assertEquals(0x0801, s.consumptionRaw)
    }

    @Test
    fun acceptsInvertedChecksum() {
        val f = statusFrame("7000000100000000000000004", inverted = true)
        assertTrue(Protocol.parse(f) is Protocol.Parsed.Status)
    }

    @Test
    fun rejectsCorruptFrame() {
        val f = statusFrame("7000000100000000000000004", inverted = false)
        f[10] = 'X'.code.toByte()
        assertTrue(Protocol.parse(f) is Protocol.Parsed.Unknown)
    }

    @Test
    fun matchesOriginalDeadCodeHeartbeat() {
        // services/g.java sample: "?31Y" + FFx3 + "2" + "111837" + flags + FF...
        val model = Model.fromBleName("SAS010000000")
        val f = Protocol.phoneStatus(
            Protocol.PhoneStatus(30, true, 0, 2, 11, 18, 37, messagesCleared = false, missedCallsCleared = false),
            model,
        )
        assertEquals(30, f.size)
        assertEquals("1Y", String(f, 2, 2, Charsets.ISO_8859_1))
        assertEquals(0xFF.toByte(), f[4])
        assertEquals("2111837", String(f, 7, 7, Charsets.ISO_8859_1))
        assertEquals(Protocol.checksum(f, true), f[28])
    }

    @Test
    fun longNamesNeverBreakFraming() {
        val name = "Ünïcødé Rider With A Very Long Name Indeed"
        listOf(
            Protocol.riderName(name, true, false),
            Protocol.call("+91 98765 43210 12345 67890", Protocol.Source.PHONE, false, false),
            Protocol.missedCall(3, name, Protocol.Source.WHATSAPP, true),
            Protocol.message(2, name, Protocol.MessageKind.SMS, true, false),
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
    fun decodesModels() {
        assertTrue(Model.fromBleName("SAS110000000").invertedChecksum)
        assertEquals("GIXXER / GIXXER SF", Model.fromBleName("SBM110000000").name)
        assertTrue(Model.fromBleName("SCE010000000").isEv)
        assertTrue(Model.looksLikeCluster("SBM11000A1B2"))
    }
}
