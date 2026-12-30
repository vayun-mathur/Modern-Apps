package com.vayunmathur.library.network

import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class StripeClientTest {
    private val realTransport = StripeClient.transport
    private val validCard =
        StripeCardInput(
            number = "4242 4242 4242 4242",
            expMonth = 12,
            expYear = 2028,
            cvc = "123",
            postalCode = "94107",
        )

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
    fun encodeFormBodyPercentEncodesBracketsSpacesAndUtf8() {
        val encoded =
            StripeClient.encodeFormBody(
                listOf(
                    "type" to "card",
                    "card[number]" to "4242424242424242",
                    "billing_details[address][postal_code]" to "SW1A 1AA+é",
                ),
            )
        assertEquals(
            "type=card&card%5Bnumber%5D=4242424242424242&" +
                "billing_details%5Baddress%5D%5Bpostal_code%5D=SW1A+1AA%2B%C3%A9",
            encoded,
        )
    }

    @Test
    fun retrievePaymentIntentParsesResponseAndSendsBearerAuthWithoutUserAgent() =
        runTest {
            var capturedUrl: String? = null
            var capturedMethod: String? = null
            var capturedHeaders: Map<String, String>? = null
            var capturedBody: String? = "unexpected"
            StripeClient.transport = { url, method, headers, body ->
                capturedUrl = url
                capturedMethod = method
                capturedHeaders = headers
                capturedBody = body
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
            assertEquals("GET", capturedMethod)
            assertNull(capturedBody)
            assertEquals(
                "https://api.stripe.com/v1/payment_intents/pi_123?client_secret=pi_123_secret_abc",
                capturedUrl,
            )
            assertEquals("Bearer pk_test_valid123", capturedHeaders?.get("Authorization"))
            assertEquals("application/json", capturedHeaders?.get("Accept"))
            assertFalse(capturedHeaders!!.keys.any { it.equals("User-Agent", ignoreCase = true) })
        }

    @Test
    fun retrievePaymentIntentRejectsMalformedInputsWithoutCallingTransport() =
        runTest {
            var calls = 0
            StripeClient.transport = { _, _, _, _ ->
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
            StripeClient.transport = { url, _, _, _ ->
                SimpleResponse(401, "Unauthorized", """{"error":{}}""", emptyMap(), url)
            }
            assertNull(StripeClient.retrievePaymentIntent("pi_123_secret_abc", "pk_test_valid123"))

            StripeClient.transport = { _, _, _, _ -> throw IOException("offline") }
            assertNull(StripeClient.retrievePaymentIntent("pi_123_secret_abc", "pk_test_valid123"))

            StripeClient.transport = { url, _, _, _ ->
                SimpleResponse(200, "OK", "not-json", emptyMap(), url)
            }
            assertNull(StripeClient.retrievePaymentIntent("pi_123_secret_abc", "pk_test_valid123"))
        }

    @Test
    fun createCardPaymentMethodPostsFormAndReturnsId() =
        runTest {
            var capturedUrl: String? = null
            var capturedMethod: String? = null
            var capturedHeaders: Map<String, String>? = null
            var capturedBody: String? = null
            StripeClient.transport = { url, method, headers, body ->
                capturedUrl = url
                capturedMethod = method
                capturedHeaders = headers
                capturedBody = body
                SimpleResponse(200, "OK", """{"id":"pm_1AbC_99"}""", emptyMap(), url)
            }

            val result = StripeClient.createCardPaymentMethod("pk_test_valid123", validCard)

            assertTrue(result.isSuccess)
            assertEquals("pm_1AbC_99", result.getOrNull())
            assertEquals("https://api.stripe.com/v1/payment_methods", capturedUrl)
            assertEquals("POST", capturedMethod)
            assertEquals("Bearer pk_test_valid123", capturedHeaders?.get("Authorization"))
            assertEquals("application/json", capturedHeaders?.get("Accept"))
            assertEquals("application/x-www-form-urlencoded", capturedHeaders?.get("Content-Type"))
            assertFalse(capturedHeaders!!.keys.any { it.equals("User-Agent", ignoreCase = true) })
            assertEquals(
                "type=card&card%5Bnumber%5D=4242424242424242&card%5Bexp_month%5D=12&" +
                    "card%5Bexp_year%5D=2028&card%5Bcvc%5D=123&" +
                    "billing_details%5Baddress%5D%5Bpostal_code%5D=94107",
                capturedBody,
            )
        }

    @Test
    fun createCardPaymentMethodExtractsAndRedactsStripeErrorAndRejectsBadInputs() =
        runTest {
            var calls = 0
            StripeClient.transport = { url, _, _, _ ->
                calls++
                SimpleResponse(
                    402,
                    "Payment Required",
                    """{"error":{"message":"Card 4242 4242 4242 4242 was declined.\n\r"}}""",
                    emptyMap(),
                    url,
                )
            }

            val badKey = StripeClient.createCardPaymentMethod("sk_test_bad", validCard)
            val badCard =
                StripeClient.createCardPaymentMethod(
                    "pk_test_ok",
                    validCard.copy(number = "4242424242424243"),
                )
            assertTrue(badKey.isFailure)
            assertTrue(badCard.isFailure)
            assertEquals(0, calls)

            val declined = StripeClient.createCardPaymentMethod("pk_test_ok", validCard)
            assertTrue(declined.isFailure)
            assertEquals("Card [REDACTED] was declined.", declined.exceptionOrNull()?.message)

            StripeClient.transport = { _, _, _, _ -> throw IOException("network down") }
            assertTrue(StripeClient.createCardPaymentMethod("pk_test_ok", validCard).isFailure)

            StripeClient.transport = { url, _, _, _ -> SimpleResponse(200, "OK", "not-json", emptyMap(), url) }
            assertTrue(StripeClient.createCardPaymentMethod("pk_test_ok", validCard).isFailure)
        }

    @Test
    fun confirmPaymentIntentHandlesAllStatusesAndRejectsNonHttpsRedirect() =
        runTest {
            var capturedBody: String? = null
            StripeClient.transport = { url, _, _, body ->
                capturedBody = body
                SimpleResponse(200, "OK", """{"status":"succeeded"}""", emptyMap(), url)
            }
            assertEquals(
                StripeConfirmResult.Succeeded,
                StripeClient.confirmPaymentIntent("pk_test_ok", "pi_123_secret_abc", "pm_abc"),
            )
            assertTrue(capturedBody!!.contains("use_stripe_sdk=false"))
            assertTrue(capturedBody!!.contains("payment_method=pm_abc"))

            StripeClient.transport = { url, _, _, _ ->
                SimpleResponse(200, "OK", """{"status":"requires_capture"}""", emptyMap(), url)
            }
            assertEquals(
                StripeConfirmResult.Succeeded,
                StripeClient.confirmPaymentIntent("pk_test_ok", "pi_123_secret_abc", "pm_abc"),
            )

            StripeClient.transport = { url, _, _, _ ->
                SimpleResponse(200, "OK", """{"status":"processing"}""", emptyMap(), url)
            }
            assertEquals(
                StripeConfirmResult.Processing,
                StripeClient.confirmPaymentIntent("pk_test_ok", "pi_123_secret_abc", "pm_abc"),
            )

            StripeClient.transport = { url, _, _, _ ->
                SimpleResponse(
                    200,
                    "OK",
                    """{"status":"requires_action","next_action":{"type":"redirect_to_url","redirect_to_url":{"url":"https://hooks.stripe.com/3ds?token=secret123","return_url":"https://checkout.maproj.org/done?ref=abc"}}}""",
                    emptyMap(),
                    url,
                )
            }
            val redirect =
                assertIs<StripeConfirmResult.RequiresRedirect>(
                    StripeClient.confirmPaymentIntent("pk_test_ok", "pi_123_secret_abc", "pm_abc"),
                )
            assertEquals("https://hooks.stripe.com/3ds?token=secret123", redirect.redirectUrl)
            assertEquals("https://checkout.maproj.org/done?ref=abc", redirect.returnUrl)
            assertFalse(redirect.toString().contains("secret123"))
            assertFalse(redirect.toString().contains("ref=abc"))

            StripeClient.transport = { url, _, _, _ ->
                SimpleResponse(
                    200,
                    "OK",
                    """{"status":"requires_action","next_action":{"type":"redirect_to_url","redirect_to_url":{"url":"http://insecure.example/3ds"}}}""",
                    emptyMap(),
                    url,
                )
            }
            assertIs<StripeConfirmResult.Failed>(
                StripeClient.confirmPaymentIntent("pk_test_ok", "pi_123_secret_abc", "pm_abc"),
            )

            StripeClient.transport = { url, _, _, _ ->
                SimpleResponse(
                    402,
                    "Payment Required",
                    """{"error":{"message":"Insufficient funds."}}""",
                    emptyMap(),
                    url,
                )
            }
            val failed =
                assertIs<StripeConfirmResult.Failed>(
                    StripeClient.confirmPaymentIntent("pk_test_ok", "pi_123_secret_abc", "pm_abc"),
                )
            assertEquals("Insufficient funds.", failed.message)
        }

    @Test
    fun confirmPaymentIntentRejectsMalformedInputsWithoutCallingTransport() =
        runTest {
            var calls = 0
            StripeClient.transport = { _, _, _, _ ->
                calls++
                SimpleResponse(200, "OK", "{}", emptyMap(), "")
            }

            assertIs<StripeConfirmResult.Failed>(
                StripeClient.confirmPaymentIntent("sk_test_bad", "pi_123_secret_abc", "pm_1"),
            )
            assertIs<StripeConfirmResult.Failed>(
                StripeClient.confirmPaymentIntent("pk_test_ok", "bad_secret", "pm_1"),
            )
            assertIs<StripeConfirmResult.Failed>(
                StripeClient.confirmPaymentIntent("pk_test_ok", "pi_123_secret_abc", "card_1"),
            )
            assertIs<StripeConfirmResult.Failed>(
                StripeClient.confirmPaymentIntent("pk_test_ok", "pi_123_secret_abc", "pm_1", "http://example.com/ret"),
            )
            assertEquals(0, calls)
        }

    @Test
    fun confirmCardPaymentOrchestratesPaymentMethodThenConfirmAndValidatesUpfront() =
        runTest {
            val urls = mutableListOf<String>()
            StripeClient.transport = { url, _, _, _ ->
                urls += url
                when {
                    url.endsWith("/payment_methods") ->
                        SimpleResponse(200, "OK", """{"id":"pm_999"}""", emptyMap(), url)
                    url.endsWith("/payment_intents/pi_123/confirm") ->
                        SimpleResponse(200, "OK", """{"status":"succeeded"}""", emptyMap(), url)
                    else -> SimpleResponse(404, "Not Found", "", emptyMap(), url)
                }
            }

            assertIs<StripeConfirmResult.Failed>(
                StripeClient.confirmCardPayment("pk_test_ok", "bad_secret", validCard),
            )
            assertEquals(emptyList(), urls)

            assertEquals(
                StripeConfirmResult.Succeeded,
                StripeClient.confirmCardPayment("pk_test_ok", "pi_123_secret_abc", validCard),
            )
            assertEquals(
                listOf(
                    "https://api.stripe.com/v1/payment_methods",
                    "https://api.stripe.com/v1/payment_intents/pi_123/confirm",
                ),
                urls,
            )
        }

    @Test
    fun checkPaymentIntentAfterRedirectPollsOnlyWhileRequiresAction() =
        runTest {
            val statuses = ArrayDeque(listOf("requires_action", "requires_action", "succeeded"))
            var calls = 0
            StripeClient.transport = { url, _, _, _ ->
                calls++
                val status = statuses.removeFirst()
                SimpleResponse(200, "OK", """{"id":"pi_123","status":"$status"}""", emptyMap(), url)
            }

            val ok =
                StripeClient.checkPaymentIntentAfterRedirect(
                    publishableKey = "pk_test_ok",
                    clientSecret = "pi_123_secret_abc",
                    maxAttempts = 5,
                    pollDelayMs = 0L,
                )
            assertEquals(StripeConfirmResult.Succeeded, ok)
            assertEquals(3, calls)

            calls = 0
            StripeClient.transport = { url, _, _, _ ->
                calls++
                SimpleResponse(200, "OK", """{"id":"pi_123","status":"requires_payment_method"}""", emptyMap(), url)
            }
            assertIs<StripeConfirmResult.Failed>(
                StripeClient.checkPaymentIntentAfterRedirect(
                    "pk_test_ok",
                    "pi_123_secret_abc",
                    maxAttempts = 5,
                    pollDelayMs = 0L,
                ),
            )
            assertEquals(1, calls)

            calls = 0
            StripeClient.transport = { url, _, _, _ ->
                calls++
                SimpleResponse(200, "OK", """{"id":"pi_123","status":"requires_action"}""", emptyMap(), url)
            }
            assertIs<StripeConfirmResult.Failed>(
                StripeClient.checkPaymentIntentAfterRedirect(
                    "pk_test_ok",
                    "pi_123_secret_abc",
                    maxAttempts = 3,
                    pollDelayMs = 0L,
                ),
            )
            assertEquals(3, calls)
        }
}
