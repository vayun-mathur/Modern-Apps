package com.vayunmathur.globalesim.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CheckoutUrlsTest {
    @Test
    fun httpCheckoutUpgradesToHttps() {
        assertEquals(
            "https://nowpayments.io/payment/?iid=123",
            upgradeCheckoutUrl("http://nowpayments.io/payment/?iid=123"),
        )
    }

    @Test
    fun httpsCheckoutPassesThrough() {
        val url = "https://nowpayments.io/payment/?iid=123"
        assertEquals(url, upgradeCheckoutUrl(url))
    }

    @Test
    fun sanitizeCheckoutUrlAcceptsWebUrlsAndRejectsUnsafeSchemes() {
        assertEquals(
            "https://nowpayments.io/payment/?iid=123",
            sanitizeCheckoutUrl("  http://nowpayments.io/payment/?iid=123  "),
        )
        assertEquals(
            "https://nowpayments.io/payment/?iid=456",
            sanitizeCheckoutUrl("https://nowpayments.io/payment/?iid=456"),
        )
        assertNull(sanitizeCheckoutUrl(""))
        assertNull(sanitizeCheckoutUrl("   "))
        assertNull(sanitizeCheckoutUrl("javascript:alert(1)"))
        assertNull(sanitizeCheckoutUrl("intent://pay#Intent;end"))
        assertNull(sanitizeCheckoutUrl("file:///data/data/com.vayunmathur.globalesim"))
        assertNull(sanitizeCheckoutUrl("https:///no-host"))
        assertNull(sanitizeCheckoutUrl("https://nowpayments.io/pay?a=1\nb=2"))
    }
}
