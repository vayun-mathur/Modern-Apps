package com.vayunmathur.camera.platform.camera2

import android.util.Range
import com.vayunmathur.camera.platform.CustomRecordingConfig
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Regression contract for "video zoom silently snaps back to 1x at the
 * record press": the preview session is torn down when recording starts
 * and the recording engine owns a different session, so its
 * `TEMPLATE_RECORD` request must carry the user's ratio resolved through
 * the same rules as the preview (zoom-ratio key when honoured, centred
 * crop region otherwise, clamped to the lens range). Before the fix the
 * config carried no zoom at all and the engine set only the FPS range.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RecordingZoomPolicyTest {

    private fun snapshot(
        zoomRatioRange: Range<Float>? = Range(1f, 10f),
        supportsZoomRatioKey: Boolean = true,
    ): LensCharacteristicsSnapshot = CharacteristicsFacade.fromFakeMap(
        cameraId = "0",
        zoomRatioRange = zoomRatioRange,
        supportsZoomRatioKey = supportsZoomRatioKey,
        activeArrayWidth = 4000,
        activeArrayHeight = 3000,
    ).snapshot

    @Test
    fun framedZoomCarriesToRecordingRequest() {
        // Exact bug inputs: VIDEO preview framed at 3x, then record.
        val params = RecordingZoomPolicy.resolve(3f, snapshot())
        assertEquals(3f, params.zoomRatio)
        assertNull(params.cropRegion)
        assertEquals(3f, RecordingZoomPolicy.clampedRatio(3f, snapshot()))
    }

    @Test
    fun recordingZoomClampsToLensRange() {
        assertEquals(10f, RecordingZoomPolicy.resolve(99f, snapshot()).zoomRatio)
        assertEquals(1f, RecordingZoomPolicy.resolve(0.1f, snapshot()).zoomRatio)
        assertEquals(10f, RecordingZoomPolicy.clampedRatio(99f, snapshot()))
        // Sub-1x (ultra-wide) framing is honoured when the lens offers it.
        val wide = snapshot(zoomRatioRange = Range(0.5f, 10f))
        assertEquals(0.5f, RecordingZoomPolicy.resolve(0.5f, wide).zoomRatio)
    }

    @Test
    fun cropRegionFallbackWhenZoomRatioKeyUnsupported() {
        val params = RecordingZoomPolicy.resolve(
            2f,
            snapshot(zoomRatioRange = Range(1f, 8f), supportsZoomRatioKey = false),
        )
        assertNull(params.zoomRatio)
        assertEquals(SensorRect(1000, 750, 3000, 2250), params.cropRegion)
    }

    @Test
    fun unreadableSnapshotKeepsRequestedFraming() {
        // No snapshot: never silently drop to 1x.
        assertEquals(2.5f, RecordingZoomPolicy.resolve(2.5f, null).zoomRatio)
        assertEquals(2.5f, RecordingZoomPolicy.clampedRatio(2.5f, null))
        // Degenerate requests fall back to 1x.
        assertEquals(1f, RecordingZoomPolicy.resolve(0f, null).zoomRatio)
        assertEquals(1f, RecordingZoomPolicy.resolve(Float.NaN, snapshot()).zoomRatio)
    }

    @Test
    fun recordingConfigCarriesRecordPressZoom() {
        // The plumbing the engine request is built from: default is the
        // honest 1x, an explicit record-press ratio is carried verbatim.
        assertEquals(1f, CustomRecordingConfig(width = 1920, height = 1080).zoomRatio)
        assertEquals(
            3f,
            CustomRecordingConfig(width = 1920, height = 1080, zoomRatio = 3f).zoomRatio,
        )
    }
}
