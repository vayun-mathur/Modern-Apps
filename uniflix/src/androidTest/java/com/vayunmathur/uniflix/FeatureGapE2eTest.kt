package com.vayunmathur.uniflix

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.uniflix.data.UniflixRepository
import com.vayunmathur.uniflix.data.watchKey
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.HISTORY_TAB
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.MOVIES_TAB
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.MOVIE_ORBITAL_ID
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.MOVIE_ORBITAL_TITLE
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.MOVIE_REC_TITLE
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.MOVIE_RESUME_TITLE
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.SERIES_TAB
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.TV_STARLIGHT_TITLE
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.clearTransport
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.clickCenter
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.clickText
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.clickTextContains
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.fillFirstField
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.installCatalogAndAddonTransport
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.installOfflineTransport
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.launchApp
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.packageName
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.resetState
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.scrollToButtonByText
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.scrollToText
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.scrollToTextContains
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.scrollUpToText
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.seedBrowseMoviesDiskCache
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.seedBrowseTvDiskCache
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.seedContinueWatching
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.targetContext
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.waitText
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.waitTextContains
import com.vayunmathur.uniflix.ui.UniflixE2eHarness.waitUntil
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Detail, zero-addon playback/Detail state, TV season switching, error/retry,
 * and History resume zero-addon E2E tests.
 *
 * Uses deterministic disk-cache/Room seeds plus the module's `uniflixTransport`
 * test seam so every Detail and Watch state runs offline on headless
 * `Medium_Phone` without any live network dependency.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    @Before
    fun setUp() {
        resetState()
    }

    @After
    fun tearDown() {
        clearTransport()
    }

    @Test
    fun zeroAddonDetail_moviePlayWatchlistNotesAndOpenAddonManager() {
        seedBrowseMoviesDiskCache()
        installCatalogAndAddonTransport()
        val device = launchApp()

        // Open Movie Detail from Movies browse grid.
        clickText(device, MOVIES_TAB)
        clickTextContains(device, MOVIE_ORBITAL_TITLE)
        waitText(device, MOVIE_ORBITAL_TITLE)
        waitText(device, "Year: 2024")
        waitText(device, "Runtime: 118 min")

        // Watchlist toggle persists to Room and flips button text both ways.
        val repo = UniflixRepository.get(targetContext())
        val key = watchKey(MOVIE_ORBITAL_ID, "movie")
        scrollToText(device, ADD_TO_WATCHLIST)
        clickText(device, ADD_TO_WATCHLIST)
        waitText(device, REMOVE_FROM_WATCHLIST)
        waitUntil(message = "watchlist entry never persisted") {
            runBlocking { repo.isWatchlisted(key) }
        }
        clickText(device, REMOVE_FROM_WATCHLIST)
        waitText(device, ADD_TO_WATCHLIST)
        waitUntil(message = "watchlist entry was not removed") {
            runBlocking { !repo.isWatchlisted(key) }
        }

        // Zero-addon Play -> WatchNoAddonsPanel -> Back -> DetailStatusBanners.
        clickCenter(device, scrollToText(device, PLAY_BUTTON))
        waitText(device, WATCH_NO_ADDONS_TITLE)
        waitText(device, WATCH_NO_ADDONS_BODY)
        waitText(device, OPEN_ADDON_MANAGER)
        clickText(device, BACK_BUTTON)

        // Back on Detail: DetailStatusBanners shows zero-addon card + manager CTA.
        waitText(device, MOVIE_ORBITAL_TITLE)
        scrollToText(device, NO_ADDONS_YET)
        scrollToText(device, OPEN_ADDON_MANAGER)

        // Recommendations row + local title notes section below.
        scrollToText(device, MORE_LIKE_THIS)
        scrollToTextContains(device, MOVIE_REC_TITLE)
        scrollToText(device, NOTES_HEADING)
        val disabledSave = scrollToButtonByText(device, SAVE_NOTE)
        assertFalse("Save note must be disabled while note draft is blank", disabledSave.isEnabled)
        fillFirstField(device, NOTE_BODY)
        val enabledSave = scrollToButtonByText(device, SAVE_NOTE)
        assertTrue("Save note must be enabled for a non-blank note", enabledSave.isEnabled)
        clickCenter(device, enabledSave)
        scrollToText(device, NOTE_BODY)
        waitUntil(message = "note never persisted to Room") {
            runBlocking { repo.notesFor(MOVIE_ORBITAL_ID, "movie").first().any { it.body == NOTE_BODY } }
        }

        // Open addon manager directly from Detail's zero-addon banner.
        clickCenter(device, scrollUpToText(device, OPEN_ADDON_MANAGER))
        waitText(device, ADDONS_TITLE)
        waitText(device, NO_ADDONS_YET)

        // Back to Detail, tap Play, and open addon manager from WatchNoAddonsPanel.
        device.pressBack()
        waitText(device, MOVIE_ORBITAL_TITLE)
        clickCenter(device, scrollUpToText(device, PLAY_BUTTON))
        waitText(device, WATCH_NO_ADDONS_TITLE)
        clickText(device, OPEN_ADDON_MANAGER)
        waitText(device, ADDONS_TITLE)
        waitText(device, NO_ADDONS_YET)
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun detail_tvSeasonSelectionAndOfflineErrorRetry() {
        seedBrowseTvDiskCache()
        installOfflineTransport()
        val device = launchApp()

        // Offline detail fetch fails honestly with ErrorState + Retry.
        clickText(device, SERIES_TAB)
        clickTextContains(device, TV_STARLIGHT_TITLE)
        waitText(device, DETAIL_FAILED)
        waitText(device, RETRY_BUTTON)

        // Switch to deterministic catalog transport and Retry -> TV detail loads.
        installCatalogAndAddonTransport()
        clickText(device, RETRY_BUTTON)
        waitText(device, TV_STARLIGHT_TITLE)
        scrollToText(device, SEASON_1_LABEL)
        scrollToTextContains(device, "E1 · Pilot")
        scrollToTextContains(device, "E2 · Orbit")

        // Switch to Season 0 (Specials) via SeasonDropdown -> Specials episode loads.
        clickCenter(device, scrollUpToText(device, SEASON_1_LABEL))
        clickText(device, SPECIALS_LABEL)
        scrollToTextContains(device, "E1 · Making Of")
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun history_seededContinueWatching_opensWatchZeroAddonPanelAndReturns() {
        seedContinueWatching(title = MOVIE_RESUME_TITLE)
        installOfflineTransport()
        val device = launchApp()

        clickText(device, HISTORY_TAB)
        waitText(device, CONTINUE_WATCHING_TITLE)
        clickTextContains(device, MOVIE_RESUME_TITLE)

        // Zero addons installed -> WatchScreen shows WatchNoAddonsPanel.
        waitText(device, WATCH_NO_ADDONS_TITLE)
        waitText(device, WATCH_NO_ADDONS_BODY)
        waitText(device, OPEN_ADDON_MANAGER)
        clickText(device, BACK_BUTTON)

        waitText(device, CONTINUE_WATCHING_TITLE)
        waitTextContains(device, MOVIE_RESUME_TITLE)
        assertEquals(packageName(), device.currentPackageName)
    }

    private companion object {
        const val ADD_TO_WATCHLIST = "Add to watchlist"
        const val REMOVE_FROM_WATCHLIST = "Remove from watchlist"
        const val PLAY_BUTTON = "Play"
        const val BACK_BUTTON = "Back"
        const val RETRY_BUTTON = "Retry"
        const val WATCH_NO_ADDONS_TITLE = "No stream addons installed"
        const val WATCH_NO_ADDONS_BODY = "Add one to watch this title."
        const val NO_ADDONS_YET = "No stream addons installed."
        const val OPEN_ADDON_MANAGER = "Open addon manager"
        const val ADDONS_TITLE = "Stream addons"
        const val MORE_LIKE_THIS = "More like this"
        const val NOTES_HEADING = "Notes"
        const val SAVE_NOTE = "Save note"
        const val NOTE_BODY = "Stunning soundtrack"
        const val DETAIL_FAILED = "Detail failed to load"
        const val SEASON_1_LABEL = "Season 1 · 2 episodes"
        const val SPECIALS_LABEL = "Specials · 1 episodes"
        const val CONTINUE_WATCHING_TITLE = "Continue watching"
    }
}
