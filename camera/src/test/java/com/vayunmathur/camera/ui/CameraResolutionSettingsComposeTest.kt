package com.vayunmathur.camera.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.camera.domain.PhotoResolutionOption
import com.vayunmathur.camera.domain.PhotoResolutionTier
import com.vayunmathur.camera.domain.ResolutionSize
import com.vayunmathur.camera.domain.VideoResolutionTier
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Compose tests for [CameraResolutionSettings]: dynamic MP labels, 4K gating, and selection callbacks. */
@RunWith(AndroidJUnit4::class)
class CameraResolutionSettingsComposeTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun displaysDynamicMpLabelsAndSelectsPhotoAndVideoTiers() {
        var selectedPhoto = PhotoResolutionTier.FULL
        var selectedVideo = VideoResolutionTier.FHD_1080P
        val options =
            listOf(
                PhotoResolutionOption(PhotoResolutionTier.FULL, ResolutionSize(4032, 3024), "12 MP"),
                PhotoResolutionOption(PhotoResolutionTier.MEDIUM, ResolutionSize(3264, 2448), "8 MP"),
                PhotoResolutionOption(PhotoResolutionTier.SMALL, ResolutionSize(2048, 1536), "3.1 MP"),
            )
        rule.setContent {
            CameraResolutionSettings(
                photoResolution = selectedPhoto,
                photoResolutionOptions = options,
                videoResolution = selectedVideo,
                supportsUhd4k = true,
                onPhotoResolutionChange = { selectedPhoto = it },
                onVideoResolutionChange = { selectedVideo = it },
            )
        }

        rule.onNodeWithText("Photo resolution").assertIsDisplayed()
        rule.onNodeWithText("Full (12 MP)").assertIsDisplayed().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Medium (8 MP)").assertIsDisplayed().performClick()
        assertEquals(PhotoResolutionTier.MEDIUM, selectedPhoto)

        rule.onNodeWithText("Video resolution").assertIsDisplayed()
        rule.onNodeWithText("1080p · Full HD").assertIsDisplayed().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("4K").assertIsDisplayed().performClick()
        assertEquals(VideoResolutionTier.UHD_4K, selectedVideo)
    }

    @Test
    fun hides4kWhenUnsupportedByDevice() {
        var selectedVideo = VideoResolutionTier.FHD_1080P
        rule.setContent {
            CameraResolutionSettings(
                photoResolution = PhotoResolutionTier.FULL,
                photoResolutionOptions =
                    listOf(
                        PhotoResolutionOption(PhotoResolutionTier.FULL, ResolutionSize(2592, 1944), "5 MP"),
                        PhotoResolutionOption(PhotoResolutionTier.SMALL, ResolutionSize(2048, 1536), "3.1 MP"),
                    ),
                videoResolution = selectedVideo,
                supportsUhd4k = false,
                onPhotoResolutionChange = {},
                onVideoResolutionChange = { selectedVideo = it },
            )
        }

        rule.onNodeWithText("1080p · Full HD").assertIsDisplayed().performClick()
        rule.waitForIdle()
        assertTrue(
            rule.onAllNodesWithText("4K", substring = true).fetchSemanticsNodes().isEmpty(),
            "4K option must be hidden when no camera lens supports UHD",
        )
        rule.onNodeWithText("720p").assertIsDisplayed().performClick()
        assertEquals(VideoResolutionTier.HD_720P, selectedVideo)
    }
}
