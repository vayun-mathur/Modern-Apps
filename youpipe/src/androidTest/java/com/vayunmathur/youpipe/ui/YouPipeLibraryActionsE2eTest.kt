package com.vayunmathur.youpipe.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.youpipe.data.HistoryVideo
import com.vayunmathur.youpipe.data.Subscription
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Instant

/**
 * End-to-end user-action coverage for Saved / Playlists, Watch Later, Downloads,
 * History clear confirmation (Cancel & Confirm), and Subscription categories
 * create/edit dialogs.
 */
@RunWith(AndroidJUnit4::class)
class YouPipeLibraryActionsE2eTest {
    @Test
    fun savedPlaylists_createDialogCancelAndConfirm_openDetailAndDelete() {
        YouPipeE2eHarness.resetDataStorePrefs()
        YouPipeE2eHarness.clearUserPlaylistsAndWatchLaterItems()
        try {
            val device = YouPipeE2eHarness.launch()
            YouPipeE2eHarness.clickTab(device, YouPipeE2eHarness.SAVED_TAB)
            YouPipeE2eHarness.waitText(device, "Downloads")

            // 1. Open Create playlist dialog -> Create disabled while blank -> dismiss/cancel.
            YouPipeE2eHarness.clickDesc(device, "Add")
            YouPipeE2eHarness.waitText(device, "Create playlist")
            val disabledCreate = YouPipeE2eHarness.waitButton(device, "Create")
            assertFalse("Create must be disabled when playlist name is empty", disabledCreate.isEnabled)

            YouPipeE2eHarness.fillFirstField(device, CANCELLED_PLAYLIST)
            // Dismiss IME if shown, then dismiss the dialog (cancel).
            repeat(2) {
                if (device.findObject(By.text("Create playlist")) != null) {
                    device.pressBack()
                    Thread.sleep(400)
                }
            }
            YouPipeE2eHarness.waitGone(device, "Create playlist")
            assertNull(
                "cancelled playlist must not appear on Saved",
                device.findObject(By.text(CANCELLED_PLAYLIST)),
            )

            // 2. Reopen Create playlist dialog -> enter name -> Confirm.
            YouPipeE2eHarness.clickDesc(device, "Add")
            YouPipeE2eHarness.waitText(device, "Create playlist")
            YouPipeE2eHarness.fillFirstField(device, CONFIRMED_PLAYLIST)
            val enabledCreate = YouPipeE2eHarness.waitButton(device, "Create")
            assertTrue("Create must be enabled for a fresh non-blank name", enabledCreate.isEnabled)
            YouPipeE2eHarness.clickCenter(device, enabledCreate)

            YouPipeE2eHarness.waitGone(device, "Create playlist")
            YouPipeE2eHarness.waitText(device, CONFIRMED_PLAYLIST)

            // 3. Open playlist detail -> empty state -> delete playlist -> returns to Saved.
            YouPipeE2eHarness.clickText(device, CONFIRMED_PLAYLIST)
            YouPipeE2eHarness.waitText(device, CONFIRMED_PLAYLIST)
            YouPipeE2eHarness.waitText(device, "No videos in this playlist yet")
            YouPipeE2eHarness.clickDesc(device, "Delete")
            YouPipeE2eHarness.waitText(device, "Downloads")
            YouPipeE2eHarness.waitGone(device, CONFIRMED_PLAYLIST)
            YouPipeE2eHarness.assertStillInApp(device)
        } finally {
            YouPipeE2eHarness.clearUserPlaylistsAndWatchLaterItems()
        }
    }

    @Test
    fun savedWatchLater_andDownloads_emptyStates_andWatchLaterNotDeletable() {
        YouPipeE2eHarness.resetDataStorePrefs()
        YouPipeE2eHarness.clearDownloads()
        YouPipeE2eHarness.clearUserPlaylistsAndWatchLaterItems()
        val device = YouPipeE2eHarness.launch()
        YouPipeE2eHarness.clickTab(device, YouPipeE2eHarness.SAVED_TAB)
        YouPipeE2eHarness.waitText(device, "Downloads")

        // Watch Later detail: empty state and mandatory (no Delete button).
        YouPipeE2eHarness.clickText(device, "Watch later")
        YouPipeE2eHarness.waitText(device, "Watch later")
        YouPipeE2eHarness.waitText(device, "No videos in this playlist yet")
        assertNull(
            "mandatory Watch later playlist must not show a Delete action",
            device.findObject(By.desc("Delete")),
        )
        YouPipeE2eHarness.clickDesc(device, "Back")
        YouPipeE2eHarness.waitText(device, "Downloads")

        // Downloads screen: empty state.
        YouPipeE2eHarness.clickText(device, "Downloads")
        YouPipeE2eHarness.waitText(device, "Downloads")
        YouPipeE2eHarness.waitText(device, "No downloads yet")
        YouPipeE2eHarness.clickDesc(device, "Back")
        YouPipeE2eHarness.waitText(device, "Watch later")
        YouPipeE2eHarness.assertStillInApp(device)
    }

    @Test
    fun history_clearHistoryDialog_cancelKeepsHistory_confirmClearsHistory() {
        YouPipeE2eHarness.resetDataStorePrefs()
        val repo = YouPipeE2eHarness.repository
        runBlocking {
            repo.historyStore.clearAllHistory()
            val video = YouPipeE2eHarness.fixedVideo(id = 202_001L, title = CLEARABLE_HISTORY_VIDEO)
            repo.historyStore.upsertHistoryVideo(
                HistoryVideo(
                    id = video.videoID,
                    progress = 12_000L,
                    videoItem = video,
                    timestamp = Instant.fromEpochMilliseconds(YouPipeE2eHarness.FIXED_TS_MS),
                ),
            )
        }
        try {
            val device = YouPipeE2eHarness.launch()
            YouPipeE2eHarness.clickTab(device, YouPipeE2eHarness.HISTORY_TAB)
            YouPipeE2eHarness.waitText(device, CLEARABLE_HISTORY_VIDEO)

            // Open Clear History confirmation -> Cancel -> history remains intact.
            YouPipeE2eHarness.clickTab(device, YouPipeE2eHarness.SETTINGS_TAB)
            YouPipeE2eHarness.clickText(device, "Data & Backup")
            YouPipeE2eHarness.clickText(device, "Clear History")
            YouPipeE2eHarness.waitText(device, "Clear all watch history?")
            YouPipeE2eHarness.clickText(device, "Cancel")
            YouPipeE2eHarness.waitGone(device, "Clear all watch history?")

            YouPipeE2eHarness.clickDesc(device, "Back")
            YouPipeE2eHarness.clickTab(device, YouPipeE2eHarness.HISTORY_TAB)
            YouPipeE2eHarness.waitText(device, CLEARABLE_HISTORY_VIDEO)

            // Open Clear History confirmation -> Confirm ("Clear") -> history becomes empty.
            YouPipeE2eHarness.clickTab(device, YouPipeE2eHarness.SETTINGS_TAB)
            YouPipeE2eHarness.clickText(device, "Data & Backup")
            YouPipeE2eHarness.clickText(device, "Clear History")
            YouPipeE2eHarness.waitText(device, "Clear all watch history?")
            YouPipeE2eHarness.clickText(device, "Clear")
            YouPipeE2eHarness.waitGone(device, "Clear all watch history?")

            YouPipeE2eHarness.clickDesc(device, "Back")
            YouPipeE2eHarness.clickTab(device, YouPipeE2eHarness.HISTORY_TAB)
            YouPipeE2eHarness.waitText(device, "No watch history yet")
            assertNull(
                "cleared history video must no longer render",
                device.findObject(By.text(CLEARABLE_HISTORY_VIDEO)),
            )
            YouPipeE2eHarness.assertStillInApp(device)
        } finally {
            runBlocking { repo.historyStore.clearAllHistory() }
        }
    }

    @Test
    fun subscriptions_createAndEditCategoryDialog_andEmptyState() {
        YouPipeE2eHarness.resetDataStorePrefs()
        YouPipeE2eHarness.clearSubscriptionsAndCategories()
        val repo = YouPipeE2eHarness.repository
        try {
            // 1. Empty state check + dialog open when no subscriptions exist.
            val device = YouPipeE2eHarness.launch()
            YouPipeE2eHarness.clickTab(device, YouPipeE2eHarness.SUBSCRIPTIONS_TAB)
            YouPipeE2eHarness.waitText(device, "No subscriptions yet")
            YouPipeE2eHarness.clickDesc(device, "Add")
            YouPipeE2eHarness.waitText(device, "Create subscription category")
            YouPipeE2eHarness.waitText(device, "Select subscriptions:")
            val disabledBtn = YouPipeE2eHarness.waitButton(device, "Create")
            assertFalse("Create must be disabled without name and subscriptions", disabledBtn.isEnabled)
            device.pressBack()
            YouPipeE2eHarness.waitGone(device, "Create subscription category")

            // 2. Seed two channels, relaunch, create a category, then open edit dialog.
            runBlocking {
                repo.subscriptionStore.upsertSubscription(
                    Subscription(name = CHANNEL_ALPHA, channelID = "UCe2eAlpha", avatarURL = ""),
                )
                repo.subscriptionStore.upsertSubscription(
                    Subscription(name = CHANNEL_BETA, channelID = "UCe2eBeta", avatarURL = ""),
                )
            }
            val refreshed = YouPipeE2eHarness.launch()
            YouPipeE2eHarness.clickTab(refreshed, YouPipeE2eHarness.SUBSCRIPTIONS_TAB)
            YouPipeE2eHarness.waitText(refreshed, CHANNEL_ALPHA)
            YouPipeE2eHarness.waitText(refreshed, CHANNEL_BETA)

            YouPipeE2eHarness.clickDesc(refreshed, "Add")
            YouPipeE2eHarness.waitText(refreshed, "Create subscription category")
            YouPipeE2eHarness.fillFirstField(refreshed, CATEGORY_NAME)
            // Select the first subscription checkbox inside the dialog.
            val checkboxes = refreshed.wait(Until.findObjects(By.checkable(true)), YouPipeE2eHarness.TIMEOUT_MS)
            assertNotNull("no subscription checkboxes appeared", checkboxes)
            assertTrue("expected at least one subscription checkbox", checkboxes!!.isNotEmpty())
            YouPipeE2eHarness.clickCenter(refreshed, checkboxes.first())

            val createBtn = YouPipeE2eHarness.waitButton(refreshed, "Create")
            assertTrue("Create must be enabled with name + selected subscription", createBtn.isEnabled)
            YouPipeE2eHarness.clickCenter(refreshed, createBtn)

            YouPipeE2eHarness.waitGone(refreshed, "Create subscription category")
            YouPipeE2eHarness.waitText(refreshed, CATEGORY_NAME)

            // Open Edit category dialog via the category row's IconEdit ("Edit") button.
            YouPipeE2eHarness.clickDesc(refreshed, "Edit")
            YouPipeE2eHarness.waitText(refreshed, "Update subscription category")
            YouPipeE2eHarness.waitText(refreshed, "Update")
            refreshed.pressBack()
            YouPipeE2eHarness.waitGone(refreshed, "Update subscription category")
            YouPipeE2eHarness.assertStillInApp(refreshed)
        } finally {
            YouPipeE2eHarness.clearSubscriptionsAndCategories()
        }
    }

    private companion object {
        const val CANCELLED_PLAYLIST = "Cancelled List"
        const val CONFIRMED_PLAYLIST = "Study Queue"
        const val CLEARABLE_HISTORY_VIDEO = "E2E Clearable Video"
        const val CHANNEL_ALPHA = "Alpha Lab"
        const val CHANNEL_BETA = "Beta Studio"
        const val CATEGORY_NAME = "Tech Talks"
    }
}
