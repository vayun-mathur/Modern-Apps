package com.vayunmathur.home.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Gate + resolve-claim rules behind NSD discovery. All timestamps are fixed constants. */
class LocalNetworkAccessTest {
    @Test
    fun runtimeGrantOnlyRequiredFromApi37() {
        assertFalse(LocalNetworkAccess.requiresRuntimeGrant(31))
        assertFalse(LocalNetworkAccess.requiresRuntimeGrant(36))
        assertTrue(LocalNetworkAccess.requiresRuntimeGrant(37))
        assertTrue(LocalNetworkAccess.requiresRuntimeGrant(38))
    }

    @Test
    fun discoveryAllowedBelow37WithoutGrantAndAt37OnlyWithGrant() {
        assertTrue(LocalNetworkAccess.canUseLocalNetwork(sdkInt = 36, granted = false))
        assertFalse(LocalNetworkAccess.canUseLocalNetwork(sdkInt = 37, granted = false))
        assertTrue(LocalNetworkAccess.canUseLocalNetwork(sdkInt = 37, granted = true))
    }

    @Test
    fun permissionStringMatchesThePlatformPermission() {
        assertEquals("android.permission.ACCESS_LOCAL_NETWORK", LocalNetworkAccess.PERMISSION)
    }

    @Test
    fun resolveGateDeduplicatesLiveClaims() {
        val gate = ResolveGate(timeoutMs = 10_000L)
        assertTrue(gate.claim("TV Hub (MA Home)", nowMs = 1_000L))
        assertFalse(gate.claim("TV Hub (MA Home)", nowMs = 2_000L))
        assertEquals(1, gate.pendingCount())
    }

    @Test
    fun resolveGateExpiresAbandonedClaims() {
        val gate = ResolveGate(timeoutMs = 10_000L)
        assertTrue(gate.claim("TV Hub (MA Home)", nowMs = 1_000L))
        // No callback ever arrived: after the timeout the instance may be retried.
        assertTrue(gate.claim("TV Hub (MA Home)", nowMs = 11_001L))
    }

    @Test
    fun resolveGateReleaseAndClearAllowImmediateRetry() {
        val gate = ResolveGate(timeoutMs = 10_000L)
        assertTrue(gate.claim("TV Hub (MA Home)", nowMs = 1_000L))
        gate.release("TV Hub (MA Home)")
        assertTrue(gate.claim("TV Hub (MA Home)", nowMs = 1_001L))
        gate.clear()
        assertEquals(0, gate.pendingCount())
        assertTrue(gate.claim("TV Hub (MA Home)", nowMs = 1_002L))
    }
}
