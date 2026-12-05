package com.vayunmathur.photos.domain

import kotlin.test.Test
import kotlin.test.assertEquals

/** Tests for [MotionPhotoViewer]: a motion photo is a still first. */
class MotionPhotoViewerTest {

    @Test fun motionPhotoShowsStillBeforePlay() {
        // The reported regression shape: an AVIF motion photo opened in
        // the viewer must render its still, not a video surface, until
        // the user actually plays the clip.
        assertEquals(
            ViewerMedia.STILL,
            MotionPhotoViewer.media(hasVideoData = false, motionPlaying = false, hasMotionFile = false)
        )
        assertEquals(
            ViewerMedia.STILL,
            MotionPhotoViewer.media(hasVideoData = false, motionPlaying = false, hasMotionFile = true)
        )
    }

    @Test fun motionPhotoShowsClipOnlyWhilePlayingWithExtractedFile() {
        assertEquals(
            ViewerMedia.MOTION_CLIP,
            MotionPhotoViewer.media(hasVideoData = false, motionPlaying = true, hasMotionFile = true)
        )
        // Play requested but extraction has not produced a file yet:
        // stay on the still rather than a blank video surface.
        assertEquals(
            ViewerMedia.STILL,
            MotionPhotoViewer.media(hasVideoData = false, motionPlaying = true, hasMotionFile = false)
        )
        // Playback stopped: back to the still.
        assertEquals(
            ViewerMedia.STILL,
            MotionPhotoViewer.media(hasVideoData = false, motionPlaying = false, hasMotionFile = true)
        )
    }

    @Test fun plainVideoAlwaysTakesVideoBranch() {
        assertEquals(
            ViewerMedia.VIDEO,
            MotionPhotoViewer.media(hasVideoData = true, motionPlaying = false, hasMotionFile = false)
        )
        assertEquals(
            ViewerMedia.VIDEO,
            MotionPhotoViewer.media(hasVideoData = true, motionPlaying = true, hasMotionFile = true)
        )
    }
}
