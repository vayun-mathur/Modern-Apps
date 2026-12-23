package com.vayunmathur.youpipe.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.BackdropPage
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.MorphPage
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.SiblingPage
import com.vayunmathur.youpipe.Route
import com.vayunmathur.youpipe.platform.VideoDetailActions
import com.vayunmathur.youpipe.platform.VideoDetailUiState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Verifies YouPipe's `Route.VideoPage` backdrop navigation: live underlying screens stay composed
 * behind `VideoPage`, stacked `VideoPage(A) -> VideoPage(B)` never mounts two players at once,
 * dialogs above `VideoPage` render cleanly without mounting the mini-player, and drag-collapse
 * lands directly on the revealed underlying browse route.
 */
@RunWith(RobolectricTestRunner::class)
class VideoBackdropNavigationTest {

    @get:Rule
    val rule = createComposeRule()

    private fun detailState(videoID: Long) = VideoDetailUiState(
        loaded = true,
        title = "Video $videoID",
        byline = "Channel | 1K views | 1 day ago",
        description = "Description $videoID",
    )

    @Test
    fun homeToVideoPage_keepsHomeRenderedBehindVideoAndCollapsesCleanly() {
        val stack = NavBackStack<Route>(listOf(Route.Home, Route.VideoPage(101L)))
        lateinit var dragState: VideoSheetDragState
        var homeCompositions = 0
        var homeDisposals = 0

        rule.setContent {
            MaterialTheme {
                MainNavigation(backStack = stack) {
                    entry<Route.Home>(metadata = SiblingPage()) {
                        DisposableEffect(Unit) {
                            homeCompositions++
                            onDispose { homeDisposals++ }
                        }
                        Box(Modifier.fillMaxSize()) { Text("LIVE HOME FEED") }
                    }
                    entry<Route.VideoPage>(metadata = BackdropPage()) { route ->
                        dragState = rememberVideoSheetDragState { minimizeVideoPage(stack) }
                        VideoDetailScreen(
                            state = detailState(route.videoID),
                            actions = VideoDetailActions.Noop,
                            sheetDragState = dragState,
                            miniPlayerAuthor = "Channel",
                            miniPlayerIsPlaying = true,
                            landsOnBottomNav = landsOnBottomNavBar(stack, isExpandedWidth = false),
                            player = {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(16f / 9f)
                                        .background(Color.Black)
                                        .testTag("player-${route.videoID}"),
                                )
                            },
                        )
                    }
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("LIVE HOME FEED").assertIsDisplayed()
        rule.onNodeWithText("Video 101").assertIsDisplayed()
        assertEquals(1, homeCompositions)
        assertEquals(0, homeDisposals)

        // Drag halfway down: Home remains live underneath without recreating.
        rule.runOnIdle {
            dragState.onDragStart()
            dragState.onDragDelta(dragState.collapseDistancePx * 0.5f)
        }
        rule.waitForIdle()
        assertTrue(dragState.progress in 0.45f..0.55f)
        rule.onNodeWithText("LIVE HOME FEED").assertIsDisplayed()
        assertEquals(1, homeCompositions)
        assertEquals(0, homeDisposals)

        // Releasing past threshold completes collapse and pops VideoPage back to Home.
        rule.runOnIdle { dragState.onDragEnd(0f) }
        rule.waitForIdle()
        assertEquals(listOf<Route>(Route.Home), stack.backStack)
        rule.onNodeWithText("LIVE HOME FEED").assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithText("Video 101").fetchSemanticsNodes().size)
        assertEquals(1, homeCompositions)
        assertEquals(0, homeDisposals)
    }

    @Test
    fun channelPageToVideoPage_keepsChannelRenderedLiveBehindVideoPage() {
        val stack = NavBackStack<Route>(
            listOf(Route.Home, Route.ChannelPage("UC_TEST"), Route.VideoPage(202L)),
        )
        rule.setContent {
            MaterialTheme {
                MainNavigation(backStack = stack) {
                    entry<Route.Home>(metadata = SiblingPage()) { Text("LIVE HOME FEED") }
                    entry<Route.ChannelPage>(metadata = MorphPage()) { Text("LIVE CHANNEL ${it.channelID}") }
                    entry<Route.VideoPage>(metadata = BackdropPage()) { Text("VIDEO ${it.videoID}") }
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("LIVE CHANNEL UC_TEST").assertIsDisplayed()
        rule.onNodeWithText("VIDEO 202").assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithText("LIVE HOME FEED").fetchSemanticsNodes().size)
    }

    @Test
    fun stackedVideoPages_mountsOnlySingleActivePlayerOverUnderlyingScreen() {
        val mountedPlayers = mutableSetOf<Long>()
        val stack = NavBackStack<Route>(listOf(Route.Home, Route.VideoPage(1L)))

        rule.setContent {
            MaterialTheme {
                MainNavigation(backStack = stack) {
                    entry<Route.Home>(metadata = SiblingPage()) { Text("LIVE HOME FEED") }
                    entry<Route.VideoPage>(metadata = BackdropPage()) { route ->
                        DisposableEffect(route.videoID) {
                            mountedPlayers.add(route.videoID)
                            onDispose { mountedPlayers.remove(route.videoID) }
                        }
                        Text("PLAYER ${route.videoID}")
                    }
                }
            }
        }
        rule.waitForIdle()
        assertEquals(setOf(1L), mountedPlayers)
        rule.onNodeWithText("LIVE HOME FEED").assertIsDisplayed()

        // Tapping a related video pushes VideoPage(2) on top of VideoPage(1).
        rule.runOnIdle { stack.add(Route.VideoPage(2L)) }
        rule.waitForIdle()
        assertEquals(setOf(2L), mountedPlayers, "must never mount two VideoPlayers simultaneously")
        rule.onNodeWithText("LIVE HOME FEED").assertIsDisplayed()
        rule.onNodeWithText("PLAYER 2").assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithText("PLAYER 1").fetchSemanticsNodes().size)

        // Back pops VideoPage(2) and restores VideoPage(1).
        rule.runOnIdle { stack.pop() }
        rule.waitForIdle()
        assertEquals(setOf(1L), mountedPlayers)
        rule.onNodeWithText("PLAYER 1").assertIsDisplayed()
    }

    @Test
    fun dialogsAboveVideoPage_renderOnTopAndKeepMiniPlayerHidden() {
        val stack = NavBackStack<Route>(
            listOf(Route.Home, Route.VideoPage(42L), Route.AddToPlaylist(42L)),
        )
        var videoMounts = 0
        var videoDisposals = 0

        rule.setContent {
            MaterialTheme {
                MainNavigation(backStack = stack) {
                    entry<Route.Home>(metadata = SiblingPage()) { Text("LIVE HOME FEED") }
                    entry<Route.VideoPage>(metadata = BackdropPage()) { route ->
                        DisposableEffect(route.videoID) {
                            videoMounts++
                            onDispose { videoDisposals++ }
                        }
                        Text("VIDEO ${route.videoID}")
                    }
                    entry<Route.AddToPlaylist>(metadata = DialogPage()) {
                        Text("ADD TO PLAYLIST ${it.videoID}")
                    }
                    entry<Route.DownloadOptionsDialog>(metadata = DialogPage()) {
                        Text("DOWNLOAD OPTIONS ${it.videoID}")
                    }
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("ADD TO PLAYLIST 42").assertIsDisplayed()
        rule.onNodeWithText("VIDEO 42").assertIsDisplayed()
        rule.onNodeWithText("LIVE HOME FEED").assertIsDisplayed()
        assertFalse(shouldShowYouPipeMiniPlayer(stack, hasActivePlayback = true))
        assertEquals(Route.Home, underlyingBrowseRoute(stack))
        assertEquals(1, videoMounts)
        assertEquals(0, videoDisposals)

        // Switch dialog to DownloadOptionsDialog: VideoPage stays composed underneath.
        rule.runOnIdle {
            stack.pop()
            stack.add(Route.DownloadOptionsDialog(42L))
        }
        rule.waitForIdle()
        rule.onNodeWithText("DOWNLOAD OPTIONS 42").assertIsDisplayed()
        rule.onNodeWithText("VIDEO 42").assertIsDisplayed()
        assertFalse(shouldShowYouPipeMiniPlayer(stack, hasActivePlayback = true))
        assertEquals(1, videoMounts)
        assertEquals(0, videoDisposals)

        // Pop dialog and VideoPage: mini-player is now eligible on Home.
        rule.runOnIdle {
            stack.pop()
            stack.pop()
        }
        rule.waitForIdle()
        assertTrue(shouldShowYouPipeMiniPlayer(stack, hasActivePlayback = true))
    }

    @Test
    fun minimizeVideoPage_andLandsOnBottomNavBar_followUnderlyingBrowseRoute() {
        val channelStacked = NavBackStack<Route>(
            listOf(Route.Home, Route.ChannelPage("UC1"), Route.VideoPage(1L), Route.VideoPage(2L)),
        )
        assertFalse(landsOnBottomNavBar(channelStacked, isExpandedWidth = false))
        assertEquals(Route.ChannelPage("UC1"), underlyingBrowseRoute(channelStacked))
        minimizeVideoPage(channelStacked)
        assertEquals(listOf<Route>(Route.Home, Route.ChannelPage("UC1")), channelStacked.backStack)

        val homeStacked = NavBackStack<Route>(
            listOf(Route.Home, Route.VideoPage(1L), Route.VideoPage(2L)),
        )
        assertTrue(landsOnBottomNavBar(homeStacked, isExpandedWidth = false))
        assertEquals(Route.Home, underlyingBrowseRoute(homeStacked))
        minimizeVideoPage(homeStacked)
        assertEquals(listOf<Route>(Route.Home), homeStacked.backStack)

        // Channel opened from inside VideoPage shows the mini-player again.
        val channelOverVideo = NavBackStack<Route>(
            listOf(Route.Home, Route.VideoPage(1L), Route.ChannelPage("UC2")),
        )
        assertTrue(shouldShowYouPipeMiniPlayer(channelOverVideo, hasActivePlayback = true))
        assertEquals(Route.ChannelPage("UC2"), underlyingBrowseRoute(channelOverVideo))
    }
}
