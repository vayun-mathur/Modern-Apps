package com.vayunmathur.taxi.ui

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.map.CameraPosition
import com.vayunmathur.library.map.CameraState
import com.vayunmathur.library.map.GeoPoint
import com.vayunmathur.taxi.Navigation
import com.vayunmathur.taxi.R
import com.vayunmathur.taxi.Route
import com.vayunmathur.taxi.data.BookingTrip
import com.vayunmathur.taxi.data.LatLng
import com.vayunmathur.taxi.data.Place
import com.vayunmathur.taxi.data.lyft.FakeTokenSealer
import com.vayunmathur.taxi.data.lyft.LyftTokenStore
import com.vayunmathur.taxi.data.uber.UberSession
import com.vayunmathur.taxi.platform.TaxiViewModel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class TaxiLoadingTest {

    @get:Rule
    val rule = createComposeRule()

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private fun str(id: Int, vararg args: Any): String = app.getString(id, *args)

    @BeforeTest
    fun setUp() {
        LyftTokenStore.sealerForTest = FakeTokenSealer()
        runBlocking {
            LyftTokenStore(app).clear()
            UberSession(app).clear()
        }
    }

    @AfterTest
    fun tearDown() {
        runBlocking {
            LyftTokenStore(app).clear()
            UberSession(app).clear()
        }
        LyftTokenStore.sealerForTest = null
    }

    private fun waitForCondition(timeoutMs: Long = 10_000, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(50, TimeUnit.MILLISECONDS)
            runCatching { rule.mainClock.advanceTimeBy(200) }
            if (predicate()) return
            Thread.sleep(20)
        }
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(50, TimeUnit.MILLISECONDS)
        assertTrue(predicate())
    }

    @Test
    fun routeLoadingRoundTripsSerialization() {
        val json = Json.encodeToString(Route.serializer(), Route.Loading)
        val decoded = Json.decodeFromString(Route.serializer(), json)
        assertEquals(Route.Loading, decoded)
    }

    @Test
    fun viewModelHasLoadedFlipsTrueEvenWhenSignedOut() {
        val vm = TaxiViewModel(app)
        waitForCondition { vm.hasLoaded.value }
        assertTrue(vm.hasLoaded.value)
        assertFalse(vm.lyftSignedIn.value)
        assertFalse(vm.uberSignedIn.value)
    }

    @Test
    fun loadingScreenShowsRideChromeAndOmitsEmptyPrompts() {
        rule.setContent {
            TaxiLoadingScreen(
                camera = CameraState(CameraPosition(GeoPoint(-122.4194, 37.7749), 12.0)),
            )
        }
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.nav_ride)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.enter_destination)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.payment_sign_in)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.payment_methods_none)).assertDoesNotExist()
    }

    @Test
    fun navigationResolvesLoadingToRideAndPreservesBookingTrip() {
        val trip = BookingTrip(
            pickup = Place("Ferry Building", "1 Ferry Bldg", LatLng(37.7955, -122.3937)),
            destination = Place("SFO", "SFO", LatLng(37.6213, -122.3790)),
        )
        val vm = TaxiViewModel(app)
        rule.setContent {
            Navigation(
                trackRideId = remember { mutableStateOf(null) },
                bookingTrip = remember { mutableStateOf(trip) },
                viewModel = vm,
            )
        }
        waitForCondition {
            rule.onAllNodesWithText("Ferry Building").fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(vm.hasLoaded.value)
        rule.onNodeWithText("Ferry Building").assertIsDisplayed()
        rule.onNodeWithText("SFO").assertIsDisplayed()
    }
}
