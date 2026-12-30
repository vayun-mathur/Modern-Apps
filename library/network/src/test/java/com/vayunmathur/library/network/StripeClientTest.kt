package com.vayunmathur.library.network

import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class StripeClientTest {
    private val realTransport = StripeClient.transport

    @AfterTest
    fun restoreTransport() {
        StripeClient.transport = realTransport
    }

    @Test
    fun parsePaymentIntentIdValidatesFormat() {
        assertEquals("pi_3AbC123", StripeClient.parsePaymentIntentId("pi_3AbC123_secret_xYz987"))
        assertNull(StripeClient.parsePaymentIntentId(""))
        assertNull(StripeClient.parsePaymentIntentId("pi_test_secret"))
        assertNull(StripeClient.parsePaymentIntentId("seti_123_secret_abc"))
        assertNull(StripeClient.parsePaymentIntentId("pi_123/../x_secret_abc"))
        assertNull(StripeClient.parsePaymentIntentId("pi_123_secret_abc\n"))
    }

    @Test
    fun isValidPublishableKeyValidatesFormat() {
        assertTrue(StripeClient.isValidPublishableKey("pk_live_51AbC_123"))
        assertTrue(StripeClient.isValidPublishableKey("pk_test_99XyZ"))
        assertFalse(StripeClient.isValidPublishableKey(""))
        assertFalse(StripeClient.isValidPublishableKey("sk_live_secret"))
        assertFalse(StripeClient.isValidPublishableKey("pk_live_bad key"))
        assertFalse(StripeClient.isValidPublishableKey("pk_live_bad\"quote"))
    }

    @Test
    fun retrievePaymentIntentParsesResponseAndSendsBearerAuth() =
        runTest {
            var capturedUrl: String? = null
            var capturedHeaders: Map<String, String>? = null
            StripeClient.transport = { url, headers ->
                capturedUrl = url
                capturedHeaders = headers
                SimpleResponse(
                    status = 200,
                    statusMessage = "OK",
                    body =
                        """{"id":"pi_123","amount":1599,"currency":"usd","status":"requires_payment_method","extra":true}""",
                    headers = emptyMap(),
                    url = url,
                )
            }

            val intent = StripeClient.retrievePaymentIntent("pi_123_secret_abc", "pk_test_valid123")

            assertNotNull(intent)
            assertEquals("pi_123", intent.id)
            assertEquals(1599L, intent.amount)
            assertEquals("usd", intent.currency)
            assertEquals("requires_payment_method", intent.status)
            assertEquals(
                "https://api.stripe.com/v1/payment_intents/pi_123?client_secret=pi_123_secret_abc",
                capturedUrl,
            )
            assertEquals("Bearer pk_test_valid123", capturedHeaders?.get("Authorization"))
        }

    @Test
    fun retrievePaymentIntentRejectsMalformedInputsWithoutCallingTransport() =
        runTest {
            var calls = 0
            StripeClient.transport = { _, _ ->
                calls++
                SimpleResponse(200, "OK", "{}", emptyMap(), "")
            }

            assertNull(StripeClient.retrievePaymentIntent("pi_test_secret", "pk_test_valid123"))
            assertNull(StripeClient.retrievePaymentIntent("pi_123_secret_abc", "sk_live_nope"))
            assertEquals(0, calls)
        }

    @Test
    fun retrievePaymentIntentReturnsNullOnHttpAndIoAndJsonErrors() =
        runTest {
            StripeClient.transport = { url, _ ->
                SimpleResponse(401, "Unauthorized", """{"error":{}}""", emptyMap(), url)
            }
            assertNull(StripeClient.retrievePaymentIntent("pi_123_secret_abc", "pk_test_valid123"))

            StripeClient.transport = { _, _ -> throw IOException("offline") }
            assertNull(StripeClient.retrievePaymentIntent("pi_123_secret_abc", "pk_test_valid123"))

            StripeClient.transport = { url, _ ->
                SimpleResponse(200, "OK", "not-json", emptyMap(), url)
            }
            assertNull(StripeClient.retrievePaymentIntent("pi_123_secret_abc", "pk_test_valid123"))
        }
}
