package com.vayunmathur.remote.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HostValidationAndAccessTest {
    @Test
    fun `host and port validation`() {
        assertEquals("192.168.1.42", HostValidation.normalizeHost("  192.168.1.42 "))
        assertEquals("fe80::1", HostValidation.normalizeHost("[fe80::1]"))
        assertEquals("living-room.local", HostValidation.normalizeHost("living-room.local"))
        assertNull(HostValidation.normalizeHost(""))
        assertNull(HostValidation.normalizeHost("bad host"))
        assertNull(HostValidation.normalizeHost(".leading.dot"))
        assertNull(HostValidation.normalizeHost("a..b"))

        assertEquals(6466, HostValidation.parsePort(""))
        assertEquals(6466, HostValidation.parsePort("6466"))
        assertNull(HostValidation.parsePort("0"))
        assertNull(HostValidation.parsePort("70000"))
        assertNull(HostValidation.parsePort("abc"))

        assertEquals(6467, HostValidation.pairingPortFor(6466))
        assertEquals("192.168.1.42:6466", HostValidation.deviceIdFor("192.168.1.42", 6466))
    }

    @Test
    fun `local network access gate enforces api 37`() {
        assertFalse(LocalNetworkAccess.requiresRuntimeGrant(36))
        assertTrue(LocalNetworkAccess.canUseLocalNetwork(36, granted = false))
        assertTrue(LocalNetworkAccess.requiresRuntimeGrant(37))
        assertFalse(LocalNetworkAccess.canUseLocalNetwork(37, granted = false))
        assertTrue(LocalNetworkAccess.canUseLocalNetwork(37, granted = true))
    }

    @Test
    fun `resolve gate deduplicates until released or expired`() {
        val gate = ResolveGate(timeoutMs = 10_000L)
        assertTrue(gate.claim("Living Room TV", nowMs = 1_000L))
        assertFalse(gate.claim("Living Room TV", nowMs = 5_000L))
        assertTrue(gate.claim("Living Room TV", nowMs = 12_000L))
        gate.release("Living Room TV")
        assertTrue(gate.claim("Living Room TV", nowMs = 12_100L))
    }

    @Test
    fun `reconnect backoff doubles and caps at 30 seconds`() {
        assertEquals(1_000L, ReconnectPolicy.delayMs(0))
        assertEquals(2_000L, ReconnectPolicy.delayMs(1))
        assertEquals(4_000L, ReconnectPolicy.delayMs(2))
        assertEquals(30_000L, ReconnectPolicy.delayMs(10))
    }
}
