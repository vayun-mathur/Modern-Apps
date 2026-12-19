package com.vayunmathur.watch.service

import android.media.session.PlaybackState
import com.vayunmathur.library.wearlink.mediacontrols.MediaSessionSnapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MediaSessionBridgeTest {
    @Test
    fun `extrapolatePlaybackPosition returns 0 for unknown position`() {
        val pos =
            extrapolatePlaybackPosition(
                basePositionMs = PLAYBACK_POSITION_UNKNOWN_MS,
                isPlaying = true,
                lastPositionUpdateTimeMs = 1_000L,
                playbackSpeed = 1.0f,
                elapsedRealtimeMs = 5_000L,
                durationMs = 60_000L,
            )
        assertEquals(0L, pos)
    }

    @Test
    fun `extrapolatePlaybackPosition advances with elapsed time and speed when playing`() {
        val pos =
            extrapolatePlaybackPosition(
                basePositionMs = 10_000L,
                isPlaying = true,
                lastPositionUpdateTimeMs = 2_000L,
                playbackSpeed = 1.5f,
                elapsedRealtimeMs = 6_000L,
                durationMs = 60_000L,
            )
        assertEquals(16_000L, pos)
    }

    @Test
    fun `extrapolatePlaybackPosition clamps to duration when duration is positive`() {
        val pos =
            extrapolatePlaybackPosition(
                basePositionMs = 55_000L,
                isPlaying = true,
                lastPositionUpdateTimeMs = 1_000L,
                playbackSpeed = 1.0f,
                elapsedRealtimeMs = 20_000L,
                durationMs = 60_000L,
            )
        assertEquals(60_000L, pos)
    }

    @Test
    fun `extrapolatePlaybackPosition does not cap when duration is unknown`() {
        val pos =
            extrapolatePlaybackPosition(
                basePositionMs = 10_000L,
                isPlaying = true,
                lastPositionUpdateTimeMs = 1_000L,
                playbackSpeed = 2.0f,
                elapsedRealtimeMs = 6_000L,
                durationMs = 0L,
            )
        assertEquals(20_000L, pos)
    }

    @Test
    fun `extrapolatePlaybackPosition does not extrapolate when paused or missing update time`() {
        assertEquals(
            12_000L,
            extrapolatePlaybackPosition(
                basePositionMs = 12_000L,
                isPlaying = false,
                lastPositionUpdateTimeMs = 1_000L,
                playbackSpeed = 1.0f,
                elapsedRealtimeMs = 9_000L,
                durationMs = 60_000L,
            ),
        )
        assertEquals(
            12_000L,
            extrapolatePlaybackPosition(
                basePositionMs = 12_000L,
                isPlaying = true,
                lastPositionUpdateTimeMs = 0L,
                playbackSpeed = 1.0f,
                elapsedRealtimeMs = 9_000L,
                durationMs = 60_000L,
            ),
        )
    }

    @Test
    fun `extrapolatePlaybackPosition ignores negative elapsed delta`() {
        val pos =
            extrapolatePlaybackPosition(
                basePositionMs = 15_000L,
                isPlaying = true,
                lastPositionUpdateTimeMs = 10_000L,
                playbackSpeed = 1.0f,
                elapsedRealtimeMs = 8_000L,
                durationMs = 60_000L,
            )
        assertEquals(15_000L, pos)
    }

    @Test
    fun `computeSeekByTarget clamps within 0 and duration`() {
        assertEquals(30_000L, computeSeekByTarget(20_000L, 10_000L, 60_000L))
        assertEquals(60_000L, computeSeekByTarget(55_000L, 10_000L, 60_000L))
        assertEquals(0L, computeSeekByTarget(5_000L, -10_000L, 60_000L))
        assertEquals(70_000L, computeSeekByTarget(60_000L, 10_000L, 0L))
        assertEquals(0L, computeSeekByTarget(3_000L, -10_000L, 0L))
    }

    @Test
    fun `resolveActiveSessionId respects selectedSessionId while present`() {
        val sessions =
            listOf(
                MediaSessionSnapshot(id = "s1", isPlaying = true),
                MediaSessionSnapshot(id = "s2", isPlaying = false),
            )
        assertEquals("s2", resolveActiveSessionId(sessions, "s2"))
        assertEquals("s1", resolveActiveSessionId(sessions, "missing"))
        assertEquals("s1", resolveActiveSessionId(sessions, null))
        assertEquals("", resolveActiveSessionId(emptyList(), "s2"))
    }

    @Test
    fun `selectTargetSessionId prioritizes requested then selected then playing`() {
        val sessions =
            listOf(
                MediaSessionSnapshot(id = "s1", isPlaying = false),
                MediaSessionSnapshot(id = "s2", isPlaying = true),
                MediaSessionSnapshot(id = "s3", isPlaying = false),
            )
        assertEquals("s3", selectTargetSessionId(sessions, "s3", "s1"))
        assertEquals("s1", selectTargetSessionId(sessions, "", "s1"))
        assertEquals("s2", selectTargetSessionId(sessions, "", "gone"))
        assertEquals("s2", selectTargetSessionId(sessions, "", null))
        assertNull(selectTargetSessionId(emptyList(), "", null))
    }

    @Test
    fun `isActivePlaybackState matches playing and buffering`() {
        assertTrue(isActivePlaybackState(PlaybackState.STATE_PLAYING))
        assertTrue(isActivePlaybackState(PlaybackState.STATE_BUFFERING))
        assertFalse(isActivePlaybackState(PlaybackState.STATE_PAUSED))
        assertFalse(isActivePlaybackState(PlaybackState.STATE_STOPPED))
        assertFalse(isActivePlaybackState(null))
    }

    @Test
    fun `resolveSetVolume ignores negative values and clamps valid values`() {
        assertNull(resolveSetVolume(-1, 15))
        assertNull(resolveSetVolume(-5, 15))
        assertEquals(0, resolveSetVolume(0, 15))
        assertEquals(7, resolveSetVolume(7, 15))
        assertEquals(15, resolveSetVolume(25, 15))
    }

    @Test
    fun `supportsPlay and supportsPause recognize combined ACTION_PLAY_PAUSE`() {
        assertTrue(supportsPlay(PlaybackState.ACTION_PLAY))
        assertTrue(supportsPlay(PlaybackState.ACTION_PLAY_PAUSE))
        assertFalse(supportsPlay(PlaybackState.ACTION_PAUSE))
        assertFalse(supportsPlay(0L))

        assertTrue(supportsPause(PlaybackState.ACTION_PAUSE))
        assertTrue(supportsPause(PlaybackState.ACTION_PLAY_PAUSE))
        assertFalse(supportsPause(PlaybackState.ACTION_PLAY))
        assertFalse(supportsPause(0L))
    }

    @Test
    fun `clampAdjustVolumeSteps bounds extreme deltas including Int MIN_VALUE`() {
        assertEquals(-5, clampAdjustVolumeSteps(Int.MIN_VALUE))
        assertEquals(-5, clampAdjustVolumeSteps(-12))
        assertEquals(-2, clampAdjustVolumeSteps(-2))
        assertEquals(0, clampAdjustVolumeSteps(0))
        assertEquals(3, clampAdjustVolumeSteps(3))
        assertEquals(5, clampAdjustVolumeSteps(20))
        assertEquals(5, clampAdjustVolumeSteps(Int.MAX_VALUE))
    }

    @Test
    fun `computeScaledDimensions preserves aspect ratio and never upscales`() {
        assertEquals(64 to 64, computeScaledDimensions(64, 64, maxDim = 128))
        assertEquals(128 to 64, computeScaledDimensions(512, 256, maxDim = 128))
        assertEquals(64 to 128, computeScaledDimensions(256, 512, maxDim = 128))
        assertEquals(128 to 1, computeScaledDimensions(10_000, 10, maxDim = 128))
        assertEquals(0 to 0, computeScaledDimensions(0, 100, maxDim = 128))
    }

    @Test
    fun `computeSampleSize returns power of two downsampling for large images`() {
        assertEquals(1, computeSampleSize(128, 128, targetMaxDim = 128))
        assertEquals(1, computeSampleSize(500, 500, targetMaxDim = 128))
        assertEquals(2, computeSampleSize(512, 512, targetMaxDim = 128))
        assertEquals(4, computeSampleSize(1024, 1024, targetMaxDim = 128))
    }

    @Test
    fun `isAllowedArtworkUri permits only local content uris`() {
        assertTrue(isAllowedArtworkUri("content://media/external/audio/albumart/42"))
        assertTrue(isAllowedArtworkUri("CONTENT://com.example.music/art/1"))
        assertFalse(isAllowedArtworkUri("https://example.com/cover.jpg"))
        assertFalse(isAllowedArtworkUri("http://example.com/cover.jpg"))
        assertFalse(isAllowedArtworkUri("file:///sdcard/cover.jpg"))
        assertFalse(isAllowedArtworkUri(""))
        assertFalse(isAllowedArtworkUri(null))
    }

    @Test
    fun `ArtworkPublishDeduplicator publishes only on active session or hash change and force republish`() {
        val dedup = ArtworkPublishDeduplicator()
        assertTrue(dedup.shouldPublish("s1", "hash1"))
        assertFalse(dedup.shouldPublish("s1", "hash1"))
        // Track change (new hash) republishes.
        assertTrue(dedup.shouldPublish("s1", "hash2"))
        assertFalse(dedup.shouldPublish("s1", "hash2"))
        // Switching session with same artwork hash republishes for the new sessionId.
        assertTrue(dedup.shouldPublish("s2", "hash2"))
        // Clearing artwork publishes once, then stays deduplicated.
        assertTrue(dedup.shouldPublish("s2", ""))
        assertFalse(dedup.shouldPublish("s2", ""))
        assertFalse(dedup.shouldPublish("", ""))
        // Force republish on reconnect always returns true.
        assertTrue(dedup.shouldPublish("", "", forceRepublish = true))
        assertTrue(dedup.shouldPublish("s2", "hash2", forceRepublish = true))
    }
}
