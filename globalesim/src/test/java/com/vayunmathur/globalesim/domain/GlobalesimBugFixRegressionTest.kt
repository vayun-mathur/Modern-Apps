package com.vayunmathur.globalesim.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class GlobalesimBugFixRegressionTest {

    @Test
    fun `cleanNumber rejects embedded letters instead of stripping them`() {
        assertNull(CardValidation.cleanNumber("4242 4242 4242 4242abc"))
        assertNotNull(CardValidation.numberError("4242 4242 4242 4242abc"))
        assertEquals("4242424242424242", CardValidation.cleanNumber("4242-4242 4242-4242"))
    }

    @Test
    fun `formatCents handles negative amounts cleanly`() {
        assertEquals("-$0.50", QuoteMath.formatCents(-50L))
        assertEquals("-$1.05", QuoteMath.formatCents(-105L))
        assertEquals("$0.00", QuoteMath.formatCents(0L))
        assertEquals("$12.34", QuoteMath.formatCents(1234L))
    }

    @Test
    fun `buildActivationCode trims smdpAddress and validates version segment`() {
        assertEquals(
            "LPA:1\$smdp.example.com\$MATCH-1",
            buildActivationCode("MATCH-1", "  smdp.example.com  "),
        )
        assertNull(buildActivationCode("smdp.example.com\$MATCH-1\$EXTRA", "smdp.example.com"))
    }
}
