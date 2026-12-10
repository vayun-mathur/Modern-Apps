package com.vayunmathur.travel.ui

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.travel.Navigation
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
    fun navigationHoldsLoadingUntilAllRoomFlowsEmitEvenWhenEmpty() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val repo = GatedTravelRepository(app)
        val vm = TravelViewModel(app, repo)

        rule.setTravelContent { Navigation(vm) }
        rule.waitForIdle()

        assertFalse(vm.hasLoaded.value)
        rule.onNodeWithText("Travel").assertIsDisplayed()
        rule.onNodeWithText("Flights").assertIsDisplayed().assertIsSelected()
        rule.onNodeWithText("Search flights").assertDoesNotExist()

        repo.recents.tryEmit(emptyList())
        repo.trips.tryEmit(emptyList())
        repo.flyers.tryEmit(emptyList())
        rule.waitForIdle()
        assertFalse(vm.hasLoaded.value)

        repo.customers.tryEmit(emptyList())
        rule.waitUntil(timeoutMillis = 5_000) { vm.hasLoaded.value }
        rule.waitForIdle()

        assertTrue(vm.hasLoaded.value)
        rule.onNodeWithText("Search flights").assertIsDisplayed()
    }
}
