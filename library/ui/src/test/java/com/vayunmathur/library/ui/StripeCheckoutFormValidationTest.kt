package com.vayunmathur.library.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StripeCheckoutFormValidationTest {
    private companion object {
        const val NOW_YEAR = 2026
        const val NOW_MONTH = 6
    }

    @Test
    fun isValidRequestChecksSecretAndKeyFormat() {
        assertTrue(StripeCheckoutFormValidation.isValidRequest("pi_3AbC123_secret_xYz987", "pk_live_51AbC_123"))
        assertTrue(StripeCheckoutFormValidation.isValidRequest("pi_123_secret_abc", "pk_test_123"))
        assertFalse(StripeCheckoutFormValidation.isValidRequest("", "pk_test_123"))
        assertFalse(StripeCheckoutFormValidation.isValidRequest("pi_123_secret_abc", ""))
        assertFalse(StripeCheckoutFormValidation.isValidRequest("pi_123_secret_abc", "sk_live_secret"))
        assertFalse(StripeCheckoutFormValidation.isValidRequest("pi_123_secret_a\"b", "pk_test_123"))
        assertFalse(StripeCheckoutFormValidation.isValidRequest("pi_no_delimiter", "pk_test_123"))
    }

    @Test
    fun modelsRedactSecretsInToString() {
        val req =
            StripeCheckoutRequest(
                clientSecret = "pi_123_secret_topSecretValue",
                publishableKey = "pk_test_1234567890abcdef",
                merchantDisplayName = "Travel",
                payButtonLabel = "Pay $10.00",
            )
        assertFalse(req.toString().contains("topSecretValue"))
        assertTrue(req.toString().contains("clientSecret=[REDACTED]"))

        val card = StripeCardSubmission("4242424242424242", 12, 2028, "789", "94107")
        assertFalse(card.toString().contains("4242"))
        assertFalse(card.toString().contains("789"))
        assertFalse(card.toString().contains("94107"))
        assertTrue(card.toString().contains("number=[REDACTED]"))
        assertTrue(card.toString().contains("cvc=[REDACTED]"))
        assertTrue(card.toString().contains("postalCode=[REDACTED]"))

        val redirect =
            StripeCheckoutConfirmOutcome.RequiresRedirect(
                redirectUrl = "https://hooks.stripe.com/3ds?token=secretToken",
                returnUrl = "https://checkout.maproj.org/stripe-return?sig=xyz",
            )
        assertFalse(redirect.toString().contains("secretToken"))
        assertFalse(redirect.toString().contains("sig=xyz"))
        assertTrue(redirect.toString().contains("[REDACTED]"))
    }

    @Test
    fun cardFormattingAndLuhnCheckWorkForAmexAndStandardCards() {
        assertEquals("4242 4242 4242 4242", StripeCheckoutFormValidation.formatCardNumber("4242424242424242"))
        assertEquals("3782 822463 10005", StripeCheckoutFormValidation.formatCardNumber("378282246310005"))
        assertTrue(StripeCheckoutFormValidation.passesLuhn("4242424242424242"))
        assertTrue(StripeCheckoutFormValidation.passesLuhn("378282246310005"))
        assertFalse(StripeCheckoutFormValidation.passesLuhn("4242424242424243"))
        assertFalse(StripeCheckoutFormValidation.passesLuhn("424242424242"))
    }

    @Test
    fun expiryAutoSlashAndPastCheckWork() {
        assertEquals("1", StripeCheckoutFormValidation.formatExpiryInput("1", ""))
        assertEquals("12/", StripeCheckoutFormValidation.formatExpiryInput("12", "1"))
        assertEquals("12", StripeCheckoutFormValidation.formatExpiryInput("12", "12/"))
        assertEquals("12/28", StripeCheckoutFormValidation.formatExpiryInput("1228", "12/"))
        assertEquals(12 to 2028, StripeCheckoutFormValidation.parseExpiry("12/28"))
        assertEquals(6 to 2026, StripeCheckoutFormValidation.parseExpiry("06/2026"))
        assertNull(StripeCheckoutFormValidation.parseExpiry("13/28"))
        assertNull(StripeCheckoutFormValidation.parseExpiry("00/28"))

        assertTrue(StripeCheckoutFormValidation.isExpired(5, 2026, NOW_YEAR, NOW_MONTH))
        assertFalse(StripeCheckoutFormValidation.isExpired(6, 2026, NOW_YEAR, NOW_MONTH))
        assertFalse(StripeCheckoutFormValidation.isExpired(1, 2027, NOW_YEAR, NOW_MONTH))
    }

    @Test
    fun cvcAndSubmissionValidationRespectBrandAndDates() {
        assertTrue(StripeCheckoutFormValidation.isValidCvc("123", "4242424242424242"))
        assertTrue(StripeCheckoutFormValidation.isValidCvc("1234", "378282246310005"))
        assertFalse(StripeCheckoutFormValidation.isValidCvc("123", "378282246310005"))
        assertFalse(StripeCheckoutFormValidation.isValidCvc("12", "4242424242424242"))

        val valid =
            StripeCheckoutFormValidation.validateSubmission(
                numberRaw = "4242 4242 4242 4242",
                expiryRaw = "06/26",
                cvcRaw = "123",
                postalCodeRaw = " 94107 ",
                nowYear = NOW_YEAR,
                nowMonth = NOW_MONTH,
            )
        assertNotNull(valid)
        assertEquals("4242424242424242", valid.number)
        assertEquals(6, valid.expMonth)
        assertEquals(2026, valid.expYear)
        assertEquals("123", valid.cvc)
        assertEquals("94107", valid.postalCode)

        assertNull(
            StripeCheckoutFormValidation.validateSubmission(
                numberRaw = "4242 4242 4242 4242",
                expiryRaw = "05/26",
                cvcRaw = "123",
                nowYear = NOW_YEAR,
                nowMonth = NOW_MONTH,
            ),
        )
    }

    @Test
    fun httpsUrlAndReturnUrlMatchingEnforceSchemeHostAndPath() {
        assertTrue(StripeCheckoutFormValidation.isValidHttpsUrl("https://hooks.stripe.com/3ds?a=1"))
        assertFalse(StripeCheckoutFormValidation.isValidHttpsUrl("http://hooks.stripe.com/3ds"))
        assertFalse(StripeCheckoutFormValidation.isValidHttpsUrl("javascript:alert(1)"))
        assertFalse(StripeCheckoutFormValidation.isValidHttpsUrl("file:///etc/passwd"))
        assertFalse(StripeCheckoutFormValidation.isValidHttpsUrl(null))

        val ret = "https://checkout.maproj.org/stripe-return"
        assertTrue(
            StripeCheckoutFormValidation.matchesReturnUrl(
                "https://checkout.maproj.org/stripe-return?payment_intent=pi_123&payment_intent_client_secret=abc",
                ret,
            ),
        )
        assertTrue(
            StripeCheckoutFormValidation.matchesReturnUrl("https://CHECKOUT.MAPROJ.ORG:443/stripe-return/", ret),
        )
        assertFalse(
            StripeCheckoutFormValidation.matchesReturnUrl("http://checkout.maproj.org/stripe-return", ret),
        )
        assertFalse(
            StripeCheckoutFormValidation.matchesReturnUrl("https://evil.example/stripe-return", ret),
        )
        assertFalse(
            StripeCheckoutFormValidation.matchesReturnUrl("https://checkout.maproj.org/other", ret),
        )
    }
}
