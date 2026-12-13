package com.vayunmathur.travel.ui

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.util.rememberNavBackStack
import com.vayunmathur.travel.Navigation
import com.vayunmathur.travel.Route
import com.vayunmathur.travel.data.BookedTrip
import com.vayunmathur.travel.data.Customer
import com.vayunmathur.travel.data.FrequentFlyer
import com.vayunmathur.travel.data.RecentSearch
import com.vayunmathur.travel.data.TravelRepository
import com.vayunmathur.travel.platform.TravelViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class TravelLoadingScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private class GatedTravelRepository(ctx: Context) : TravelRepository(ctx) {
        val recents = MutableSharedFlow<List<RecentSearch>>(replay = 1)
        val trips = MutableSharedFlow<List<BookedTrip>>(replay = 1)
        val flyers = MutableSharedFlow<List<FrequentFlyer>>(replay = 1)
        val customers = MutableSharedFlow<List<Customer>>(replay = 1)

        override fun observeRecent(limit: Int): Flow<List<RecentSearch>> = recents
        override fun observeBookedTrips(): Flow<List<BookedTrip>> = trips
        override fun observeFrequentFlyers(): Flow<List<FrequentFlyer>> = flyers
        override fun observeCustomers(): Flow<List<Customer>> = customers
    }

    @Test
    fun loadingScreenShowsHomeChromeAndBottomTabsWithoutEmptyState() {
        var openedSettings = false
        rule.setContent {
            DynamicTheme {
                TravelLoadingScreen(onOpenSettings = { openedSettings = true })
            }
        }
        rule.onNodeWithText("Travel").assertIsDisplayed()
        rule.onNodeWithText("Flights").assertIsDisplayed().assertIsSelected()
        rule.onNodeWithText("Stays").assertIsDisplayed()
        rule.onNodeWithText("No booked trips", substring = true).assertDoesNotExist()
        rule.onNodeWithContentDescription("Settings").performClick()
        assertTrue(openedSettings)
    }

    @Test
    fun navigationResolvesLoadingOnceRecentSearchesEmitWithoutWaitingForSecondaryTables() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val repo = GatedTravelRepository(app)
        val vm = TravelViewModel(app, repo)

        rule.setTravelContent { Navigation(vm) }
        rule.waitForIdle()

        assertFalse(vm.hasLoaded.value)
        assertFalse(vm.hasLoadedTrips.value)
        assertFalse(vm.hasLoadedFrequentFlyers.value)
        assertFalse(vm.hasLoadedCustomers.value)
        rule.onNodeWithText("Travel").assertIsDisplayed()
        rule.onNodeWithText("Flights").assertIsDisplayed().assertIsSelected()
        rule.onNodeWithText("Search flights").assertDoesNotExist()

        repo.recents.tryEmit(emptyList())
        rule.waitUntil(timeoutMillis = 5_000) { vm.hasLoaded.value }
        rule.waitForIdle()

        assertTrue(vm.hasLoaded.value)
        assertFalse(vm.hasLoadedTrips.value)
        assertFalse(vm.hasLoadedFrequentFlyers.value)
        assertFalse(vm.hasLoadedCustomers.value)
        rule.onNodeWithText("Search flights").assertIsDisplayed()
    }

    @Test
    fun tripsPageGatesEmptyStateOnHasLoadedTrips() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val repo = GatedTravelRepository(app)
        val vm = TravelViewModel(app, repo)

        rule.setTravelContent {
            DynamicTheme {
                TripsPage(backStack = rememberNavBackStack<Route>(Route.Trips), viewModel = vm)
            }
        }
        rule.waitForIdle()

        assertFalse(vm.hasLoadedTrips.value)
        rule.onNodeWithText("No booked trips yet.").assertDoesNotExist()

        repo.trips.tryEmit(emptyList())
        rule.waitUntil(timeoutMillis = 5_000) { vm.hasLoadedTrips.value }
        rule.waitForIdle()

        assertTrue(vm.hasLoadedTrips.value)
        rule.onNodeWithText("No booked trips yet.").assertIsDisplayed()
    }

    @Test
    fun settingsPageGatesEmptyStatesOnPerStoreLoadedFlags() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val repo = GatedTravelRepository(app)
        val vm = TravelViewModel(app, repo)

        rule.setTravelContent {
            DynamicTheme {
                SettingsPage(backStack = rememberNavBackStack<Route>(Route.Settings), viewModel = vm)
            }
        }
        rule.waitForIdle()

        assertFalse(vm.hasLoadedFrequentFlyers.value)
        assertFalse(vm.hasLoadedCustomers.value)
        rule.onNodeWithText("No frequent flyer numbers yet.").assertDoesNotExist()
        rule.onNodeWithText("No profiles yet.").assertDoesNotExist()

        repo.flyers.tryEmit(emptyList())
        rule.waitUntil(timeoutMillis = 5_000) { vm.hasLoadedFrequentFlyers.value }
        rule.waitForIdle()

        assertTrue(vm.hasLoadedFrequentFlyers.value)
        assertFalse(vm.hasLoadedCustomers.value)
        rule.onNodeWithText("No frequent flyer numbers yet.").assertIsDisplayed()
        rule.onNodeWithText("No profiles yet.").assertDoesNotExist()

        repo.customers.tryEmit(emptyList())
        rule.waitUntil(timeoutMillis = 5_000) { vm.hasLoadedCustomers.value }
        rule.waitForIdle()

        assertTrue(vm.hasLoadedCustomers.value)
        rule.onNodeWithText("No profiles yet.").performScrollTo().assertIsDisplayed()
    }
}
