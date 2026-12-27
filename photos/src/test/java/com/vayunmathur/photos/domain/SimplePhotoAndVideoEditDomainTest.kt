package com.vayunmathur.photos.domain

import com.vayunmathur.photos.data.VideoEditState
import com.vayunmathur.photos.ui.EditRoute
import com.vayunmathur.photos.ui.VideoEditRoute
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Pure JVM unit tests for Simple & Advanced photo/video edit domain math and routing. */
class SimplePhotoAndVideoEditDomainTest {

    @Test
    fun editorLaunchModeParsesWireValuesWithAdvancedDefault() {
        assertEquals(EditorLaunchMode.Simple, EditorLaunchMode.fromWireValue("simple"))
        assertEquals(EditorLaunchMode.Simple, EditorLaunchMode.fromWireValue("SIMPLE"))
        assertEquals(EditorLaunchMode.Advanced, EditorLaunchMode.fromWireValue("advanced"))
        assertEquals(EditorLaunchMode.Advanced, EditorLaunchMode.fromWireValue(null))
        assertEquals(EditorLaunchMode.Advanced, EditorLaunchMode.fromWireValue("unknown"))
    }

    @Test
    fun simplePhotoEditStateFiltersSlidersTransformsAndReset() {
        val initial = SimplePhotoEditState()
        assertFalse(initial.hasEdits)
        assertFalse(initial.hasCrop)
        assertEquals(SimplePhotoFilterPreset.Original, initial.preset)

        // All 8 curated presets exist and apply their base values cleanly.
        assertEquals(8, SimplePhotoFilterPreset.entries.size)
        val vivid = initial.withPreset(SimplePhotoFilterPreset.Vivid)
        assertTrue(vivid.hasEdits)
        assertEquals(25f, vivid.contrast)
        assertEquals(40f, vivid.saturation)

        // Slider updates clamp to [-100, 100].
        val adjusted = vivid
            .withSlider(SimplePhotoSlider.Brightness, 180f)
            .withSlider(SimplePhotoSlider.Warmth, -150f)
        assertEquals(100f, adjusted.sliderValue(SimplePhotoSlider.Brightness))
        assertEquals(-100f, adjusted.sliderValue(SimplePhotoSlider.Warmth))

        // Rotate 90° wraps cleanly around 360°; flip and crop toggle cleanly.
        val rotated = adjusted.rotate90().rotate90().rotate90().rotate90()
        assertEquals(0, rotated.rotationDegrees)
        val transformed = adjusted.rotate90().toggleFlip().toggleCrop()
            .withCrop(-0.2f, 0.1f, 1.5f, 0.9f)
        assertEquals(90, transformed.rotationDegrees)
        assertTrue(transformed.flipHorizontal)
        assertTrue(transformed.isCropping)
        assertTrue(transformed.hasCrop)
        assertEquals(0f, transformed.cropLeft)
        assertEquals(0.1f, transformed.cropTop)
        assertEquals(1f, transformed.cropRight)
        assertEquals(0.9f, transformed.cropBottom)

        // Degenerate crop enforces minimum span.
        val tiny = transformed.withCrop(0.5f, 0.5f, 0.51f, 0.52f)
        assertTrue(tiny.cropRight - tiny.cropLeft >= SimplePhotoEditState.MIN_CROP_SPAN - 1e-4f)
        assertTrue(tiny.cropBottom - tiny.cropTop >= SimplePhotoEditState.MIN_CROP_SPAN - 1e-4f)

        // Reset restores completely clean state.
        val reset = transformed.reset()
        assertEquals(SimplePhotoEditState(), reset)
        assertFalse(reset.hasEdits)
        assertFalse(reset.hasCrop)
    }

    @Test
    fun videoTrimBoundsClampingAndFineNudges() {
        assertEquals(0L to 0L, clampTrimRange(-100L, 500L, 0L))
        assertEquals(0L to 10_000L, clampTrimRange(-500L, 20_000L, 10_000L))
        assertEquals(4_000L to 4_000L, clampTrimRange(4_000L, 2_000L, 10_000L))

        // Start nudge +0.1s and -0.1s respects bounds and minimum span before end.
        assertEquals(1_100L to 5_000L, nudgeTrimStart(1_000L, 5_000L, 10_000L, VIDEO_TRIM_NUDGE_MS))
        assertEquals(0L to 5_000L, nudgeTrimStart(50L, 5_000L, 10_000L, -VIDEO_TRIM_NUDGE_MS))
        assertEquals(4_900L to 5_000L, nudgeTrimStart(4_900L, 5_000L, 10_000L, VIDEO_TRIM_NUDGE_MS))

        // End nudge +0.1s and -0.1s respects bounds and minimum span after start.
        assertEquals(2_000L to 5_100L, nudgeTrimEnd(2_000L, 5_000L, 10_000L, VIDEO_TRIM_NUDGE_MS))
        assertEquals(2_000L to 10_000L, nudgeTrimEnd(2_000L, 9_950L, 10_000L, VIDEO_TRIM_NUDGE_MS))
        assertEquals(2_000L to 2_100L, nudgeTrimEnd(2_000L, 2_100L, 10_000L, -VIDEO_TRIM_NUDGE_MS))
    }

    @Test
    fun videoCropAspectRectanglesCenterInsideSource() {
        assertNull(computeAspectCropRect(VideoCropAspect.Free.aspectRatio, 16f / 9f))

        // 16:9 source cropped to 1:1 takes full height and 9/16 centered width.
        val squareOnWide = computeAspectCropRect(1f, 16f / 9f)
        assertNotNull(squareOnWide)
        assertEquals(0f, squareOnWide.top)
        assertEquals(1f, squareOnWide.bottom)
        assertTrue(abs((squareOnWide.right - squareOnWide.left) - (9f / 16f)) < 1e-4f)
        assertTrue(abs((squareOnWide.left + squareOnWide.right) - 1f) < 1e-4f)

        // 9:16 portrait source cropped to 16:9 takes full width and centered height.
        val wideOnPortrait = computeAspectCropRect(16f / 9f, 9f / 16f)
        assertNotNull(wideOnPortrait)
        assertEquals(0f, wideOnPortrait.left)
        assertEquals(1f, wideOnPortrait.right)
        assertTrue(wideOnPortrait.top > 0f && wideOnPortrait.bottom < 1f)
    }

    @Test
    fun videoRotationSpeedAndFormattingHelpers() {
        assertEquals(90, nextRotation90(0, clockwise = true))
        assertEquals(0, nextRotation90(270, clockwise = true))
        assertEquals(270, nextRotation90(0, clockwise = false))

        assertEquals(0.5f, clampPlaybackSpeed(0.1f))
        assertEquals(2.0f, clampPlaybackSpeed(4.5f))
        assertEquals(1.0f, clampPlaybackSpeed(Float.NaN))
        assertEquals("0.5×", formatSpeedLabel(0.5f))
        assertEquals("0.75×", formatSpeedLabel(0.75f))
        assertEquals("1×", formatSpeedLabel(1.0f))
        assertEquals("1.5×", formatSpeedLabel(1.5f))
        assertEquals("2×", formatSpeedLabel(2.0f))

        assertEquals("0:00.0", formatVideoTimeTenths(0L))
        assertEquals("0:04.2", formatVideoTimeTenths(4_250L))
        assertEquals("1:05.9", formatVideoTimeTenths(65_900L))
        assertEquals("1:02:03.4", formatVideoTimeTenths(3_723_400L))
    }

    @Test
    fun videoEditStateFlagsIncludeSpeedAndResolutionAndRoutesCarryIds() {
        assertTrue(VideoEditState(playbackSpeed = 1.5f).hasEdits)
        assertTrue(VideoEditState(exportResolution = VideoExportResolution.P720).hasEdits)
        assertFalse(VideoEditState(durationMs = 5_000L, trimEndMs = 5_000L).hasEdits)

        val simplePhoto = EditRoute.SimpleEditPhoto(9L, "content://media/9")
        assertEquals(9L, simplePhoto.id)
        assertEquals("content://media/9", simplePhoto.uri)

        val simpleVideo = VideoEditRoute.SimpleEditVideo(11L, "content://media/11")
        assertEquals(11L, simpleVideo.id)
        assertEquals("content://media/11", simpleVideo.uri)
    }
}
