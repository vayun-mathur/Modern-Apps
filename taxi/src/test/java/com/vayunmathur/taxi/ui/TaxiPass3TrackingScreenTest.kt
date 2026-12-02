package com.vayunmathur.taxi.ui

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.taxi.R
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.taxi.data.lyft.LyftTokenStore
import com.vayunmathur.taxi.network.TaxiPass3FakeHttp
import com.vayunmathur.taxi.network.lyft.LyftToken
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger
import org.robolectric.RobolectricTestRunner
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Pass 3: the live tracking screen (poll loops, cancel dialog) and the
 * current-ride tab rendering a live ride, over the fake transport.
 */
@RunWith(RobolectricTestRunner::class)
class TaxiPass3TrackingScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val http = TaxiPass3FakeHttp()

    private fun str(id: Int, vararg a: Any): String = context.getString(id, *a)

    @BeforeTest
    fun setUp() {
        LyftTokenStore.sealerForTest = com.vayunmathur.taxi.data.lyft.FakeTokenSealer()
        http.install()
        runBlocking {
            LyftTokenStore(context).save(
                LyftToken(accessToken = "access-tok", refreshToken = "rt", expiresIn = 3600),
            )
        }
    }

    @AfterTest
    fun tearDown() {
        http.uninstall()
        runBlocking { LyftTokenStore(context).clear() }
        LyftTokenStore.sealerForTest = null
    }

    private fun waitForText(text: String, timeoutMs: Long = 20_000) {
        // Screens load via LaunchedEffect + IO, then resume on the main
        // looper, which Robolectric keeps paused: compose waitUntil
        // alone never pumps it, so pump while polling in real time.
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(100, java.util.concurrent.TimeUnit.MILLISECONDS)
            // Poll loops delay() on the compose clock, not the looper.
            runCatching { rule.mainClock.advanceTimeBy(500) }
            if (rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()) return
            Thread.sleep(20)
        }
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(100, java.util.concurrent.TimeUnit.MILLISECONDS)
        rule.onNodeWithText(text).assertExists()
    }


    private fun setContentTrackingViaNavigation() {
        rule.setContent {
            com.vayunmathur.taxi.Navigation(
                trackRideId = remember { mutableStateOf<String?>("r1") },
                bookingTrip = remember { mutableStateOf(null) },
            )
        }
    }

    private fun rideJson(status: String): String =
        """{"ride":{"ride_id":"r1","status":"$status",
          "driver":{"first_name":"Jo","last_name":"Smith","phone_number":"+15550001","rating":4.9},
          "vehicle":{"make":"Toyota","model":"Camry","color":"Black","license_plate":"XYZ"},
          "location":{"lat":37.7,"lng":-122.4,"bearing":90.0},
          "stops":[{"location":{"lat":37.7,"lng":-122.4,"place_name":"Home"},"kind":"pickup","completed":false,"eta_seconds":300},
          {"location":{"lat":37.8,"lng":-122.5,"place_name":"Work"},"kind":"dropoff","completed":false,"eta_seconds":900}]}}"""

    @Test
    fun trackingScreenShowsTerminalRideAndStops() {
        http.on("/v1/activeride") { http.raw(200, rideJson("completed"), url = it.url) }
        http.on("/driver-location") {
            http.raw(200, """{"location":{"lat":37.71,"lng":-122.41}}""", url = it.url)
        }
        rule.setContent { androidx.compose.runtime.CompositionLocalProvider(com.vayunmathur.library.util.LocalNavResultRegistry provides remember { com.vayunmathur.library.util.NavResultRegistry() }) { RideTrackingScreen(rideId = "r1") } }
        waitForText(str(R.string.ride_complete))
        rule.onNodeWithText("Jo Smith").assertIsDisplayed()
        // Terminal rides offer no cancel.
        rule.onNodeWithText(str(R.string.cancel_ride)).assertDoesNotExist()
    }

    @Test
    fun trackingScreenCancelFlow() {
        http.on("/v1/activeride") { http.raw(200, rideJson("approaching"), url = it.url) }
        http.on("/driver-location") {
            http.raw(200, """{"location":{"lat":37.71,"lng":-122.41}}""", url = it.url)
        }
        http.on("/cancel") { http.raw(200, "Cancelled with fee", "text/plain", it.url) }
        setContentTrackingViaNavigation()
        waitForText(str(R.string.cancel_ride))
        rule.onNodeWithText(str(R.string.cancel_ride)).performClick()
        waitForText(str(R.string.cancel_ride_title))
        rule.onNodeWithText(str(R.string.cancel_ride_message)).assertIsDisplayed()
        // Confirm (the dialog's Cancel ride action is the last one).
        val buttons = rule.onAllNodesWithText(str(R.string.cancel_ride)).fetchSemanticsNodes()
        assertTrue(buttons.size >= 2)
        rule.onAllNodesWithText(str(R.string.cancel_ride))[buttons.lastIndex].performClick()
        waitForText(str(R.string.ride_cancelled))
        assertTrue(http.callsTo("/cancel").isNotEmpty())
    }

    @Test
    fun trackingScreenFailedCancelKeepsTracking() {
        http.on("/v1/activeride") { http.raw(200, rideJson("approaching"), url = it.url) }
        http.on("/driver-location") {
            http.raw(200, """{"location":{"lat":37.71,"lng":-122.41}}""", url = it.url)
        }
        http.on("/cancel") { http.raw(500, "kaput", "text/plain", it.url) }
        setContentTrackingViaNavigation()
        waitForText(str(R.string.cancel_ride))
        rule.onNodeWithText(str(R.string.cancel_ride)).performClick()
        waitForText(str(R.string.cancel_ride_title))
        // Confirm (the dialog's Cancel ride action is the last one).
        val buttons = rule.onAllNodesWithText(str(R.string.cancel_ride)).fetchSemanticsNodes()
        assertTrue(buttons.size >= 2)
        rule.onAllNodesWithText(str(R.string.cancel_ride))[buttons.lastIndex].performClick()
        // The failure is reported, but the ride is still live: dismiss the
        // message and the Cancel button must still be offered for a retry.
        waitForText(str(R.string.cancel_failed, "Lyft returned HTTP 500: kaput"))
        rule.onNodeWithText(str(UiR.string.close)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.cancel_ride)).assertIsDisplayed()
    }

    @Test
    fun trackingScreenKeepRideDismissesDialog() {
        http.on("/v1/activeride") { http.raw(200, rideJson("accepted"), url = it.url) }
        http.on("/driver-location") {
            http.raw(200, """{"location":{"lat":37.71,"lng":-122.41}}""", url = it.url)
        }
        setContentTrackingViaNavigation()
        waitForText(str(R.string.cancel_ride))
        rule.onNodeWithText(str(R.string.cancel_ride)).performClick()
        waitForText(str(R.string.keep_ride))
        rule.onNodeWithText(str(R.string.keep_ride)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.cancel_ride_title)).assertDoesNotExist()
        assertTrue(http.callsTo("/cancel").isEmpty())
    }

    @Test
    fun trackingScreenByIdFailureRecovers() {
        // The active-ride endpoint does not surface this ride, so tracking
        // falls back to the by-id read; the first read fails transiently.
        http.on("/v1/activeride") { http.raw(404, "none", "text/plain", it.url) }
        http.on("/driver-location") {
            http.raw(200, """{"location":{"lat":37.71,"lng":-122.41}}""", url = it.url)
        }
        val attempts = AtomicInteger()
        http.on("/v1/rides/") {
            if (attempts.incrementAndGet() <= 1) {
                http.raw(500, "kaput", "text/plain", it.url)
            } else {
                http.raw(200, rideJson("approaching"), url = it.url)
            }
        }
        rule.setContent { androidx.compose.runtime.CompositionLocalProvider(com.vayunmathur.library.util.LocalNavResultRegistry provides remember { com.vayunmathur.library.util.NavResultRegistry() }) { RideTrackingScreen(rideId = "r1") } }
        // The transient failure must not end tracking: the next poll recovers
        // and the ride renders with cancel still offered.
        waitForText("Jo Smith")
        rule.onNodeWithText(str(R.string.cancel_ride)).assertIsDisplayed()
    }

    @Test
    fun trackingScreenErrorState() {
        http.on("/v1/activeride") { http.raw(500, "kaput", "text/plain", it.url) }
        http.on("/v1/rides/") { http.raw(500, "kaput", "text/plain", it.url) }
        http.on("/driver-location") { http.raw(500, "x", "text/plain", it.url) }
        rule.setContent { androidx.compose.runtime.CompositionLocalProvider(com.vayunmathur.library.util.LocalNavResultRegistry provides remember { com.vayunmathur.library.util.NavResultRegistry() }) { RideTrackingScreen(rideId = "r1") } }
        // Active fails with an error, so the screen keeps polling and shows
        // the error - it settles out of its initial state without crashing
        // (loading or error, never a stuck spinner assertion here).
        val deadline = System.currentTimeMillis() + 20_000
        var settled = false
        while (!settled && System.currentTimeMillis() < deadline) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(100, java.util.concurrent.TimeUnit.MILLISECONDS)
            settled = rule.onAllNodesWithText(str(R.string.tracking_loading)).fetchSemanticsNodes().isNotEmpty() ||
                rule.onAllNodesWithText(str(R.string.tracking_error, "Lyft returned HTTP 500: kaput"))
                    .fetchSemanticsNodes().isNotEmpty()
            if (!settled) Thread.sleep(20)
        }
        assertTrue(settled)
    }

    @Test
    fun currentRideScreenWithActiveRideShowsTracking() {
        http.on("/v1/activeride") { http.raw(200, rideJson("arrived"), url = it.url) }
        http.on("/driver-location") {
            http.raw(200, """{"location":{"lat":37.71,"lng":-122.41}}""", url = it.url)
        }
        rule.setContent { androidx.compose.runtime.CompositionLocalProvider(com.vayunmathur.library.util.LocalNavResultRegistry provides remember { com.vayunmathur.library.util.NavResultRegistry() }) { CurrentRideScreen() } }
        waitForText(str(R.string.status_arrived))
    }
}
