package com.vayunmathur.uniflix.data

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Host hardening: SSRF literal forms, redirect policy, session/config bounds. */
class JsEngineHardeningTest {

    @Test
    fun non_public_ipv4_literal_forms_are_rejected() {
        for (host in listOf(
            "127.0.0.1", "127.1", "127.0.1", "2130706433", "0x7f.0.0.1", "0x7f000001",
            "0177.0.0.1", "10.1", "0xa.0.0.1", "192.168.0.1", "169.254.169.254",
            "0.0.0.0", "224.0.0.1", "100.64.0.1", "172.16.5.4",
        )) {
            assertTrue(isNonPublicIpLiteral(host), host)
        }
    }

    @Test
    fun public_ipv4_literal_forms_are_allowed() {
        for (host in listOf(
            "8.8.8.8", "1.1.1.1", "93.184.216.34", "0x08080808", "172.15.0.1",
            "172.32.0.1", "100.63.0.1", "11.0.0.1", "192.167.0.1",
        )) {
            assertFalse(isNonPublicIpLiteral(host), host)
        }
    }

    @Test
    fun non_public_ipv6_literal_forms_are_rejected() {
        for (host in listOf(
            "::1", "::", "fe80::1", "fd00::1", "fc00::1", "ff02::1",
            "[::1]", "[fd12:3456::1]", "::ffff:127.0.0.1", "::ffff:7f00:1",
            "::ffff:a9fe:a9fe", "::ffff:10.0.0.1", "::ffff:c0a8:101",
        )) {
            assertTrue(isNonPublicIpLiteral(host), host)
        }
    }

    @Test
    fun public_ipv6_and_dns_names_are_allowed() {
        assertFalse(isNonPublicIpLiteral("2606:4700:4700::1111"))
        assertFalse(isNonPublicIpLiteral("example.com"))
        assertFalse(isNonPublicIpLiteral("cafe"))
        assertFalse(isNonPublicIpLiteral("999.1.1.1"))
    }
}
