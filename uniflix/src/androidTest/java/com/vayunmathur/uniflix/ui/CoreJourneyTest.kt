package com.vayunmathur.uniflix.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.ADDONS_DESC
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.APP_NAME
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.HARBOR_ITEM
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.HISTORY_TAB
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.HOME_TAB
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.LISTS_TAB
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.MOVIES_TAB
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.MOVIE_RESUME_TITLE
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.ORBITAL_ITEM
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.SEARCH_DESC
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.SERIES_TAB
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.SOLAR_ITEM
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.STARLIGHT_ITEM
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.clearTransport
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.clickText
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.launchApp
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.packageName
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.resetState
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.scrollToText
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.scrollToTextContains
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.seedBrowseMoviesDiskCache
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.seedBrowseTvDiskCache
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.seedContinueWatching
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.seedHomeDiskCache
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.seedUserListWithItem
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.waitButtonByText
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.waitDesc
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.waitText
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.waitTextContains
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Core-journey E2E across all five sibling bottom-bar tabs (Home, Movies,
 * Series, Lists, History) in both their empty offline states and their
 * disk-cache / Room-seeded states.
 *
 * Sibling tabs switch via `BottomNavBar` (`backStack.reset(tab)`), so tests
 * navigate between tabs by tapping tab items rather than pressing Back.
 */
@RunWith(AndroidJUnit4::class)
class CoreJourneyTest {
    @Before
    fun setUp() {
        resetState()
    }

    @After
    fun tearDown() {
        clearTransport()
    }

    @Test
    fun bottomTabs_emptyOfflineStates_navigateAcrossAllFiveTabs() {
        val device = launchApp()

        // Home offline with empty disk cache surfaces per-row error headings.
        waitText(device, TRENDING_MOVIES)
        waitTextContains(device, "$TRENDING_MOVIES failed to load:")
        waitText(device, TRENDING_SERIES)
        scrollToText(device, TOP_RATED_MOVIES)
        scrollToText(device, TOP_RATED_SERIES)

        // Movies tab: empty discover grid.
        clickText(device, MOVIES_TAB)
        waitText(device, EMPTY_BROWSE)

        // Series tab: empty discover grid.
        clickText(device, SERIES_TAB)
        waitText(device, EMPTY_BROWSE)

        // Lists tab: empty state + disabled Add button while name draft is blank.
        clickText(device, LISTS_TAB)
        waitText(device, NO_LISTS)
        waitText(device, NEW_LIST_LABEL)
        val addBtn = waitButtonByText(device, ADD_BUTTON)
        assertFalse("Add must be disabled while list name is blank", addBtn.isEnabled)

        // History (Continue watching) tab: empty state.
        clickText(device, HISTORY_TAB)
        waitText(device, CONTINUE_WATCHING_TITLE)
        waitText(device, NOTHING_IN_PROGRESS)

        // Return to Home via bottom tab.
        clickText(device, HOME_TAB)
        waitText(device, APP_NAME)
        waitDesc(device, SEARCH_DESC)
        waitDesc(device, ADDONS_DESC)
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun bottomTabs_seededDiskCacheAndRoom_hydrateAllFiveTabs() {
        seedHomeDiskCache()
        seedBrowseMoviesDiskCache()
        seedBrowseTvDiskCache()
        seedUserListWithItem(listName = SEEDED_LIST_NAME, item = ORBITAL_ITEM)
        seedContinueWatching(title = MOVIE_RESUME_TITLE)

        // Offline transport stays active: cached rows hydrate immediately and
        // remain visible even though the background refresh fails offline.
        val device = launchApp()

        // Home tab: all four cached TMDB rows hydrate with their seeded titles.
        waitText(device, TRENDING_MOVIES)
        waitTextContains(device, ORBITAL_ITEM.title)
        waitText(device, TRENDING_SERIES)
        waitTextContains(device, STARLIGHT_ITEM.title)
        scrollToText(device, TOP_RATED_MOVIES)
        scrollToTextContains(device, SOLAR_ITEM.title)
        scrollToText(device, TOP_RATED_SERIES)
        scrollToTextContains(device, HARBOR_ITEM.title)

        // Movies tab: hydrated from browse movies disk cache.
        clickText(device, MOVIES_TAB)
        waitTextContains(device, ORBITAL_ITEM.title)
        waitTextContains(device, SOLAR_ITEM.title)
        assertNull("empty browse text must not show when cached movies exist", device.findObject(By.text(EMPTY_BROWSE)))

        // Series tab: hydrated from browse series disk cache.
        clickText(device, SERIES_TAB)
        waitTextContains(device, STARLIGHT_ITEM.title)
        waitTextContains(device, HARBOR_ITEM.title)
        assertNull("empty browse text must not show when cached series exist", device.findObject(By.text(EMPTY_BROWSE)))

        // Lists tab: hydrated from Room UserList + UserListItem.
        clickText(device, LISTS_TAB)
        waitText(device, SEEDED_LIST_NAME)
        waitText(device, ORBITAL_ITEM.title)
        assertNull("empty lists text must not show when a list exists", device.findObject(By.text(NO_LISTS)))

        // History tab: hydrated from Room ContinueWatchingEntry.
        clickText(device, HISTORY_TAB)
        waitText(device, CONTINUE_WATCHING_TITLE)
        waitTextContains(device, MOVIE_RESUME_TITLE)
        assertNull(
            "empty history text must not show when resume entries exist",
            device.findObject(By.text(NOTHING_IN_PROGRESS)),
        )
        assertEquals(packageName(), device.currentPackageName)
    }

    private companion object {
        const val TRENDING_MOVIES = "Trending movies"
        const val TRENDING_SERIES = "Trending series"
        const val TOP_RATED_MOVIES = "Top rated movies"
        const val TOP_RATED_SERIES = "Top rated series"
        const val EMPTY_BROWSE = "Nothing here yet."
        const val NO_LISTS = "No lists yet."
        const val NEW_LIST_LABEL = "New list"
        const val ADD_BUTTON = "Add"
        const val CONTINUE_WATCHING_TITLE = "Continue watching"
        const val NOTHING_IN_PROGRESS = "Nothing in progress yet."
        const val SEEDED_LIST_NAME = "Curated Picks"
    }
}
