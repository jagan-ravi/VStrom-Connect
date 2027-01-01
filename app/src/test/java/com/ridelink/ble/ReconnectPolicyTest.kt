package com.ridelink.ble

import com.ridelink.protocol.Model
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReconnectPolicyTest {

    @Test
    fun bluetoothOffNeverRetries() {
        assertNull(ReconnectPolicy.nextDelayMs(attempt = 1, autoConnectManaged = true, bluetoothOn = false))
        assertNull(ReconnectPolicy.nextDelayMs(attempt = 1, autoConnectManaged = false, bluetoothOn = false))
    }

    @Test
    fun invalidAttemptReturnsNull() {
        assertNull(ReconnectPolicy.nextDelayMs(attempt = 0, autoConnectManaged = true, bluetoothOn = true))
        assertNull(ReconnectPolicy.nextDelayMs(attempt = -1, autoConnectManaged = false, bluetoothOn = true))
    }

    @Test
    fun managedModeUsesBoundedGraceWindowThenStops() {
        assertEquals(3_000L, ReconnectPolicy.nextDelayMs(1, autoConnectManaged = true, bluetoothOn = true))
        assertEquals(6_000L, ReconnectPolicy.nextDelayMs(2, autoConnectManaged = true, bluetoothOn = true))
        assertEquals(10_000L, ReconnectPolicy.nextDelayMs(3, autoConnectManaged = true, bluetoothOn = true))
        assertNull(ReconnectPolicy.nextDelayMs(4, autoConnectManaged = true, bluetoothOn = true))
        assertNull(ReconnectPolicy.nextDelayMs(10, autoConnectManaged = true, bluetoothOn = true))
    }

    @Test
    fun manualModeUsesCappedLinearBackoff() {
        assertEquals(2_000L, ReconnectPolicy.nextDelayMs(1, autoConnectManaged = false, bluetoothOn = true))
        assertEquals(4_000L, ReconnectPolicy.nextDelayMs(2, autoConnectManaged = false, bluetoothOn = true))
        assertEquals(30_000L, ReconnectPolicy.nextDelayMs(15, autoConnectManaged = false, bluetoothOn = true))
        assertEquals(30_000L, ReconnectPolicy.nextDelayMs(40, autoConnectManaged = false, bluetoothOn = true))
    }

    @Test
    fun clusterRegexMatchesModelLooksLikeCluster() {
        val samples = listOf(
            "SBM011234567",
            "ABM01XYZ9876",
            "SBM01123456",     // too short (11)
            "SBM0112345678",   // too long (13)
            "SBM021234567",    // wrong model
            "BM0112345678",    // wrong offset
            "V-STROM SX",
            "",
        )
        for (name in samples) {
            assertEquals(
                "Mismatch for '$name'",
                Model.looksLikeCluster(name),
                CompanionHelper.CLUSTER_NAME_REGEX.matches(name),
            )
        }
        assertTrue(CompanionHelper.CLUSTER_NAME_REGEX.matches("SBM011234567"))
        assertFalse(CompanionHelper.CLUSTER_NAME_REGEX.matches("SBM01123456"))
    }
}
