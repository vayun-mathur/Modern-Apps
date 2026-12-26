package com.vayunmathur.taxi.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.taxi.TaxiE2eFixtures
import com.vayunmathur.taxi.TaxiE2eRule
import com.vayunmathur.taxi.data.QuoteResult
import com.vayunmathur.taxi.data.uber.UberSession
import com.vayunmathur.taxi.network.lyft.LyftAuth
import com.vayunmathur.taxi.network.uber.UberAuth
import com.vayunmathur.taxi.network.uber.UberAuthResult
import com.vayunmathur.taxi.network.uber.UberProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * E2E coverage for AccountsScreen, LyftSignInScreen, payment-card management,
 * AddCardDialog (Cancel, client validation errors, Confirm), SignOutDialog
 * (Cancel and Confirm), and offline-stubbed Uber session/auth contracts.
 */
@RunWith(AndroidJUnit4::class)
class TaxiAccountsAndDialogsE2eTest {
    @get:Rule
    val e2e = TaxiE2eRule()

    @Test
    fun lyftSignIn_errorChallengeAndSuccess_persistsSessionAndUpdatesAccounts() {
        val smsStepAllowed = AtomicBoolean(false)
        val verifyAttempt = AtomicInteger(0)
        e2e.http.onSimple("/oauth2/access_token", "POST") { call ->
            val body = call.body as? String ?: ""
            when {
                body.contains("grant_type=client_credentials") -> {
                    if (!smsStepAllowed.get()) {
                        e2e.http.simple(
                            500,
                            """{"error":"server_error","error_description":"Auth unavailable"}""",
                            call.url,
                        )
                    } else {
                        e2e.http.simple(200, """{"access_token":"client-tok-e2e","expires_in":3600}""", call.url)
                    }
                }
                verifyAttempt.incrementAndGet() == 1 -> {
                    e2e.http.simple(
                        400,
                        """{"error":"challenge_required","error_description":"Confirm your email",""" +
                            """"challenges":[{"identifier":"email_match","data":"r***@example.com"}]}""",
                        call.url,
                    )
                }
                else -> {
                    e2e.http.simple(
                        200,
                        """{"access_token":"user-tok-e2e","refresh_token":"rt-e2e",""" +
                            """"expires_in":86400,"user_id":"42"}""",
                        call.url,
                    )
                }
            }
        }
        e2e.http.onSimple("/v1/phoneauth", "POST") { e2e.http.simple(200, "{}", it.url) }
        e2e.http.onRaw("/chargeaccounts") {
            e2e.http.raw(200, TaxiE2eFixtures.EMPTY_ACCOUNTS_JSON, url = it.url)
        }

        e2e.launchRideHome()
        e2e.clickText(TaxiE2eFixtures.SETTINGS_TAB)
        e2e.clickText(TaxiE2eFixtures.LYFT_PROVIDER)
        e2e.waitText(TaxiE2eFixtures.PHONE_LABEL)

        val phoneFields = e2e.editTexts(expectedMinCount = 1)
        phoneFields[0].setText("+15551234567")

        // First attempt surfaces client-token error cleanly.
        e2e.clickText(TaxiE2eFixtures.SEND_CODE)
        e2e.waitText("Could not obtain a Lyft client token")

        // Retry with stubbed client token + SMS auth succeeding.
        LyftAuth.resetClientTokenForTest()
        smsStepAllowed.set(true)
        e2e.clickText(TaxiE2eFixtures.SEND_CODE)
        e2e.waitText(TaxiE2eFixtures.VERIFICATION_CODE)
        e2e.waitText(TaxiE2eFixtures.VERIFY)

        // First verify triggers email_match challenge.
        val codeFields = e2e.editTexts(expectedMinCount = 2)
        codeFields[1].setText("424242")
        e2e.clickText(TaxiE2eFixtures.VERIFY)
        e2e.waitText(TaxiE2eFixtures.ACCOUNT_EMAIL)
        e2e.waitText("Confirm your email")

        // Answer email challenge and finish sign-in.
        val challengeFields = e2e.editTexts(expectedMinCount = 3)
        challengeFields[2].setText("rider@example.com")
        e2e.clickText(TaxiE2eFixtures.VERIFY)
        e2e.waitText("Signed in as +15551234567")
        e2e.clickText(TaxiE2eFixtures.DONE)

        e2e.waitText(TaxiE2eFixtures.SIGNED_IN)
        e2e.waitText(TaxiE2eFixtures.PAYMENT_NONE)
        assertTrue(e2e.isLyftSignedIn())
        e2e.assertAppInForeground()
    }

    @Test
    fun accounts_signedIn_errorRetrySetDefaultAndRemovePayment() {
        e2e.seedLyftSignedIn()
        val accountsCalls = AtomicInteger(0)
        val deleted = AtomicBoolean(false)
        e2e.http.onRaw("/chargeaccounts", "GET") { call ->
            when {
                accountsCalls.incrementAndGet() == 1 ->
                    e2e.http.raw(500, "Payments offline", contentType = "text/plain", url = call.url)
                deleted.get() ->
                    e2e.http.raw(200, TaxiE2eFixtures.SINGLE_MC_ACCOUNT_JSON, url = call.url)
                else ->
                    e2e.http.raw(200, TaxiE2eFixtures.TWO_ACCOUNTS_JSON, url = call.url)
            }
        }
        e2e.http.onRaw("/charge-accounts-multi-provider", "PUT") {
            e2e.http.raw(200, TaxiE2eFixtures.MC_DEFAULT_ACCOUNTS_JSON, url = it.url)
        }
        e2e.http.onRaw("/chargeaccounts/", "DELETE") {
            deleted.set(true)
            e2e.http.raw(200, "", url = it.url)
        }

        e2e.launchRideHome()
        e2e.clickText(TaxiE2eFixtures.SETTINGS_TAB)
        e2e.waitText("Couldn't load payment methods: Lyft returned HTTP 500: Payments offline")
        e2e.clickText(TaxiE2eFixtures.RETRY)

        e2e.waitText("Visa ••1111")
        e2e.waitText("Mastercard ••2222")
        e2e.waitText(TaxiE2eFixtures.PAYMENT_DEFAULT)

        e2e.clickText(TaxiE2eFixtures.SET_AS_DEFAULT)
        e2e.waitUntil(message = "expected PUT /charge-accounts-multi-provider") {
            e2e.http.callsTo("/charge-accounts-multi-provider", "PUT").isNotEmpty()
        }

        e2e.clickText(TaxiE2eFixtures.REMOVE)
        e2e.waitUntil(message = "expected DELETE /chargeaccounts/") {
            e2e.http.callsTo("/chargeaccounts/", "DELETE").isNotEmpty()
        }
        e2e.waitGone("Visa ••1111")
        e2e.waitText("Mastercard ••2222")
        e2e.assertAppInForeground()
    }

    @Test
    fun addCardDialog_cancelAndValidationErrors_neverContactProcessor() {
        e2e.seedLyftSignedIn()
        e2e.http.onRaw("/chargeaccounts") {
            e2e.http.raw(200, TaxiE2eFixtures.EMPTY_ACCOUNTS_JSON, url = it.url)
        }

        e2e.launchRideHome()
        e2e.clickText(TaxiE2eFixtures.SETTINGS_TAB)
        e2e.waitText(TaxiE2eFixtures.PAYMENT_NONE)

        // Cancel path: typing then cancelling dismisses without touching network.
        e2e.clickText(TaxiE2eFixtures.ADD_CARD)
        e2e.waitText(TaxiE2eFixtures.ADD_CARD_TITLE)
        val firstFields = e2e.dialogEditTexts(TaxiE2eFixtures.ADD_CARD_TITLE, expectedMinCount = 4)
        firstFields[0].setText("4111111111111111")
        e2e.clickInDialog(TaxiE2eFixtures.ADD_CARD_TITLE, TaxiE2eFixtures.CANCEL)
        e2e.waitGone(TaxiE2eFixtures.ADD_CARD_TITLE)

        // Validation errors path: invalid PAN, malformed expiry, expired date, short CVC.
        e2e.clickText(TaxiE2eFixtures.ADD_CARD)
        e2e.waitText(TaxiE2eFixtures.ADD_CARD_TITLE)
        val fields = e2e.dialogEditTexts(TaxiE2eFixtures.ADD_CARD_TITLE, expectedMinCount = 4)

        fields[0].setText("1234")
        e2e.clickInDialog(TaxiE2eFixtures.ADD_CARD_TITLE, TaxiE2eFixtures.ADD)
        e2e.waitText(TaxiE2eFixtures.CARD_INVALID_NUMBER)

        fields[0].setText("4111111111111111")
        fields[1].setText("99/99")
        e2e.clickInDialog(TaxiE2eFixtures.ADD_CARD_TITLE, TaxiE2eFixtures.ADD)
        e2e.waitText(TaxiE2eFixtures.CARD_INVALID_EXPIRY)

        fields[1].setText("01/20")
        e2e.clickInDialog(TaxiE2eFixtures.ADD_CARD_TITLE, TaxiE2eFixtures.ADD)
        e2e.waitText(TaxiE2eFixtures.CARD_EXPIRED)

        fields[1].setText("12/35")
        fields[2].setText("1")
        e2e.clickInDialog(TaxiE2eFixtures.ADD_CARD_TITLE, TaxiE2eFixtures.ADD)
        e2e.waitText(TaxiE2eFixtures.CARD_INVALID_CVC)

        e2e.clickInDialog(TaxiE2eFixtures.ADD_CARD_TITLE, TaxiE2eFixtures.CANCEL)
        e2e.waitGone(TaxiE2eFixtures.ADD_CARD_TITLE)
        assertTrue(e2e.http.callsTo("tokenization_strategies").isEmpty())
        assertTrue(e2e.http.callsTo("api.stripe.com").isEmpty())
        assertTrue(e2e.http.callsTo("charge-accounts-multi-provider").isEmpty())
        e2e.assertAppInForeground()
    }

    @Test
    fun addCardDialog_confirmValidCard_tokenizesViaStubAndRefreshesList() {
        e2e.seedLyftSignedIn()
        val cardAdded = AtomicBoolean(false)
        e2e.http.onRaw("/chargeaccounts", "GET") { call ->
            val body =
                if (cardAdded.get()) {
                    TaxiE2eFixtures.ADDED_AMEX_ACCOUNTS_JSON
                } else {
                    TaxiE2eFixtures.TWO_ACCOUNTS_JSON
                }
            e2e.http.raw(200, body, url = call.url)
        }
        e2e.http.onRaw("/v1/tokenization_strategies", "POST") {
            e2e.http.raw(200, TaxiE2eFixtures.STRIPE_STRATEGY_JSON, url = it.url)
        }
        e2e.http.onRaw("api.stripe.com/v1/tokens", "POST") {
            e2e.http.raw(200, TaxiE2eFixtures.STRIPE_TOKEN_JSON, url = it.url)
        }
        e2e.http.onRaw("/charge-accounts-multi-provider", "POST") {
            cardAdded.set(true)
            e2e.http.raw(200, TaxiE2eFixtures.ADDED_AMEX_ACCOUNTS_JSON, url = it.url)
        }

        e2e.launchRideHome()
        e2e.clickText(TaxiE2eFixtures.SETTINGS_TAB)
        e2e.waitText("Visa ••1111")

        e2e.clickText(TaxiE2eFixtures.ADD_CARD)
        e2e.waitText(TaxiE2eFixtures.ADD_CARD_TITLE)
        val fields = e2e.dialogEditTexts(TaxiE2eFixtures.ADD_CARD_TITLE, expectedMinCount = 4)
        fields[0].setText("4111111111111111")
        fields[1].setText("12/35")
        fields[2].setText("123")
        fields[3].setText("94105")
        e2e.clickInDialog(TaxiE2eFixtures.ADD_CARD_TITLE, TaxiE2eFixtures.SET_AS_DEFAULT)
        e2e.clickInDialog(TaxiE2eFixtures.ADD_CARD_TITLE, TaxiE2eFixtures.ADD)

        e2e.waitGone(TaxiE2eFixtures.ADD_CARD_TITLE)
        e2e.waitText("Amex ••4242")
        assertEquals(1, e2e.http.callsTo("/v1/tokenization_strategies", "POST").size)
        assertEquals(1, e2e.http.callsTo("api.stripe.com/v1/tokens", "POST").size)
        assertEquals(1, e2e.http.callsTo("/charge-accounts-multi-provider", "POST").size)
        e2e.assertAppInForeground()
    }

    @Test
    fun signOutDialog_cancelPreservesSession_andConfirmRevokesAndClears() {
        e2e.seedLyftSignedIn()
        e2e.http.onRaw("/chargeaccounts") {
            e2e.http.raw(200, TaxiE2eFixtures.TWO_ACCOUNTS_JSON, url = it.url)
        }
        e2e.http.onSimple("/oauth2/revoke_token", "POST") { e2e.http.simple(200, "", it.url) }

        e2e.launchRideHome()
        e2e.clickText(TaxiE2eFixtures.SETTINGS_TAB)
        e2e.waitText("Visa ••1111")

        // Cancel path: session stays signed in and zero revoke calls are made.
        e2e.clickText(TaxiE2eFixtures.SIGN_OUT)
        e2e.waitText(TaxiE2eFixtures.SIGN_OUT_TITLE)
        e2e.waitText(TaxiE2eFixtures.SIGN_OUT_MESSAGE)
        e2e.clickInDialog(TaxiE2eFixtures.SIGN_OUT_TITLE, TaxiE2eFixtures.CANCEL)
        e2e.waitGone(TaxiE2eFixtures.SIGN_OUT_TITLE)
        e2e.waitText(TaxiE2eFixtures.SIGNED_IN)
        e2e.waitText("Visa ••1111")
        assertTrue(e2e.http.callsTo("revoke_token").isEmpty())
        assertTrue(e2e.isLyftSignedIn())

        // Confirm path: revokes refresh + access tokens and updates Accounts UI.
        e2e.clickText(TaxiE2eFixtures.SIGN_OUT)
        e2e.waitText(TaxiE2eFixtures.SIGN_OUT_TITLE)
        e2e.clickInDialog(TaxiE2eFixtures.SIGN_OUT_TITLE, TaxiE2eFixtures.SIGN_OUT)
        e2e.waitGone(TaxiE2eFixtures.SIGN_OUT_TITLE)
        e2e.waitText(TaxiE2eFixtures.NOT_SIGNED_IN)
        e2e.waitText(TaxiE2eFixtures.PAYMENT_SIGN_IN)
        assertEquals(2, e2e.http.callsTo("revoke_token", "POST").size)
        assertFalse(e2e.isLyftSignedIn())
        e2e.assertAppInForeground()
    }

    @Test
    fun uberSessionProviderAndAuth_offlineStubbedContract() {
        e2e.seedUberSignedIn(true)
        e2e.launchRideHome()
        e2e.assertAppInForeground()

        val provider = UberProvider(e2e.targetContext)
        val session = UberSession(e2e.targetContext)
        runBlocking {
            assertTrue(provider.isSignedIn())
            val signedInQuote = provider.quotes(TaxiE2eFixtures.PICKUP_HOME, TaxiE2eFixtures.DROPOFF_WORK)
            assertTrue(signedInQuote is QuoteResult.Failed)

            session.clear()
            assertFalse(provider.isSignedIn())
            assertEquals(
                QuoteResult.NotSignedIn,
                provider.quotes(TaxiE2eFixtures.PICKUP_HOME, TaxiE2eFixtures.DROPOFF_WORK),
            )
        }

        e2e.http.onSimple("/rt/silk-screen/submit-form", "POST") { call ->
            val body = call.body as? String ?: ""
            when {
                body.contains("PHONE_NUMBER_INITIAL") ->
                    e2e.http.simple(
                        200,
                        """{"inAuthSessionID":"uber-sess-1","form":{"screens":[{"screenType":"PHONE_OTP"}]}}""",
                        call.url,
                    )
                body.contains("PHONE_SMS_OTP") ->
                    e2e.http.simple(
                        200,
                        """{"inAuthSessionID":"uber-sess-1","form":{"screens":[{"screenType":"HOME"}]}}""",
                        call.url,
                    )
                else -> e2e.http.simple(503, "maintenance", call.url)
            }
        }
        runBlocking {
            val step1 = UberAuth.startPhoneLogin("1", "2135551234") as UberAuthResult.NextScreen
            assertEquals("PHONE_OTP", step1.screenType)
            val step2 = UberAuth.submitSmsOtp(step1.sessionId, "123456") as UberAuthResult.NextScreen
            assertEquals("HOME", step2.screenType)
        }
        e2e.http.onSimple("/rt/silk-screen/submit-form", "POST") {
            e2e.http.simple(503, "maintenance", it.url)
        }
        runBlocking {
            val failed = UberAuth.startPhoneLogin("1", "2135551234")
            assertTrue(failed is UberAuthResult.Failed)
        }
    }
}
