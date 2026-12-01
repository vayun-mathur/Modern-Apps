package com.vayunmathur.vpn.util

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VpnNativeTest {
    private fun nativeAvailable(): Boolean = try {
        VpnNative.init(); true
    } catch (_: UnsatisfiedLinkError) { false } catch (_: NoClassDefFoundError) { false }

    @Test fun keyGenerationAndDerivation() {
        assertTrue(nativeAvailable(), "host vpn_wireguard lib unavailable: cargoBuildHost must produce libvpn_wireguard for JVM tests")
        val priv = VpnNative.generatePrivateKey()
        assertTrue(priv.isNotBlank())
        val pub1 = VpnNative.derivePublicKey(priv)
        val pub2 = VpnNative.derivePublicKey(priv)
        assertTrue(pub1.isNotBlank()); assertEquals(pub1, pub2) // derivation is deterministic
        assertTrue(priv != pub1)
    }

    @Test fun tunnelLifecycleAndStats() {
        assertTrue(nativeAvailable(), "host vpn_wireguard lib unavailable: cargoBuildHost must produce libvpn_wireguard for JVM tests")
        val priv = VpnNative.generatePrivateKey()
        val pub = VpnNative.derivePublicKey(priv)
        val handle = VpnNative.newTunnel(priv, pub, "", 25)
        assertTrue(handle > 0, "handle=$handle")
        try {
            val hs = VpnNative.formatHandshakeInit(handle)
            assertNotNull(hs); assertTrue(hs.isNotEmpty())
            // Garbage incoming packet is rejected, not a crash
            assertNull(VpnNative.consumeIncomingPacketDetailed(handle, byteArrayOf(1, 2, 3)))
            val stats = VpnNative.getStats(handle)
            assertNotNull(stats); assertTrue(stats.contains("handshake"), "stats=$stats")
            // Encapsulating a non-IP payload may return null or a packet, but must not crash
            VpnNative.encapsulate(handle, byteArrayOf(0x45, 0, 0, 20))
            VpnNative.tickTimersDetailed(handle)
        } finally { VpnNative.freeTunnel(handle) }
    }

    @Test fun invalidTunnelArgsReturnError() {
        assertTrue(nativeAvailable(), "host vpn_wireguard lib unavailable: cargoBuildHost must produce libvpn_wireguard for JVM tests")
        val handle = VpnNative.newTunnel("not-base64!!", "also-bad!!", "", 0)
        assertTrue(handle <= 0, "bad keys should fail, got handle=$handle")
        if (handle > 0) VpnNative.freeTunnel(handle)
    }

    @Test fun invalidPresharedKeyIsRejectedNotSilentlyDropped() {
        assertTrue(nativeAvailable(), "host vpn_wireguard lib unavailable: cargoBuildHost must produce libvpn_wireguard for JVM tests")
        val priv = VpnNative.generatePrivateKey()
        val pub = VpnNative.derivePublicKey(priv)
        // A non-empty PresharedKey that does not decode to 32 bytes must fail
        // tunnel creation, exactly like a bad private/peer key. Silently
        // treating it as "no preshared key" would build a tunnel whose
        // handshake uses a zero PSK instead of the configured one.
        for (badPsk in listOf("not-a-key!!!", "cHNr")) {
            val handle = VpnNative.newTunnel(priv, pub, badPsk, 25)
            assertTrue(handle <= 0, "invalid preshared key '$badPsk' should fail, got handle=$handle")
            if (handle > 0) VpnNative.freeTunnel(handle)
        }
        // A valid 32-byte preshared key (and the empty/absent case) still work.
        val validPsk = "cHNrMTIzNDU2Nzg5MGFiY2RlZmdoaWprbG1ub3BxcnM="
        for (psk in listOf(validPsk, "")) {
            val handle = VpnNative.newTunnel(priv, pub, psk, 25)
            assertTrue(handle > 0, "psk='$psk' should succeed, got handle=$handle")
            if (handle > 0) VpnNative.freeTunnel(handle)
        }
    }
}
