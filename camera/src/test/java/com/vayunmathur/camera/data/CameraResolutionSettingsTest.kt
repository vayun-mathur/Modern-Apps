package com.vayunmathur.camera.data

import android.graphics.ImageFormat
import android.media.MediaFormat
import android.os.Looper
import android.util.Size
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.camera.domain.PhotoResolutionTier
import com.vayunmathur.camera.domain.ResolutionSize
import com.vayunmathur.camera.domain.VideoQualityTier
import com.vayunmathur.camera.domain.VideoResolutionTier
import com.vayunmathur.camera.domain.still.CameraAspectRatio
import com.vayunmathur.camera.platform.CameraResolutionCapabilitiesProbe
import com.vayunmathur.camera.platform.CameraViewModel
import com.vayunmathur.camera.platform.camera2.CharacteristicsFacade
import com.vayunmathur.camera.platform.camera2.FrameSize
import com.vayunmathur.camera.platform.camera2.StillResolutionTarget
import com.vayunmathur.camera.platform.camera2.StreamSelection
import com.vayunmathur.camera.platform.resolveRecordingVideoTier
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Round-trip persistence, capability probing, and Camera2 stream-selection tests for #758. */
@RunWith(AndroidJUnit4::class)
class CameraResolutionSettingsTest {
    private fun vm() = CameraViewModel(ApplicationProvider.getApplicationContext())

    private fun awaitStored(
        viewModel: CameraViewModel,
        key: String,
        expected: String?,
    ) {
        val deadline = System.currentTimeMillis() + 5_000
        while (viewModel.ds.getString(key) != expected) {
            assertTrue(System.currentTimeMillis() < deadline, "stored $key never became $expected")
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        assertEquals(expected, viewModel.ds.getString(key))
    }

    @Test
    fun photoAndVideoResolutionDefaultAndPersistRoundTrip() {
        val first = vm()
        try {
            assertEquals(PhotoResolutionTier.FULL, first.photoResolution.value)
            assertEquals(VideoResolutionTier.FHD_1080P, first.videoResolution.value)

            first.setPhotoResolution(PhotoResolutionTier.MEDIUM)
            first.setVideoResolution(VideoResolutionTier.UHD_4K)
            assertEquals(PhotoResolutionTier.MEDIUM, first.photoResolution.value)
            assertEquals(VideoResolutionTier.UHD_4K, first.videoResolution.value)
            awaitStored(first, KEY_PHOTO_RESOLUTION, PhotoResolutionTier.MEDIUM.name)
            awaitStored(first, KEY_VIDEO_RESOLUTION, VideoResolutionTier.UHD_4K.name)

            val second = vm()
            assertEquals(PhotoResolutionTier.MEDIUM, second.photoResolution.value)
            assertEquals(VideoResolutionTier.UHD_4K, second.videoResolution.value)

            // Fallback on 1080p-only front lens must resolve FHD without mutating saved UHD_4K preference.
            val front1080pSizes = listOf(Size(1920, 1080), Size(1280, 720))
            val resolvedFront =
                resolveRecordingVideoTier(
                    requested = second.videoResolution.value,
                    privateSizes = front1080pSizes,
                    mime = MediaFormat.MIMETYPE_VIDEO_AVC,
                    supportsBitrate = { _, _, _, _, _ -> true },
                    supportsFrameRate = { _, _, _, _ -> true },
                )
            assertEquals(VideoQualityTier.FHD, resolvedFront)
            assertEquals(VideoResolutionTier.UHD_4K, second.videoResolution.value)

            val back4kSizes = listOf(Size(3840, 2160), Size(1920, 1080), Size(1280, 720))
            val resolvedBack =
                resolveRecordingVideoTier(
                    requested = second.videoResolution.value,
                    privateSizes = back4kSizes,
                    mime = MediaFormat.MIMETYPE_VIDEO_AVC,
                    supportsBitrate = { _, _, _, _, _ -> true },
                    supportsFrameRate = { _, _, _, _ -> true },
                )
            assertEquals(VideoQualityTier.UHD, resolvedBack)

            second.setPhotoResolution(PhotoResolutionTier.SMALL)
            second.setVideoResolution(VideoResolutionTier.HD_720P)
            awaitStored(second, KEY_PHOTO_RESOLUTION, PhotoResolutionTier.SMALL.name)
            awaitStored(second, KEY_VIDEO_RESOLUTION, VideoResolutionTier.HD_720P.name)

            val third = vm()
            assertEquals(PhotoResolutionTier.SMALL, third.photoResolution.value)
            assertEquals(VideoResolutionTier.HD_720P, third.videoResolution.value)
        } finally {
            first.setPhotoResolution(PhotoResolutionTier.FULL)
            first.setVideoResolution(VideoResolutionTier.FHD_1080P)
            awaitStored(first, KEY_PHOTO_RESOLUTION, PhotoResolutionTier.FULL.name)
            awaitStored(first, KEY_VIDEO_RESOLUTION, VideoResolutionTier.FHD_1080P.name)
        }
    }

    @Test
    fun parseResolutionSettingsHandlesMissingAndMalformedValues() {
        assertEquals(PhotoResolutionTier.FULL, parsePhotoResolutionSetting(null))
        assertEquals(PhotoResolutionTier.FULL, parsePhotoResolutionSetting(""))
        assertEquals(PhotoResolutionTier.FULL, parsePhotoResolutionSetting("INVALID"))
        assertEquals(PhotoResolutionTier.MEDIUM, parsePhotoResolutionSetting("MEDIUM"))
        assertEquals(PhotoResolutionTier.SMALL, parsePhotoResolutionSetting("SMALL"))

        assertEquals(VideoResolutionTier.FHD_1080P, parseVideoResolutionSetting(null))
        assertEquals(VideoResolutionTier.FHD_1080P, parseVideoResolutionSetting(""))
        assertEquals(VideoResolutionTier.FHD_1080P, parseVideoResolutionSetting("8K"))
        assertEquals(VideoResolutionTier.UHD_4K, parseVideoResolutionSetting("UHD_4K"))
        assertEquals(VideoResolutionTier.HD_720P, parseVideoResolutionSetting("HD_720P"))
    }

    @Test
    fun capabilitiesProbeAndStreamSelectionHonorPhotoResolutionAndAspectRatio() {
        val backSnapshot =
            CharacteristicsFacade
                .fromFakeMap(
                    cameraId = "0",
                    hardwareLevel = android.hardware.camera2.CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_3,
                    activeArrayWidth = 4032,
                    activeArrayHeight = 3024,
                    sizesByFormat =
                        mapOf(
                            ImageFormat.JPEG to
                                listOf(
                                    Size(4032, 3024),
                                    Size(3264, 2448),
                                    Size(2048, 1536),
                                    Size(3840, 2160),
                                    Size(1920, 1080),
                                ),
                            ImageFormat.PRIVATE to listOf(Size(3840, 2160), Size(1920, 1080), Size(1280, 720)),
                        ),
                ).snapshot
        val frontSnapshot =
            CharacteristicsFacade
                .fromFakeMap(
                    cameraId = "1",
                    sizesByFormat =
                        mapOf(
                            ImageFormat.JPEG to listOf(Size(2592, 1944), Size(2048, 1536)),
                            ImageFormat.PRIVATE to listOf(Size(1920, 1080), Size(1280, 720)),
                        ),
                ).snapshot

        val capsWith4k =
            CameraResolutionCapabilitiesProbe.probeFromSnapshots(
                backSnapshot = backSnapshot,
                allSnapshots = listOf(backSnapshot, frontSnapshot),
            )
        assertTrue(capsWith4k.supportsUhd4k)
        assertTrue(ResolutionSize(4032, 3024) in capsWith4k.backLensJpegSizes)

        val capsWithout4k =
            CameraResolutionCapabilitiesProbe.probeFromSnapshots(
                backSnapshot = frontSnapshot,
                allSnapshots = listOf(frontSnapshot),
            )
        assertFalse(capsWithout4k.supportsUhd4k)

        val fullPlan =
            StreamSelection.planSessionStreams(
                snapshot = backSnapshot,
                ringEnabled = false,
                rawEnabled = false,
                ultraHdrEnabled = false,
                hasAnalysisConsumer = false,
                stillResolution = StillResolutionTarget(PhotoResolutionTier.FULL, CameraAspectRatio.RATIO_4_3),
            )
        val mediumPlan =
            StreamSelection.planSessionStreams(
                snapshot = backSnapshot,
                ringEnabled = false,
                rawEnabled = false,
                ultraHdrEnabled = false,
                hasAnalysisConsumer = false,
                stillResolution = StillResolutionTarget(PhotoResolutionTier.MEDIUM, CameraAspectRatio.RATIO_4_3),
            )
        val small16x9Plan =
            StreamSelection.planSessionStreams(
                snapshot = backSnapshot,
                ringEnabled = false,
                rawEnabled = false,
                ultraHdrEnabled = false,
                hasAnalysisConsumer = false,
                stillResolution = StillResolutionTarget(PhotoResolutionTier.SMALL, CameraAspectRatio.RATIO_16_9),
            )
        assertEquals(FrameSize(4032, 3024), fullPlan.jpeg)
        assertEquals(FrameSize(3264, 2448), mediumPlan.jpeg)
        assertEquals(FrameSize(1920, 1080), small16x9Plan.jpeg)
    }
}
