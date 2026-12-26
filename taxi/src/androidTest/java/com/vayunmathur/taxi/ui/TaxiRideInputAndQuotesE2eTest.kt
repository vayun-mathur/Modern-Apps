package com.vayunmathur.taxi.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.taxi.TaxiE2eFixtures
import com.vayunmathur.taxi.TaxiE2eRule
import com.vayunmathur.taxi.intents.RideHandoffContract
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E coverage for RideScreen inputs, autocomplete suggestions, location
 * fallback/reset, `taxi://book` deep links, quote comparison states, and the
 * multi-step Lyft booking wizard (both Cancel and Confirm against stubs —
 * zero real network calls or live bookings).
 */
@RunWith(AndroidJUnit4::class)
class TaxiRideInputAndQuotesE2eTest {
    @get:Rule
    val e2e = TaxiE2eRule()

    @Test
    fun pickup_autoFillsFromCurrentLocation_andResetRestoresIt() {
        e2e.stubLocation(
            current = TaxiE2eFixtures.GPS_LOCATION,
            describe = TaxiE2eFixtures.PICKUP_GPS,
            search = { query ->
                if (query.contains("Ferry", ignoreCase = true)) {
                    listOf(TaxiE2eFixtures.PICKUP_HOME)
                } else {
                    emptyList()
                }
            },
        )
        e2e.launchRideHome()
        e2e.waitText(TaxiE2eFixtures.PICKUP_GPS.name)

        val fields = e2e.editTexts(expectedMinCount = 2)
        fields[0].setText("Ferry")
        e2e.waitText(TaxiE2eFixtures.PICKUP_HOME.name)
        e2e.clickText(TaxiE2eFixtures.PICKUP_HOME.name)
        e2e.waitText(TaxiE2eFixtures.PICKUP_HOME.name)

        e2e.clickDesc(TaxiE2eFixtures.USE_CURRENT_LOCATION_DESC)
        e2e.waitText(TaxiE2eFixtures.PICKUP_GPS.name)
        e2e.assertAppInForeground()
    }

    @Test
    fun pickupAndDropoff_searchSelectAndClearDestination_resetsQuotes() {
        e2e.seedLyftSignedIn()
        e2e.http.onRaw("/v2/offerings") {
            e2e.http.raw(200, TaxiE2eFixtures.MULTI_OFFERS_JSON, url = it.url)
        }
        e2e.stubLocation(
            current = null,
            search = { query ->
                when {
                    query.contains("Ferry", ignoreCase = true) -> listOf(TaxiE2eFixtures.PICKUP_HOME)
                    query.contains("Central", ignoreCase = true) -> listOf(TaxiE2eFixtures.DROPOFF_WORK)
                    else -> emptyList()
                }
            },
        )
        e2e.launchRideHome()
        e2e.waitText(TaxiE2eFixtures.ENTER_DESTINATION)

        val fields = e2e.editTexts(expectedMinCount = 2)
        fields[0].setText("Ferry")
        e2e.waitText(TaxiE2eFixtures.PICKUP_HOME.name)
        e2e.clickText(TaxiE2eFixtures.PICKUP_HOME.name)

        val updatedFields = e2e.editTexts(expectedMinCount = 2)
        updatedFields[1].setText("Central")
        e2e.waitText(TaxiE2eFixtures.DROPOFF_WORK.name)
        e2e.clickText(TaxiE2eFixtures.DROPOFF_WORK.name)

        e2e.waitText(TaxiE2eFixtures.CHOOSE_RIDE)
        e2e.waitText("Lyft Standard")

        e2e.clickDesc(TaxiE2eFixtures.CLEAR_DESTINATION_DESC)
        e2e.waitText(TaxiE2eFixtures.ENTER_DESTINATION)
        e2e.waitGone("Lyft Standard")
        e2e.assertAppInForeground()
    }

    @Test
    fun search_noMatchQuery_keepsEmptyRouteAndSendsNoQuoteRequest() {
        e2e.seedLyftSignedIn()
        e2e.stubLocation(current = null, search = { emptyList() })
        e2e.launchRideHome()

        val fields = e2e.editTexts(expectedMinCount = 2)
        fields[1].setText("NoMatchingPlace999")
        e2e.waitText(TaxiE2eFixtures.ENTER_DESTINATION)
        assertTrue(e2e.http.callsTo("/v2/offerings").isEmpty())
        e2e.assertAppInForeground()
    }

    @Test
    fun quotes_loadingAndMultiOptionResults_sortedCheapestFirstWithBadges() {
        e2e.seedLyftSignedIn()
        val releaseQuotes = CompletableDeferred<Unit>()
        e2e.http.onRaw("/v2/offerings") {
            releaseQuotes.await()
            e2e.http.raw(200, TaxiE2eFixtures.MULTI_OFFERS_JSON, url = it.url)
        }
        e2e.launchBookingDeepLink(sampleBookingLink())

        e2e.waitText(TaxiE2eFixtures.PICKUP_HOME.name)
        e2e.waitText(TaxiE2eFixtures.DROPOFF_WORK.name)
        e2e.waitText(TaxiE2eFixtures.COMPARING_FARES)
        releaseQuotes.complete(Unit)

        e2e.waitText(TaxiE2eFixtures.CHOOSE_RIDE)
        val cheapest = e2e.waitText("Lyft Standard")
        e2e.waitText(TaxiE2eFixtures.BEST_PRICE)
        e2e.waitText("$11.00")
        e2e.waitText("$14.00")
        e2e.waitText("4 min away · 4 seats")

        val middle = e2e.waitText("Priority Pickup")
        e2e.waitText("$16.00 – $19.00")
        e2e.waitText("2 min away · 4 seats")

        val expensive = e2e.waitText("Lyft XL")
        e2e.waitText("$24.50")
        e2e.waitText("1.5× surge")
        e2e.waitText("6 min away · 6 seats")

        assertTrue(
            "expected cheapest option above middle option",
            cheapest.visibleBounds.top < middle.visibleBounds.top,
        )
        assertTrue(
            "expected middle option above most expensive option",
            middle.visibleBounds.top < expensive.visibleBounds.top,
        )
        e2e.assertAppInForeground()
    }

    @Test
    fun bookingDeepLink_signedOut_showsSignInPromptWithZeroQuoteCalls() {
        e2e.launchBookingDeepLink(sampleBookingLink())
        e2e.waitText(TaxiE2eFixtures.SIGN_IN_LYFT_FARES)
        e2e.waitText(TaxiE2eFixtures.BOOK_WITH_LYFT)
        assertTrue(e2e.http.callsTo("/v2/offerings").isEmpty())
        e2e.assertAppInForeground()
    }

    @Test
    fun bookingDeepLink_providerFailure_showsErrorCardWithoutCrash() {
        e2e.seedLyftSignedIn()
        e2e.http.onRaw("/v2/offerings") {
            e2e.http.raw(500, "Upstream unavailable", contentType = "text/plain", url = it.url)
        }
        e2e.launchBookingDeepLink(sampleBookingLink())
        e2e.waitText("Lyft returned HTTP 500: Upstream unavailable")
        e2e.waitText(TaxiE2eFixtures.BOOK_WITH_LYFT)
        e2e.assertAppInForeground()
    }

    @Test
    fun bookingDeepLink_malformedCoordinates_degradesToEmptyRideScreen() {
        e2e.launchBookingDeepLink("taxi://book?pickup_lat=999&pickup_lng=0&dest_lat=37.7&dest_lng=-122.4")
        e2e.waitText(TaxiE2eFixtures.ENTER_DESTINATION)
        assertTrue(e2e.http.callsTo("/v2/offerings").isEmpty())
        e2e.assertAppInForeground()
    }

    @Test
    fun lyftBookingWizard_cancelAtPickerAndConfirm_neverCreatesRide() {
        e2e.seedLyftSignedIn()
        e2e.http.onRaw("/v2/offerings") {
            e2e.http.raw(200, TaxiE2eFixtures.MULTI_OFFERS_JSON, url = it.url)
        }
        e2e.http.onRaw("/chargeaccounts") {
            e2e.http.raw(200, TaxiE2eFixtures.TWO_ACCOUNTS_JSON, url = it.url)
        }
        e2e.http.onRaw("/v1/core_trips/create", "POST") {
            e2e.http.raw(200, TaxiE2eFixtures.CREATED_RIDE_JSON, url = it.url)
        }
        e2e.launchBookingDeepLink(sampleBookingLink())
        e2e.waitText("Lyft Standard")

        // Step 1 Cancel: payment picker dialog dismisses with zero create-ride calls.
        e2e.clickText("Lyft Standard")
        e2e.waitText(TaxiE2eFixtures.CHOOSE_PAYMENT)
        e2e.waitText("Visa ••1111")
        e2e.waitText("Mastercard ••2222")
        e2e.clickInDialog(TaxiE2eFixtures.CHOOSE_PAYMENT, TaxiE2eFixtures.CANCEL)
        e2e.waitGone(TaxiE2eFixtures.CHOOSE_PAYMENT)
        assertTrue(e2e.http.callsTo("/v1/core_trips/create").isEmpty())

        // Step 2 Cancel: pick second card, advance to confirm, then cancel.
        e2e.clickText("Lyft Standard")
        e2e.waitText(TaxiE2eFixtures.CHOOSE_PAYMENT)
        e2e.clickInDialog(TaxiE2eFixtures.CHOOSE_PAYMENT, "Mastercard ••2222")
        e2e.clickInDialog(TaxiE2eFixtures.CHOOSE_PAYMENT, TaxiE2eFixtures.CONTINUE)
        e2e.waitText(TaxiE2eFixtures.CONFIRM_BOOKING)
        e2e.waitText("Charge to Mastercard ••2222")
        e2e.clickInDialog(TaxiE2eFixtures.CONFIRM_BOOKING, TaxiE2eFixtures.CANCEL)
        e2e.waitGone(TaxiE2eFixtures.CONFIRM_BOOKING)
        assertTrue(e2e.http.callsTo("/v1/core_trips/create").isEmpty())
        e2e.assertAppInForeground()
    }

    @Test
    fun lyftBookingWizard_confirmAgainstStub_createsRideAndClearsPending() {
        e2e.seedLyftSignedIn()
        e2e.http.onRaw("/v2/offerings") {
            e2e.http.raw(200, TaxiE2eFixtures.MULTI_OFFERS_JSON, url = it.url)
        }
        e2e.http.onRaw("/chargeaccounts") {
            e2e.http.raw(200, TaxiE2eFixtures.TWO_ACCOUNTS_JSON, url = it.url)
        }
        e2e.http.onRaw("/v1/core_trips/create", "POST") {
            e2e.http.raw(200, TaxiE2eFixtures.CREATED_RIDE_JSON, url = it.url)
        }
        e2e.http.onRaw("/v1/activeride") {
            e2e.http.raw(200, TaxiE2eFixtures.activeRideJson("ride-888", "pending"), url = it.url)
        }
        e2e.launchBookingDeepLink(sampleBookingLink())
        e2e.waitText("Lyft Standard")

        e2e.clickText("Lyft Standard")
        e2e.waitText(TaxiE2eFixtures.CHOOSE_PAYMENT)
        e2e.clickInDialog(TaxiE2eFixtures.CHOOSE_PAYMENT, "Mastercard ••2222")
        e2e.clickInDialog(TaxiE2eFixtures.CHOOSE_PAYMENT, TaxiE2eFixtures.CONTINUE)
        e2e.waitText(TaxiE2eFixtures.CONFIRM_BOOKING)
        e2e.clickInDialog(TaxiE2eFixtures.CONFIRM_BOOKING, TaxiE2eFixtures.BOOK)

        val createdTitle = "Ride created (ride-888)"
        e2e.waitText(createdTitle)
        assertEquals(1, e2e.http.callsTo("/v1/core_trips/create", "POST").size)
        assertNull("pending offer should be cleared after Created", e2e.pendingRide())
        e2e.clickInDialog(createdTitle, TaxiE2eFixtures.CLOSE)
        e2e.waitGone(createdTitle)
        e2e.assertAppInForeground()
    }

    @Test
    fun lyftBookingWizard_noPaymentMethods_showsFailureAndCloses() {
        e2e.seedLyftSignedIn()
        e2e.http.onRaw("/v2/offerings") {
            e2e.http.raw(200, TaxiE2eFixtures.MULTI_OFFERS_JSON, url = it.url)
        }
        e2e.http.onRaw("/chargeaccounts") {
            e2e.http.raw(200, TaxiE2eFixtures.EMPTY_ACCOUNTS_JSON, url = it.url)
        }
        e2e.launchBookingDeepLink(sampleBookingLink())
        e2e.waitText("Lyft Standard")

        e2e.clickText("Lyft Standard")
        e2e.waitText("Booking failed: Add a card in Settings to book.")
        e2e.clickText(TaxiE2eFixtures.CLOSE)
        e2e.waitGone("Booking failed: Add a card in Settings to book.")
        assertTrue(e2e.http.callsTo("/v1/core_trips/create").isEmpty())
        e2e.assertAppInForeground()
    }

    private fun sampleBookingLink(): String =
        RideHandoffContract.bookingDeepLink(
            pickupLat = TaxiE2eFixtures.PICKUP_HOME.location.latitude,
            pickupLng = TaxiE2eFixtures.PICKUP_HOME.location.longitude,
            pickupLabel = TaxiE2eFixtures.PICKUP_HOME.name,
            destLat = TaxiE2eFixtures.DROPOFF_WORK.location.latitude,
            destLng = TaxiE2eFixtures.DROPOFF_WORK.location.longitude,
            destLabel = TaxiE2eFixtures.DROPOFF_WORK.name,
        )
}
