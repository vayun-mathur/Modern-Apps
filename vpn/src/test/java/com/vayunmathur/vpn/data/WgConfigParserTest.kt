package com.vayunmathur.vpn.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WgConfigParserTest {
    private val fullConf = """
        # a comment
        ; another comment
        [Interface]
        PrivateKey = cGFzc3dvcmQxMjM0NTY3ODkwYWJjZGVmZ2hpamtsbW4=
        Address = 10.0.0.2/32, fd00::2/128
        DNS = 1.1.1.1
        MTU = 1420

        [Peer]
        PublicKey = cGVlcnB1YmxpY2tleTEyMzQ1Njc4OTBhYmNkZWZnaGk=
        PresharedKey = cHNrMTIzNDU2Nzg5MGFiY2RlZmdoaWprbG1ub3BxcnM=
        AllowedIPs = 0.0.0.0/0, ::/0
        Endpoint = vpn.example.com:51820
        PersistentKeepalive = 25
    """.trimIndent()

    @Test fun parsesFullConf() {
        val imp = WgConfigParser.parse(fullConf).getOrThrow()
        assertEquals("cGFzc3dvcmQxMjM0NTY3ODkwYWJjZGVmZ2hpamtsbW4=", imp.privateKey)
        assertEquals("10.0.0.2/32, fd00::2/128", imp.address)
        assertEquals("1.1.1.1", imp.dns)
        assertEquals(1420, imp.mtu)
        assertEquals("cGVlcnB1YmxpY2tleTEyMzQ1Njc4OTBhYmNkZWZnaGk=", imp.peerPublicKey)
        assertEquals("cHNrMTIzNDU2Nzg5MGFiY2RlZmdoaWprbG1ub3BxcnM=", imp.peerPresharedKey)
        assertEquals("vpn.example.com:51820", imp.peerEndpoint)
        assertEquals(25, imp.peerKeepalive)
    }

    @Test fun multiPeerConfIsRejectedInsteadOfMerged() {
        // Two [Peer] sections are valid wg-quick (one peer each), but this app's
        // tunnel model is single-peer. The sections must not be merged into one
        // peer: below, the second peer would silently inherit the first peer's
        // AllowedIPs and connect to peer-two with peer-one's routes.
        val conf = """
            [Interface]
            PrivateKey = priv=
            [Peer]
            PublicKey = peer-one=
            AllowedIPs = 10.1.0.0/16
            Endpoint = one.example:1111
            [Peer]
            PublicKey = peer-two=
            Endpoint = two.example:2222
        """.trimIndent()
        val result = WgConfigParser.parse(conf)
        assertTrue(result.isFailure, "multi-peer conf must be rejected, got ${result.getOrNull()}")
        assertTrue(result.exceptionOrNull()?.message?.contains("Peer") == true)
    }

    @Test fun defaultsForMissingOptionalFields() {
        val imp = WgConfigParser.parse("[Interface]\nPrivateKey = abc=\n[Peer]\nPublicKey = def=\n").getOrThrow()
        assertEquals("", imp.address); assertEquals("", imp.dns)
        assertEquals(1280, imp.mtu); assertEquals("", imp.peerPresharedKey)
        assertEquals("0.0.0.0/0, ::/0", imp.peerAllowedIps)
        assertEquals("", imp.peerEndpoint); assertEquals(25, imp.peerKeepalive)
    }

    @Test fun missingSectionsAndKeysFail() {
        assertTrue(WgConfigParser.parse("").isFailure)
        assertTrue(WgConfigParser.parse("[Interface]\nPrivateKey = x\n").isFailure) // no Peer
        assertTrue(WgConfigParser.parse("[Peer]\nPublicKey = x\n").isFailure) // no Interface
        assertTrue(WgConfigParser.parse("[Interface]\nAddress = 1.2.3.4\n[Peer]\nPublicKey = x\n").isFailure) // no PrivateKey
        assertTrue(WgConfigParser.parse("[Interface]\nPrivateKey = x\n[Peer]\nEndpoint = e:1\n").isFailure) // no peer key
    }

    @Test fun entriesBeforeAnySectionAreIgnoredAndBadMtuFallsBack() {
        val conf = "PrivateKey = ignored\n[Interface]\nPrivateKey = real=\nMTU = notanumber\n[Peer]\nPublicKey = pk=\nPersistentKeepalive = xyz\n"
        val imp = WgConfigParser.parse(conf).getOrThrow()
        assertEquals("real=", imp.privateKey); assertEquals(1280, imp.mtu); assertEquals(25, imp.peerKeepalive)
    }

    @Test fun caseInsensitiveKeysAndWhitespace() {
        val imp = WgConfigParser.parse("[Interface]\n  privatekey   =   spaced=  \n[Peer]\nPUBLICKEY = PK=\n").getOrThrow()
        assertEquals("spaced=", imp.privateKey); assertEquals("PK=", imp.peerPublicKey)
    }

    @Test fun roundTripThroughToWgQuick() {
        val cfg = VpnConfig(
            name = "t", privateKey = "priv=", address = "10.0.0.2/32", dns = "1.1.1.1", mtu = 1420,
            peerPublicKey = "pub=", peerPresharedKey = "psk=", peerEndpoint = "host:51820", peerKeepalive = 30,
        )
        val text = WgConfigParser.toWgQuick(cfg)
        val back = WgConfigParser.parse(text).getOrThrow()
        assertEquals(cfg.privateKey, back.privateKey); assertEquals(cfg.address, back.address)
        assertEquals(cfg.mtu, back.mtu); assertEquals(cfg.peerPublicKey, back.peerPublicKey)
        assertEquals(cfg.peerEndpoint, back.peerEndpoint); assertEquals(30, back.peerKeepalive)
    }

    @Test fun toWgQuickOmitsBlankAndZeroFields() {
        val cfg = VpnConfig(privateKey = "p=", peerPublicKey = "k=", mtu = 0, peerKeepalive = 0)
        val text = WgConfigParser.toWgQuick(cfg)
        assertTrue("Address" !in text); assertTrue("DNS" !in text); assertTrue("MTU" !in text)
        assertTrue("PresharedKey" !in text); assertTrue("Endpoint" !in text); assertTrue("PersistentKeepalive" !in text)
        assertTrue("AllowedIPs = 0.0.0.0/0, ::/0" in text)
    }

    @Test fun endpointHostAndPort() {
        assertEquals("vpn.example.com", VpnConfig(peerEndpoint = "vpn.example.com:51820").endpointHost())
        assertEquals(51820, VpnConfig(peerEndpoint = "vpn.example.com:51820").endpointPort())
        assertEquals(51820, VpnConfig(peerEndpoint = "vpn.example.com").endpointPort()) // default
        assertEquals(51820, VpnConfig(peerEndpoint = "vpn.example.com:abc").endpointPort())
        assertEquals("", VpnConfig(peerEndpoint = "").endpointHost())
        assertEquals(51820, VpnConfig(peerEndpoint = "").endpointPort())
        // Bracketed IPv6 literals resolve to the address inside the brackets,
        // so IPv6 endpoints connect instead of resolving to "[".
        assertEquals("::1", VpnConfig(peerEndpoint = "[::1]:51820").endpointHost())
        assertEquals("2001:db8::1", VpnConfig(peerEndpoint = "[2001:db8::1]:51820").endpointHost())
        assertEquals(51820, VpnConfig(peerEndpoint = "[2001:db8::1]:51820").endpointPort())
        assertEquals("2001:db8::1", endpointHostOf("  [2001:db8::1]:51820  "))
        // Malformed brackets fall back to the pre-colon text, as before.
        assertEquals("[", VpnConfig(peerEndpoint = "[:51820").endpointHost())
        assertEquals(1234, VpnConfig(peerEndpoint = "10.0.0.1:1234").endpointPort())
    }

    @Test fun endpointWithOutOfRangePortIsRejected() {
        // A numeric endpoint port must be a real UDP port. Accepting 99999/0/-1
        // stores a config that can never connect: InetSocketAddress rejects the
        // port at tunnel start, long after import reported success.
        for (badPort in listOf("99999", "65536", "0", "-1")) {
            val conf = """
                [Interface]
                PrivateKey = priv=
                [Peer]
                PublicKey = peer=
                Endpoint = vpn.example.com:$badPort
            """.trimIndent()
            val result = WgConfigParser.parse(conf)
            assertTrue(result.isFailure, "endpoint port $badPort must be rejected, got ${result.getOrNull()}")
        }
        // The top of the valid range still parses.
        val ok = WgConfigParser.parse(
            "[Interface]\nPrivateKey = priv=\n[Peer]\nPublicKey = peer=\nEndpoint = vpn.example.com:65535\n",
        ).getOrThrow()
        assertEquals("vpn.example.com:65535", ok.peerEndpoint)
    }

    @Test fun repeatedMultiValueKeysAreMergedInsteadOfOverwritten() {
        val conf = """
            [Interface]
            PrivateKey = priv=
            Address = 10.64.0.1/32
            Address = fc00:bbbb::1/128
            Address =
            DNS = 10.64.0.1
            DNS = 2606:4700:4700::1111

            [Peer]
            PublicKey = peer=
            AllowedIPs = 0.0.0.0/0
            AllowedIPs = ::/0
            Endpoint = vpn.example.com:51820
        """.trimIndent()
        val imp = WgConfigParser.parse(conf).getOrThrow()
        assertEquals("10.64.0.1/32, fc00:bbbb::1/128", imp.address)
        assertEquals("10.64.0.1, 2606:4700:4700::1111", imp.dns)
        assertEquals("0.0.0.0/0, ::/0", imp.peerAllowedIps)
        assertEquals(1234, VpnConfig(peerEndpoint = "  vpn.example.com:1234  ").endpointPort())
    }

    @Test fun caseInsensitiveSectionsBlankKeysKeepaliveAndEndpointEdgeCases() {
        // Lowercase [interface]/[peer] sections parse, and mixed-case duplicate [peer] is still rejected.
        val lower = "[interface]\nPrivateKey = priv=\n[peer]\nPublicKey = pub=\nPersistentKeepalive = off\n"
        val parsed = WgConfigParser.parse(lower).getOrThrow()
        assertEquals(0, parsed.peerKeepalive)
        val mixedDup = "[Interface]\nPrivateKey = priv=\n[Peer]\nPublicKey = a=\n[peer]\nPublicKey = b=\n"
        assertTrue(WgConfigParser.parse(mixedDup).isFailure)

        // Blank PrivateKey / PublicKey values must be rejected.
        assertTrue(WgConfigParser.parse("[Interface]\nPrivateKey =   \n[Peer]\nPublicKey = pub=\n").isFailure)
        assertTrue(WgConfigParser.parse("[Interface]\nPrivateKey = priv=\n[Peer]\nPublicKey = \n").isFailure)

        // Negative or oversized keepalives clamp to 0..65535 instead of storing negatives or truncating u16.
        assertEquals(0, WgConfigParser.parse("[Interface]\nPrivateKey = p=\n[Peer]\nPublicKey = k=\nPersistentKeepalive = -5\n").getOrThrow().peerKeepalive)
        assertEquals(65535, WgConfigParser.parse("[Interface]\nPrivateKey = p=\n[Peer]\nPublicKey = k=\nPersistentKeepalive = 100000\n").getOrThrow().peerKeepalive)

        // Endpoint port edge cases: numeric overflow (> Long.MAX_VALUE) rejected; bare numeric host or bracketed IPv6 without port keeps default 51820.
        assertTrue(endpointHasInvalidPort("vpn.example.com:99999999999999999999999"))
        assertTrue(endpointHasInvalidPort("[2001:db8::1]:99999999999999999999999"))
        assertTrue(!endpointHasInvalidPort("[2001:db8::0]"))
        assertEquals(51820, VpnConfig(peerEndpoint = "[2001:db8::0]").endpointPort())
        assertTrue(!endpointHasInvalidPort("0"))
        assertEquals(51820, VpnConfig(peerEndpoint = "12345").endpointPort())
        assertTrue(!endpointHasInvalidPort("2001:db8::0"))
    }

    @Test fun entityModelRoundTripAndDefaults() {
        val cfg = VpnConfig(id = 5, name = "n", privateKey = "a", publicKey = "b", address = "c", dns = "d", mtu = 1400, peerPublicKey = "e", peerPresharedKey = "f", peerAllowedIPs = "g", peerEndpoint = "h:1", peerKeepalive = 9, lastUsed = 42)
        assertEquals(cfg, cfg.toEntity().toModel())
        val def = VpnConfig()
        assertEquals(1280, def.mtu); assertEquals("0.0.0.0/0, ::/0", def.peerAllowedIPs); assertEquals(25, def.peerKeepalive)
        assertEquals(VpnStats(), VpnStats(0, 0, 0, 0f, 0))
    }
}
