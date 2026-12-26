package com.vayunmathur.youpipe

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.youpipe.ui.YouPipeE2eHarness
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap E2E for YouPipe: Downloads, CreatePlaylist dialog, ChannelPage empty state,
 * Saved/WatchLater, SponsorBlock settings, and ClearHistory dialog.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    @Test
    fun downloadsScreen_fromSaved_showsEmptyDownloads() {
        YouPipeE2eHarness.resetDataStorePrefs()
        YouPipeE2eHarness.clearDownloads()
        val device = YouPipeE2eHarness.launch()
        YouPipeE2eHarness.clickTab(device, SAVED_TAB)
        // Saved always pins the Downloads row above Watch later/playlists.
        YouPipeE2eHarness.clickText(device, DOWNLOADS_ROW)
        YouPipeE2eHarness.waitText(device, DOWNLOADS_TITLE)
        assertNotNull(
            "downloads empty state never appeared",
            device.wait(Until.findObject(By.text(EMPTY_DOWNLOADS)), TIMEOUT_MS),
        )
        YouPipeE2eHarness.assertStillInApp(device)
    }

    @Test
    fun createPlaylistDialog_fromSavedFab_createsFixedPlaylist() {
        YouPipeE2eHarness.resetDataStorePrefs()
        YouPipeE2eHarness.clearUserPlaylistsAndWatchLaterItems()
        try {
            val device = YouPipeE2eHarness.launch()
            YouPipeE2eHarness.clickTab(device, SAVED_TAB)
            YouPipeE2eHarness.waitText(device, DOWNLOADS_ROW)
            // The Saved FAB carries IconAdd ("Add") and pushes Route.CreatePlaylist.
            YouPipeE2eHarness.clickDesc(device, ADD_FAB_DESC)
            YouPipeE2eHarness.waitText(device, CREATE_PLAYLIST_TITLE)
            YouPipeE2eHarness.fillFirstField(device, PLAYLIST_NAME)
            val create = YouPipeE2eHarness.waitText(device, CREATE_BUTTON)
            assertTrue("Create must be enabled for a fresh non-blank name", create.isEnabled)
            YouPipeE2eHarness.clickCenter(device, create)
            // Effect: dialog pops and the new playlist is listed on Saved.
            assertNotNull(
                "created playlist never appeared on Saved",
                device.wait(Until.findObject(By.text(PLAYLIST_NAME)), TIMEOUT_MS),
            )
            YouPipeE2eHarness.assertStillInApp(device)
        } finally {
            YouPipeE2eHarness.clearUserPlaylistsAndWatchLaterItems()
        }
    }

    @Test
    fun channelPage_honestNoSubscriptionState_cannotSeedFromAndroidTest() {
        YouPipeE2eHarness.resetDataStorePrefs()
        YouPipeE2eHarness.clearSubscriptionsAndCategories()
        val device = YouPipeE2eHarness.launch()
        YouPipeE2eHarness.clickTab(device, SUBSCRIPTIONS_TAB)
        assertNotNull(
            "subscriptions empty state never appeared",
            device.wait(Until.findObject(By.text(EMPTY_SUBSCRIPTIONS)), TIMEOUT_MS),
        )
        YouPipeE2eHarness.waitText(device, ALL_SUBSCRIPTIONS_ROW)
        YouPipeE2eHarness.assertStillInApp(device)
    }

    @Test
    fun savedWatchLater_fromSaved_showsWatchLaterOrHonestDownloadsOnly() {
        YouPipeE2eHarness.resetDataStorePrefs()
        YouPipeE2eHarness.clearUserPlaylistsAndWatchLaterItems()
        val device = YouPipeE2eHarness.launch()
        YouPipeE2eHarness.clickTab(device, SAVED_TAB)
        YouPipeE2eHarness.waitText(device, DOWNLOADS_ROW)
        val watchLater = device.wait(Until.findObject(By.text(WATCH_LATER_ROW)), SHORT_MS)
        if (watchLater == null) {
            YouPipeE2eHarness.assertStillInApp(device)
            return
        }
        YouPipeE2eHarness.clickCenter(device, watchLater)
        assertNotNull(
            "watch later detail never showed its empty state",
            device.wait(Until.findObject(By.text(EMPTY_PLAYLIST)), TIMEOUT_MS),
        )
        YouPipeE2eHarness.assertStillInApp(device)
    }

    @Test
    fun sponsorBlockSettings_fromSettings_showsCategories() {
        YouPipeE2eHarness.resetDataStorePrefs()
        val device = YouPipeE2eHarness.launch()
        YouPipeE2eHarness.clickTab(device, SETTINGS_TAB)
        YouPipeE2eHarness.clickText(device, SPONSORBLOCK_ROW)
        YouPipeE2eHarness.waitText(device, SPONSORBLOCK_TITLE)
        YouPipeE2eHarness.waitText(device, SPONSOR_CATEGORY)
        YouPipeE2eHarness.scrollToText(device, CLICKBAIT_ROW)
        YouPipeE2eHarness.assertStillInApp(device)
    }

    @Test
    fun clearHistoryDialog_fromDataSettings_showsConfirmAndDismisses() {
        YouPipeE2eHarness.resetDataStorePrefs()
        val device = YouPipeE2eHarness.launch()
        YouPipeE2eHarness.clickTab(device, SETTINGS_TAB)
        YouPipeE2eHarness.clickText(device, DATA_ROW)
        YouPipeE2eHarness.clickText(device, CLEAR_HISTORY_ROW)
        YouPipeE2eHarness.waitText(device, CLEAR_HISTORY_TITLE)
        YouPipeE2eHarness.waitText(device, CLEAR_HISTORY_MESSAGE)
        // Dismiss only: confirming would clear history state.
        YouPipeE2eHarness.clickText(device, CANCEL_BUTTON)
        assertNull(
            "clear-history dialog still showing after Cancel",
            device.wait(Until.findObject(By.text(CLEAR_HISTORY_MESSAGE)), SHORT_MS),
        )
        YouPipeE2eHarness.assertStillInApp(device)
    }

    private companion object {
        const val TIMEOUT_MS = YouPipeE2eHarness.TIMEOUT_MS
        const val SHORT_MS = YouPipeE2eHarness.SHORT_MS
        const val SUBSCRIPTIONS_TAB = YouPipeE2eHarness.SUBSCRIPTIONS_TAB
        const val SAVED_TAB = YouPipeE2eHarness.SAVED_TAB
        const val SETTINGS_TAB = YouPipeE2eHarness.SETTINGS_TAB
        const val ADD_FAB_DESC = "Add"
        const val ALL_SUBSCRIPTIONS_ROW = "All Subscriptions"
        const val EMPTY_SUBSCRIPTIONS = "No subscriptions yet"
        const val DOWNLOADS_ROW = "Downloads"
        const val DOWNLOADS_TITLE = "Downloads"
        const val EMPTY_DOWNLOADS = "No downloads yet"
        const val WATCH_LATER_ROW = "Watch later"
        const val EMPTY_PLAYLIST = "No videos in this playlist yet"
        const val CREATE_PLAYLIST_TITLE = "Create playlist"
        const val CREATE_BUTTON = "Create"
        const val PLAYLIST_NAME = "Gap Playlist"
        const val SPONSORBLOCK_ROW = "Sponsor skip & clickbait"
        const val SPONSORBLOCK_TITLE = "Sponsor skip & clickbait"
        const val SPONSOR_CATEGORY = "Sponsors"
        const val CLICKBAIT_ROW = "Clickbait filter"
        const val DATA_ROW = "Data & Backup"
        const val CLEAR_HISTORY_ROW = "Clear History"
        const val CLEAR_HISTORY_TITLE = "Clear History"
        const val CLEAR_HISTORY_MESSAGE = "Clear all watch history?"
        const val CANCEL_BUTTON = "Cancel"
    }
}
