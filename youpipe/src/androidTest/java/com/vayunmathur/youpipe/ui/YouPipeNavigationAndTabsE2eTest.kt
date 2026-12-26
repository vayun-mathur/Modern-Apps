package com.vayunmathur.youpipe.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.youpipe.data.CachedRelatedVideo
import com.vayunmathur.youpipe.data.DownloadedVideo
import com.vayunmathur.youpipe.data.HistoryVideo
import com.vayunmathur.youpipe.data.Playlist
import com.vayunmathur.youpipe.data.PlaylistItem
import com.vayunmathur.youpipe.data.Subscription
import com.vayunmathur.youpipe.data.SubscriptionCategory
import com.vayunmathur.youpipe.data.SubscriptionVideo
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Instant

/**
 * End-to-end coverage for all 5 bottom-bar tabs (Home, Subscriptions, History,
 * Saved, Settings) in both empty and seeded/populated states, plus the Home
 * search flow (enter query, clear query, collapse back to Home).
 */
@RunWith(AndroidJUnit4::class)
class YouPipeNavigationAndTabsE2eTest {
    @Test
    fun bottomBarTabs_emptyStates_allFiveTabsRenderCleanly() {
        YouPipeE2eHarness.resetDataStorePrefs()
        YouPipeE2eHarness.clearAllLocalData()
        YouPipeE2eHarness.setLocalOnlyRecommendations()
        try {
            val device = YouPipeE2eHarness.launch()

            // 1. Home tab (empty local recommendations)
            YouPipeE2eHarness.waitText(device, "Search")
            YouPipeE2eHarness.waitText(device, "Watch videos to get recommendations")

            // 2. Subscriptions tab (empty channels + empty All Subscriptions feed)
            YouPipeE2eHarness.clickTab(device, YouPipeE2eHarness.SUBSCRIPTIONS_TAB)
            YouPipeE2eHarness.waitText(device, "Groups:")
            YouPipeE2eHarness.waitText(device, "All Subscriptions")
            YouPipeE2eHarness.waitText(device, "Channels:")
            YouPipeE2eHarness.waitText(device, "No subscriptions yet")
            YouPipeE2eHarness.clickText(device, "All Subscriptions")
            YouPipeE2eHarness.waitText(device, "No videos yet")
            device.pressBack()
            YouPipeE2eHarness.waitText(device, "All Subscriptions")

            // 3. History tab (empty watch history)
            YouPipeE2eHarness.clickTab(device, YouPipeE2eHarness.HISTORY_TAB)
            YouPipeE2eHarness.waitText(device, "No watch history yet")

            // 4. Saved tab (Downloads + mandatory Watch later, both 0 videos)
            YouPipeE2eHarness.clickTab(device, YouPipeE2eHarness.SAVED_TAB)
            YouPipeE2eHarness.waitText(device, "Downloads")
            YouPipeE2eHarness.waitText(device, "Watch later")
            YouPipeE2eHarness.waitText(device, "0 videos")

            // 5. Settings tab (all 4 hub sections)
            YouPipeE2eHarness.clickTab(device, YouPipeE2eHarness.SETTINGS_TAB)
            YouPipeE2eHarness.waitText(device, "General & Content")
            YouPipeE2eHarness.waitText(device, "Sponsor skip & clickbait")
            YouPipeE2eHarness.waitText(device, "Recommendations")
            YouPipeE2eHarness.waitText(device, "Data & Backup")

            // Return to Home tab
            YouPipeE2eHarness.clickTab(device, YouPipeE2eHarness.HOME_TAB)
            YouPipeE2eHarness.waitText(device, "Watch videos to get recommendations")
            YouPipeE2eHarness.assertStillInApp(device)
        } finally {
            YouPipeE2eHarness.clearAllLocalData()
            YouPipeE2eHarness.resetDataStorePrefs()
        }
    }

    @Test
    fun bottomBarTabs_populatedStates_renderSeededContentAcrossAllTabs() {
        YouPipeE2eHarness.resetDataStorePrefs()
        YouPipeE2eHarness.clearAllLocalData()
        YouPipeE2eHarness.setLocalOnlyRecommendations()
        val fixedInstant = Instant.fromEpochMilliseconds(YouPipeE2eHarness.FIXED_TS_MS)
        val repo = YouPipeE2eHarness.repository
        runBlocking {
            val subId =
                repo.subscriptionStore.upsertSubscription(
                    Subscription(name = SEEDED_CHANNEL, channelID = "UCe2eScience", avatarURL = ""),
                )
            repo.categoryStore.upsertSubscriptionCategories(
                listOf(SubscriptionCategory(subId, SEEDED_CATEGORY)),
            )
            repo.subscriptionStore.upsertSubscriptionVideos(
                listOf(
                    SubscriptionVideo(
                        id = 101_001L,
                        name = SEEDED_SUB_VIDEO,
                        duration = 320L,
                        views = 4_500L,
                        uploadDate = fixedInstant,
                        thumbnailURL = "",
                        author = SEEDED_CHANNEL,
                        channelID = subId,
                    ),
                ),
            )
            val historyInfo =
                YouPipeE2eHarness.fixedVideo(
                    id = 101_002L,
                    title = SEEDED_HISTORY_VIDEO,
                    author = SEEDED_CHANNEL,
                )
            repo.historyStore.upsertHistoryVideo(
                HistoryVideo(
                    id = historyInfo.videoID,
                    progress = 45_000L,
                    videoItem = historyInfo,
                    timestamp = fixedInstant,
                ),
            )
            val relatedInfo =
                YouPipeE2eHarness.fixedVideo(
                    id = 101_003L,
                    title = SEEDED_HOME_VIDEO,
                    author = SEEDED_CHANNEL,
                )
            repo.recommendationStore.upsertCachedRelatedVideos(
                listOf(
                    CachedRelatedVideo(
                        sourceVideoID = historyInfo.videoID,
                        videoItem = relatedInfo,
                        cachedAt = fixedInstant,
                    ),
                ),
            )
            val offlineInfo =
                YouPipeE2eHarness.fixedVideo(
                    id = 101_004L,
                    title = SEEDED_DOWNLOAD_VIDEO,
                    author = SEEDED_CHANNEL,
                )
            repo.historyStore.upsertDownloadedVideo(
                DownloadedVideo(
                    id = offlineInfo.videoID,
                    videoItem = offlineInfo,
                    filePath = "/data/local/tmp/e2e_101004.mp4",
                    timestamp = fixedInstant,
                ),
            )
            val playlistId =
                repo.playlistStore.upsertPlaylist(
                    Playlist(name = SEEDED_PLAYLIST, position = 10.0, mandatory = false),
                )
            val savedSong =
                YouPipeE2eHarness.fixedVideo(
                    id = 101_005L,
                    title = SEEDED_PLAYLIST_VIDEO,
                    author = SEEDED_CHANNEL,
                )
            repo.playlistStore.upsertPlaylistItem(
                PlaylistItem(
                    playlistId = playlistId,
                    videoItem = savedSong,
                    position = 1.0,
                    timestamp = fixedInstant,
                ),
            )
        }
        try {
            val device = YouPipeE2eHarness.launch()

            // 1. Home tab renders seeded local recommendation candidates
            YouPipeE2eHarness.waitAny(device, SEEDED_HOME_VIDEO, SEEDED_SUB_VIDEO)

            // 2. Subscriptions tab renders seeded category + channel and opens category feed
            YouPipeE2eHarness.clickTab(device, YouPipeE2eHarness.SUBSCRIPTIONS_TAB)
            YouPipeE2eHarness.waitText(device, SEEDED_CATEGORY)
            YouPipeE2eHarness.waitText(device, SEEDED_CHANNEL)
            assertNull(
                "empty subscriptions message should not show when subscriptions exist",
                device.findObject(By.text("No subscriptions yet")),
            )
            YouPipeE2eHarness.clickText(device, SEEDED_CATEGORY)
            YouPipeE2eHarness.waitText(device, SEEDED_SUB_VIDEO)
            device.pressBack()
            YouPipeE2eHarness.waitText(device, "All Subscriptions")
            YouPipeE2eHarness.clickText(device, "All Subscriptions")
            YouPipeE2eHarness.waitText(device, SEEDED_SUB_VIDEO)
            device.pressBack()
            YouPipeE2eHarness.waitText(device, SEEDED_CHANNEL)

            // 3. History tab renders seeded watched video
            YouPipeE2eHarness.clickTab(device, YouPipeE2eHarness.HISTORY_TAB)
            YouPipeE2eHarness.waitText(device, SEEDED_HISTORY_VIDEO)
            assertNull(
                "empty history message should not show when history exists",
                device.findObject(By.text("No watch history yet")),
            )

            // 4. Saved tab renders Downloads (1 video) and custom playlist (1 video)
            YouPipeE2eHarness.clickTab(device, YouPipeE2eHarness.SAVED_TAB)
            YouPipeE2eHarness.waitText(device, "Downloads")
            YouPipeE2eHarness.waitText(device, SEEDED_PLAYLIST)
            YouPipeE2eHarness.waitText(device, "1 video")
            YouPipeE2eHarness.clickText(device, "Downloads")
            YouPipeE2eHarness.waitText(device, SEEDED_DOWNLOAD_VIDEO)
            device.pressBack()
            YouPipeE2eHarness.waitText(device, SEEDED_PLAYLIST)
            YouPipeE2eHarness.clickText(device, SEEDED_PLAYLIST)
            YouPipeE2eHarness.waitText(device, SEEDED_PLAYLIST_VIDEO)
            device.pressBack()
            YouPipeE2eHarness.waitText(device, "Downloads")

            // 5. Settings tab renders hub rows
            YouPipeE2eHarness.clickTab(device, YouPipeE2eHarness.SETTINGS_TAB)
            YouPipeE2eHarness.waitText(device, "General & Content")
            YouPipeE2eHarness.assertStillInApp(device)
        } finally {
            YouPipeE2eHarness.clearAllLocalData()
            YouPipeE2eHarness.resetDataStorePrefs()
        }
    }

    @Test
    fun searchFlow_enterQuery_clearQuery_andCollapseToHome() {
        YouPipeE2eHarness.resetDataStorePrefs()
        YouPipeE2eHarness.clearAllLocalData()
        YouPipeE2eHarness.setLocalOnlyRecommendations()
        try {
            val device = YouPipeE2eHarness.launch()
            // Wait until Route.Loading resolves to SearchScreen so the real SearchBar is active.
            YouPipeE2eHarness.waitText(device, "Watch videos to get recommendations")

            // Expand search bar and enter a query.
            val searchField =
                device.wait(
                    Until.findObject(By.clazz(YouPipeE2eHarness.EDIT_TEXT_CLASS)),
                    YouPipeE2eHarness.TIMEOUT_MS,
                )
            assertNotNull("search input missing on Home", searchField)
            searchField!!.click()
            Thread.sleep(500)

            val expandedField =
                device.wait(
                    Until.findObject(By.clazz(YouPipeE2eHarness.EDIT_TEXT_CLASS)),
                    YouPipeE2eHarness.TIMEOUT_MS,
                )
            assertNotNull("expanded search input missing", expandedField)
            expandedField!!.setText(SEARCH_QUERY)
            YouPipeE2eHarness.waitTextContains(device, SEARCH_QUERY)

            // Clear the query and verify placeholder returns.
            val activeField =
                device.wait(
                    Until.findObject(By.clazz(YouPipeE2eHarness.EDIT_TEXT_CLASS)),
                    YouPipeE2eHarness.SHORT_MS,
                )
            assertNotNull("search input lost before clear", activeField)
            activeField!!.clear()
            if (device.findObject(By.textContains(SEARCH_QUERY)) != null) {
                activeField.setText("")
            }
            YouPipeE2eHarness.waitGone(device, SEARCH_QUERY)
            YouPipeE2eHarness.waitText(device, "Search")

            // Collapse expanded search overlay (dismissing IME first if open) back to Home.
            repeat(3) {
                if (device.findObject(By.text("Watch videos to get recommendations")) != null &&
                    device.findObject(By.text(YouPipeE2eHarness.SUBSCRIPTIONS_TAB)) != null
                ) {
                    return@repeat
                }
                device.pressBack()
                Thread.sleep(500)
            }
            YouPipeE2eHarness.waitText(device, "Watch videos to get recommendations")
            YouPipeE2eHarness.waitText(device, YouPipeE2eHarness.SUBSCRIPTIONS_TAB)
            YouPipeE2eHarness.assertStillInApp(device)
        } finally {
            YouPipeE2eHarness.clearAllLocalData()
            YouPipeE2eHarness.resetDataStorePrefs()
        }
    }

    private companion object {
        const val SEEDED_CHANNEL = "E2E Science Channel"
        const val SEEDED_CATEGORY = "Science"
        const val SEEDED_SUB_VIDEO = "E2E Sub Upload"
        const val SEEDED_HISTORY_VIDEO = "E2E Watched Clip"
        const val SEEDED_HOME_VIDEO = "E2E Recommended Clip"
        const val SEEDED_DOWNLOAD_VIDEO = "E2E Offline Clip"
        const val SEEDED_PLAYLIST = "E2E Favorites"
        const val SEEDED_PLAYLIST_VIDEO = "E2E Saved Song"
        const val SEARCH_QUERY = "kotlin compose"
    }
}
