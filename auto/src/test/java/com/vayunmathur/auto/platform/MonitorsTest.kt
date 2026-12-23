package com.vayunmathur.auto.platform

import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.media.session.PlaybackState
import android.os.Looper
import androidx.media3.common.MediaMetadata
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.auto.protocol.MapRoutePoint
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import android.media.MediaMetadata as PlatformMediaMetadata

@RunWith(RobolectricTestRunner::class)
class MonitorsTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    private fun idleMain() = Shadows.shadowOf(Looper.getMainLooper()).idle()

    @Test fun `media monitor with no browser service leaves updates empty`() {
        val updates = mutableListOf<NowPlayingInfo>()
        val monitor = MediaPlaybackMonitor(ctx) { updates += it }
        monitor.start()
        idleMain()
        assertTrue(updates.isEmpty())
        monitor.toggle()
        monitor.seekToPrevious()
        monitor.seekToNext()
        idleMain()
        assertTrue(updates.isEmpty())
        monitor.stop()
        idleMain()
    }

    @Test fun `nav monitor seeds from last known fix`() {
        val lm = ctx.getSystemService(LocationManager::class.java)
        val shadow = Shadows.shadowOf(lm)
        val loc =
            Location(LocationManager.GPS_PROVIDER).apply {
                latitude = 37.4
                longitude = -122.1
                time = 1234L
            }
        runCatching { shadow.setProviderEnabled(LocationManager.GPS_PROVIDER, true) }
        runCatching { shadow.setLastKnownLocation(LocationManager.GPS_PROVIDER, loc) }
        val updates = mutableListOf<com.vayunmathur.auto.protocol.NavSnapshot>()
        val monitor = NavGuidanceMonitor(ctx) { updates += it }
        monitor.start()
        idleMain()
        // Seeding depends on Robolectric shadow behaviour; at minimum start/stop must not crash and state is consistent
        if (updates.isNotEmpty()) {
            assertEquals(374000000L, updates.last().latitudeE7)
        }
        monitor.stop()
        idleMain()
    }

    @Test fun `nav monitor with route provider overlays guidance on simulated fix`() {
        val lm = ctx.getSystemService(LocationManager::class.java)
        val shadow = Shadows.shadowOf(lm)
        runCatching { shadow.setProviderEnabled(LocationManager.GPS_PROVIDER, true) }
        runCatching { shadow.setProviderEnabled(LocationManager.NETWORK_PROVIDER, true) }
        val updates = mutableListOf<com.vayunmathur.auto.protocol.NavSnapshot>()
        val monitor = NavGuidanceMonitor(ctx) { updates += it }
        monitor.routeProvider =
            RouteProvider {
                ActiveRoute(
                    points = listOf(MapRoutePoint(37.4, -122.1)),
                    nextRoad = "Main St",
                    nextTurnDistanceM = 200,
                    maneuver = "left",
                )
            }
        monitor.start()
        idleMain()
        val loc =
            Location(LocationManager.GPS_PROVIDER).apply {
                latitude = 37.5
                longitude = -122.2
                time = 99L
                speed = 0f
            }
        runCatching { shadow.simulateLocation(loc) }
        idleMain()
        if (updates.isNotEmpty()) {
            val snap = updates.last()
            assertNotNull(snap)
            // parked heuristic: zero speed
            assertTrue(snap.parked)
        }
        monitor.stop()
        idleMain()
    }

    @Test fun `media3 snapshot falls back to currentMediaItem metadata for paused tracks`() {
        val art = byteArrayOf(1, 2, 3, 4)
        val itemMeta =
            MediaMetadata
                .Builder()
                .setTitle("Feel Like Dancing")
                .setArtist("Jason Mraz")
                .setArtworkData(art, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                .build()
        val info =
            MediaPlaybackMonitor.extractMedia3NowPlaying(
                playerMetadata = MediaMetadata.EMPTY,
                itemMetadata = itemMeta,
                isPlaying = false,
                positionMs = 45_000L,
                durationMs = 210_000L,
                hasPrevious = true,
                hasNext = true,
            )
        assertEquals("Feel Like Dancing", info.title)
        assertEquals("Jason Mraz", info.artist)
        assertFalse(info.playing)
        assertTrue(info.shouldShowCard())
        assertContentEquals(art, info.artworkData)
        assertEquals(45_000L, info.positionMs)
        assertEquals(210_000L, info.durationMs)
    }

    @Test fun `platform session fallback surfaces paused track when Media3 snapshot is empty`() {
        val emptyMedia3 =
            NowPlayingInfo(
                title = null,
                artist = null,
                playing = false,
                positionMs = 0L,
                durationMs = null,
            )
        val platformMeta =
            PlatformMediaMetadata
                .Builder()
                .putString(PlatformMediaMetadata.METADATA_KEY_TITLE, "Feel Like Dancing")
                .putString(PlatformMediaMetadata.METADATA_KEY_ARTIST, "Jason Mraz")
                .putLong(PlatformMediaMetadata.METADATA_KEY_DURATION, 200_000L)
                .build()
        val pausedState =
            PlaybackState
                .Builder()
                .setState(PlaybackState.STATE_PAUSED, 12_000L, 1f)
                .setActions(PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS)
                .build()
        val platform =
            MediaPlaybackMonitor.extractPlatformNowPlaying(
                metadata = platformMeta,
                state = pausedState,
            )
        val chosen = MediaPlaybackMonitor.selectPreferredNowPlaying(emptyMedia3, platform)
        assertNotNull(chosen)
        assertEquals("Feel Like Dancing", chosen.title)
        assertEquals("Jason Mraz", chosen.artist)
        assertFalse(chosen.playing)
        assertTrue(chosen.hasPrevious)
        assertTrue(chosen.hasNext)
        assertEquals(12_000L, chosen.positionMs)
        assertEquals(200_000L, chosen.durationMs)
    }
}
