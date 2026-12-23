package com.vayunmathur.youpipe.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.media3.common.Player
import com.vayunmathur.library.util.NavBackStack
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

@RunWith(RobolectricTestRunner::class)
class VideoSheetDragStateTest {

    @get:Rule
    val rule = createComposeRule()

    private val sampleState = VideoDetailUiState(
        loaded = true,
        title = "Continuous Collapse Demo",
        byline = "Channel | 10K views | 1 day ago",
        description = "Demo description",
    )

    @Test
    fun earlyDragRelease_springsBackToZeroWithoutCollapsing() {
        var collapsedCount = 0
        lateinit var dragState: VideoSheetDragState

        rule.setContent {
            dragState = rememberVideoSheetDragState { collapsedCount++ }
            VideoDetailScreen(
                state = sampleState,
                actions = VideoDetailActions.Noop,
                sheetDragState = dragState,
                miniPlayerAuthor = "Channel",
                miniPlayerIsPlaying = true,
                landsOnBottomNav = true,
                player = {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f)
                            .background(Color.Black)
                            .testTag("player")
                            .videoSheetDragGesture(
                                enabled = true,
                                discreteSwipeOnly = false,
                                onDiscreteSwipeDown = {},
                                onDragStart = { dragState.onDragStart() },
                                onDragDelta = { dragState.onDragDelta(it) },
                                onDragEnd = { dragState.onDragEnd(it) },
                            ),
                    )
                },
            )
        }
        rule.waitForIdle()
        assertTrue(dragState.collapseDistancePx > 0f)

        // Small drag (< 30% of collapseDistance) springs smoothly back to 0.
        rule.runOnIdle {
            dragState.onDragStart()
            dragState.onDragDelta(dragState.collapseDistancePx * 0.15f)
        }
        rule.waitForIdle()
        assertTrue(dragState.progress in 0.10f..0.20f)

        rule.runOnIdle { dragState.onDragEnd(0f) }
        rule.waitForIdle()
        assertEquals(0f, dragState.progress, 0.001f)
        assertEquals(0, collapsedCount)
    }

    @Test
    fun dragPastThreshold_animatesToFullCollapseAndInvokesCallback() {
        var collapsedCount = 0
        lateinit var dragState: VideoSheetDragState

        rule.setContent {
            dragState = rememberVideoSheetDragState { collapsedCount++ }
            VideoDetailScreen(
                state = sampleState,
                actions = VideoDetailActions.Noop,
                sheetDragState = dragState,
                miniPlayerAuthor = "Channel",
                miniPlayerIsPlaying = true,
                landsOnBottomNav = true,
                player = {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f)
                            .background(Color.Black)
                            .testTag("player"),
                    )
                },
            )
        }
        rule.waitForIdle()
        assertTrue(dragState.collapseDistancePx > 0f)

        rule.runOnIdle {
            dragState.onDragStart()
            dragState.onDragDelta(dragState.collapseDistancePx * 0.45f)
        }
        rule.waitForIdle()
        assertTrue(dragState.progress > 0.40f)

        rule.runOnIdle { dragState.onDragEnd(0f) }
        rule.waitForIdle()
        assertEquals(1f, dragState.progress, 0.001f)
        assertEquals(1, collapsedCount)
    }

    @Test
    fun fullscreenSwipeDown_exitsFullscreenWithoutMinimizing() {
        var exitedFullscreen = 0
        var dragged = 0

        rule.setContent {
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(Color.Black)
                    .testTag("fs-player")
                    .videoSheetDragGesture(
                        enabled = true,
                        discreteSwipeOnly = true,
                        onDiscreteSwipeDown = { exitedFullscreen++ },
                        onDragStart = { dragged++ },
                        onDragDelta = { dragged++ },
                        onDragEnd = { dragged++ },
                    ),
            )
        }

        rule.onNodeWithTag("fs-player").performTouchInput {
            swipeDown(startY = top + 10f, endY = bottom - 10f, durationMillis = 150)
        }
        rule.waitForIdle()
        assertEquals(1, exitedFullscreen)
        assertEquals(0, dragged)
    }

    @Test
    fun landsOnBottomNavBar_checksUnderlyingDestinationAndWindowWidth() {
        val homeVideo = NavBackStack<Route>(listOf(Route.Home, Route.VideoPage(1L)))
        assertTrue(landsOnBottomNavBar(homeVideo, isExpandedWidth = false))
        assertFalse(landsOnBottomNavBar(homeVideo, isExpandedWidth = true))

        val channelVideo = NavBackStack<Route>(listOf(Route.Home, Route.ChannelPage("UC1"), Route.VideoPage(1L)))
        assertFalse(landsOnBottomNavBar(channelVideo, isExpandedWidth = false))

        val stackedVideos = NavBackStack<Route>(listOf(Route.Home, Route.VideoPage(1L), Route.VideoPage(2L)))
        assertTrue(landsOnBottomNavBar(stackedVideos, isExpandedWidth = false))
    }

    @Test
    fun shouldSkipMediaItemPrepare_reusesActiveStreamAndRebuildsOnlyOnTrackChange() {
        val keyA = "sabr://42?v=137" to "sabr://42?a=251"
        val keyB = "sabr://42?v=248" to "sabr://42?a=251"

        // Reopening same video while PlaybackService is READY skips prepare.
        assertTrue(
            shouldSkipMediaItemPrepare(
                started = false,
                currentMediaId = "42",
                playbackState = Player.STATE_READY,
                targetVideoId = 42L,
                currentStreamKey = keyA,
                lastAppliedStreamKey = null,
            ),
        )
        // Re-running effect with identical stream key after attach still skips prepare.
        assertTrue(
            shouldSkipMediaItemPrepare(
                started = true,
                currentMediaId = "42",
                playbackState = Player.STATE_READY,
                targetVideoId = 42L,
                currentStreamKey = keyA,
                lastAppliedStreamKey = keyA,
            ),
        )
        // Explicit quality switch changes stream key -> must rebuild.
        assertFalse(
            shouldSkipMediaItemPrepare(
                started = true,
                currentMediaId = "42",
                playbackState = Player.STATE_READY,
                targetVideoId = 42L,
                currentStreamKey = keyB,
                lastAppliedStreamKey = keyA,
            ),
        )
        // Different video or IDLE player -> must prepare.
        assertFalse(
            shouldSkipMediaItemPrepare(
                started = false,
                currentMediaId = "99",
                playbackState = Player.STATE_READY,
                targetVideoId = 42L,
                currentStreamKey = keyA,
                lastAppliedStreamKey = null,
            ),
        )
        assertFalse(
            shouldSkipMediaItemPrepare(
                started = false,
                currentMediaId = "42",
                playbackState = Player.STATE_IDLE,
                targetVideoId = 42L,
                currentStreamKey = keyA,
                lastAppliedStreamKey = null,
            ),
        )
    }

    @Test
    fun speedPill_keepsConstantWidthAcrossDigitCounts() {
        var speed by mutableFloatStateOf(1.0f)
        val stream = VideoStream("https://v/720", 1280, 720, 2_000_000, 30, "720p", "vp09", 9_000)

        rule.setContent {
            VideoPlayerTopControls(
                hasAudio = false,
                languages = emptyList(),
                languageEntries = emptyList(),
                language = "",
                onLanguageChange = {},
                isVideoMenuExpanded = false,
                onVideoMenuExpandedChange = {},
                isLanguageMenuExpanded = false,
                onLanguageMenuExpandedChange = {},
                isCaptionMenuExpanded = false,
                onCaptionMenuExpandedChange = {},
                isSpeedMenuExpanded = false,
                onSpeedMenuExpandedChange = {},
                currentVideoStream = stream,
                onVideoStreamChange = {},
                videoStreams = listOf(stream),
                subtitles = emptyList(),
                selectedSubtitle = null,
                onSubtitleChange = {},
                segments = emptyList(),
                onChapterMenuVisibleChange = {},
                playbackSpeed = speed,
                onSpeedChange = { speed = it },
                isCasting = false,
                onCastClick = {},
            )
        }

        val bounds1x = rule.onNodeWithContentDescription("Speed").getUnclippedBoundsInRoot()
        rule.runOnIdle { speed = 1.2f }
        val bounds12x = rule.onNodeWithContentDescription("Speed").getUnclippedBoundsInRoot()
        rule.runOnIdle { speed = 1.25f }
        val bounds125x = rule.onNodeWithContentDescription("Speed").getUnclippedBoundsInRoot()

        assertEquals(bounds1x.left, bounds12x.left)
        assertEquals(bounds1x.right, bounds12x.right)
        assertEquals(bounds1x.left, bounds125x.left)
        assertEquals(bounds1x.right, bounds125x.right)
    }
}
