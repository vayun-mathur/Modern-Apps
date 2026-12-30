package com.vayunmathur.library.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StripeCheckoutDocumentTest {
    private val theme =
        StripeCheckoutTheme(
            surfaceHex = "#121316",
            surfaceVariantHex = "#1E2025",
            onSurfaceHex = "#E4E6EB",
            onSurfaceVariantHex = "#9AA0A6",
            primaryHex = "#8AB4F8",
            onPrimaryHex = "#0B1B36",
            outlineHex = "#5F6368",
            errorHex = "#F28B82",
            isDark = true,
        )

    private val labels =
        StripeCheckoutLabels(
            cardDetailsLabel = "Card details",
            payButtonLabel = "Pay",
            processingLabel = "Processing…",
            loadingLabel = "Loading payment form…",
            loadFailedLabel = "Could not load payment form.",
            paymentFailedLabel = "Payment failed.",
        )

    @Test
    fun isValidRequestChecksSecretAndKeyFormat() {
        assertTrue(StripeCheckoutDocument.isValidRequest("pi_3AbC123_secret_xYz987", "pk_live_51AbC_123"))
        assertTrue(StripeCheckoutDocument.isValidRequest("pi_123_secret_abc", "pk_test_123"))
        assertFalse(StripeCheckoutDocument.isValidRequest("", "pk_test_123"))
        assertFalse(StripeCheckoutDocument.isValidRequest("pi_123_secret_abc", ""))
        assertFalse(StripeCheckoutDocument.isValidRequest("pi_123_secret_abc", "sk_live_secret"))
        assertFalse(StripeCheckoutDocument.isValidRequest("pi_123_secret_a\"b", "pk_test_123"))
        assertFalse(StripeCheckoutDocument.isValidRequest("pi_no_delimiter", "pk_test_123"))
    }

    @Test
    fun requestToStringRedactsClientSecret() {
        val req =
            StripeCheckoutRequest(
                clientSecret = "pi_123_secret_superSecretValue",
                publishableKey = "pk_test_1234567890abcdef",
                merchantDisplayName = "Travel",
                payButtonLabel = "Pay $10.00",
            )
        assertFalse(req.toString().contains("superSecretValue"))
        assertTrue(req.toString().contains("clientSecret=[REDACTED]"))
    }

    @Test
    fun buildEmbedsStripeV3CspAndEscapesHtmlAndJs() {
        val req =
            StripeCheckoutRequest(
                clientSecret = "pi_123_secret_abc",
                publishableKey = "pk_test_123",
                merchantDisplayName = "Shop <script>",
                payButtonLabel = "Pay <$10.00> & \"go\"",
            )
        val html = StripeCheckoutDocument.build(req, theme, labels)
        assertTrue(html.contains("https://js.stripe.com/v3/"))
        assertTrue(html.contains("Content-Security-Policy"))
        assertTrue(html.contains("stripe.confirmCardPayment(SECRET"))
        assertTrue(html.contains("Pay &lt;$10.00&gt; &amp; &quot;go&quot;"))
        assertTrue(html.contains("""\u003c$10.00\u003e \u0026 \"go\""""))
        assertTrue(html.contains("StripeCheckoutBridge"))
    }

    @Test
    fun buildRejectsMalformedRequest() {
        val bad =
            StripeCheckoutRequest(
                clientSecret = "not-a-secret",
                publishableKey = "pk_test_123",
                merchantDisplayName = "Travel",
            )
        assertFailsWith<IllegalArgumentException> {
            StripeCheckoutDocument.build(bad, theme, labels)
        }
    }

    @Test
    fun parseBridgeOutcomeMapsStatusesAndSanitizesErrors() {
        assertEquals(
            StripeCheckoutResult.Completed,
            StripeCheckoutDocument.parseBridgeOutcome("succeeded", null, "Fallback"),
        )
        assertEquals(
            StripeCheckoutResult.Canceled,
            StripeCheckoutDocument.parseBridgeOutcome("canceled", null, "Fallback"),
        )
        assertEquals(
            StripeCheckoutResult.Failed("Your card was declined."),
            StripeCheckoutDocument.parseBridgeOutcome("failed", "  Your card was declined.\n\r", "Fallback"),
        )
        assertEquals(
            StripeCheckoutResult.Failed("Fallback"),
            StripeCheckoutDocument.parseBridgeOutcome("failed", "   ", "Fallback"),
        )
        assertEquals(
            StripeCheckoutResult.Failed("Fallback"),
            StripeCheckoutDocument.parseBridgeOutcome("unexpected", "ignored", "Fallback"),
        )
    }

    @Test
    fun isAllowedMainFrameNavigationLocksToSyntheticOrigin() {
        assertTrue(StripeCheckoutDocument.isAllowedMainFrameNavigation("https://checkout.maproj.org/"))
        assertFalse(StripeCheckoutDocument.isAllowedMainFrameNavigation("http://checkout.maproj.org/"))
        assertFalse(StripeCheckoutDocument.isAllowedMainFrameNavigation("https://evil.example/"))
        assertFalse(StripeCheckoutDocument.isAllowedMainFrameNavigation("javascript:alert(1)"))
        assertFalse(StripeCheckoutDocument.isAllowedMainFrameNavigation("file:///etc/passwd"))
        assertFalse(StripeCheckoutDocument.isAllowedMainFrameNavigation(null))
    }
}
