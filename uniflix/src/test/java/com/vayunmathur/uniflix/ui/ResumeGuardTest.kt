package com.vayunmathur.uniflix.ui

import kotlin.test.Test
import kotlin.test.assertEquals

/** Resume guards: a release must never clobber a good position, and a finished title clears. */
class ResumeGuardTest {

    @Test fun backingOutAfterLicenceErrorSavesNothing() {
        assertEquals(
            ResumeDecision.Skip,
            resumeDecision(0L, 0L, hasRenderedFirstFrame = false, errorBeforePlaybackStarted = true, playbackEnded = false),
        )
    }

    @Test fun positionZeroIsNeverSaved() {
        assertEquals(
            ResumeDecision.Skip,
            resumeDecision(0L, 3_600_000L, hasRenderedFirstFrame = true, errorBeforePlaybackStarted = false, playbackEnded = false),
        )
    }

    @Test fun beforeFirstFrameIsNeverSaved() {
        assertEquals(
            ResumeDecision.Skip,
            resumeDecision(5_000L, 3_600_000L, hasRenderedFirstFrame = false, errorBeforePlaybackStarted = false, playbackEnded = false),
        )
    }

    @Test fun midPlaybackSaves() {
        assertEquals(
            ResumeDecision.Save,
            resumeDecision(600_000L, 3_600_000L, hasRenderedFirstFrame = true, errorBeforePlaybackStarted = false, playbackEnded = false),
        )
    }

    @Test fun guardsBeatClearWhenPlaybackNeverStarted() {
        // Ended/past-95% must not clear a good saved position when this
        // release never rendered a frame or errored before starting.
        assertEquals(
            ResumeDecision.Skip,
            resumeDecision(3_600_000L, 3_600_000L, hasRenderedFirstFrame = false, errorBeforePlaybackStarted = false, playbackEnded = true),
        )
        assertEquals(
            ResumeDecision.Skip,
            resumeDecision(3_600_000L, 3_600_000L, hasRenderedFirstFrame = true, errorBeforePlaybackStarted = true, playbackEnded = false),
        )
    }

    @Test fun endedClears() {
        assertEquals(
            ResumeDecision.Clear,
            resumeDecision(3_600_000L, 3_600_000L, hasRenderedFirstFrame = true, errorBeforePlaybackStarted = false, playbackEnded = true),
        )
    }

    @Test fun pastNinetyFivePercentClears() {
        assertEquals(
            ResumeDecision.Clear,
            resumeDecision(3_500_000L, 3_600_000L, hasRenderedFirstFrame = true, errorBeforePlaybackStarted = false, playbackEnded = false),
        )
        // Just under the threshold still saves.
        assertEquals(
            ResumeDecision.Save,
            resumeDecision(3_300_000L, 3_600_000L, hasRenderedFirstFrame = true, errorBeforePlaybackStarted = false, playbackEnded = false),
        )
    }
}
