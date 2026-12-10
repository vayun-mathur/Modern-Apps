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

    @Test fun derivePublicKeyReturnsEmptyStringNotNullAndQueuedPacketsDrainAfterHandshake() {
        assertTrue(nativeAvailable(), "host vpn_wireguard lib unavailable: cargoBuildHost must produce libvpn_wireguard for JVM tests")
        // Invalid private key must return empty string, never Java null for a non-nullable Kotlin String.
        assertEquals("", VpnNative.derivePublicKey("not-a-valid-key"))

        val privA = VpnNative.generatePrivateKey()
        val pubA = VpnNative.derivePublicKey(privA)
        val privB = VpnNative.generatePrivateKey()
        val pubB = VpnNative.derivePublicKey(privB)
        // Oversized keepalive (> 65535) clamps instead of truncating to 0.
        val a = VpnNative.newTunnel(privA, pubB, "", 65536)
        val b = VpnNative.newTunnel(privB, pubA, "", 0)
        assertTrue(a > 0 && b > 0)
        try {
            val pkt1 = byteArrayOf(0x45, 0, 0, 20, 1, 2, 3, 4, 64, 17, 0, 0, 10, 0, 0, 2, 8, 8, 8, 8)
            val pkt2 = byteArrayOf(0x45, 0, 0, 20, 5, 6, 7, 8, 64, 17, 0, 0, 10, 0, 0, 2, 1, 1, 1, 1)
            // Encapsulate before handshake: first returns HandshakeInit, second queues and returns null.
            val init = VpnNative.encapsulate(a, pkt1)
            assertNotNull(init)
            assertNull(VpnNative.encapsulate(a, pkt2))
            // No session yet -> drainQueuedPacket returns null without losing packets.
            assertNull(VpnNative.drainQueuedPacket(a))

            // Complete handshake: B handles init -> returns resp; A handles resp -> returns keepalive.
            val respTagged = VpnNative.consumeIncomingPacketDetailed(b, init)
            assertNotNull(respTagged)
            val resp = respTagged.copyOfRange(1, respTagged.size)
            val kaTagged = VpnNative.consumeIncomingPacketDetailed(a, resp)
            assertNotNull(kaTagged)
            val ka = kaTagged.copyOfRange(1, kaTagged.size)
            VpnNative.consumeIncomingPacketDetailed(b, ka)

            // Both queued packets now drain and decrypt at B.
            val q1 = VpnNative.drainQueuedPacket(a)
            val q2 = VpnNative.drainQueuedPacket(a)
            assertNotNull(q1)
            assertNotNull(q2)
            assertNull(VpnNative.drainQueuedPacket(a))

            val dec1 = VpnNative.consumeIncomingPacketDetailed(b, q1)
            val dec2 = VpnNative.consumeIncomingPacketDetailed(b, q2)
            assertNotNull(dec1)
            assertNotNull(dec2)
            assertEquals(2, dec1[0].toInt())
            assertEquals(2, dec2[0].toInt())
        } finally {
            VpnNative.freeTunnel(a)
            VpnNative.freeTunnel(b)
        }
    }
}
