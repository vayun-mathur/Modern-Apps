package com.vayunmathur.camera.platform

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraManager
import android.util.Size
import com.vayunmathur.camera.domain.LensFacing
import com.vayunmathur.camera.domain.ResolutionPolicy
import com.vayunmathur.camera.domain.ResolutionSize
import com.vayunmathur.camera.domain.VideoQualityTier
import com.vayunmathur.camera.domain.VideoResolutionTier
import com.vayunmathur.camera.platform.camera2.CharacteristicsFacade
import com.vayunmathur.camera.platform.camera2.LensCharacteristicsSnapshot
import com.vayunmathur.camera.platform.camera2.StreamSelection

/**
 * Device-level photo and video resolution capabilities queried for Settings UI.
 *
 * @property backLensJpegSizes Supported JPEG output sizes for the back main lens (including
 *   `getHighResolutionOutputSizes(JPEG)`), used to render dynamic MP labels and omit duplicate tiers.
 * @property supportsUhd4k True when at least one camera lens advertises UHD 4K (`3840×2160`) video
 *   streaming support.
 */
data class CameraResolutionCapabilities(
    val backLensJpegSizes: List<ResolutionSize> = emptyList(),
    val supportsUhd4k: Boolean = false,
)

/**
 * Queries Camera2 characteristics once off-main to populate [CameraResolutionCapabilities] for
 * Settings and resolves the recording [VideoQualityTier] for a requested [VideoResolutionTier].
 */
object CameraResolutionCapabilitiesProbe {
    /** Probes back-lens JPEG sizes and device-wide 4K video support via [CameraManager]. Never throws. */
    fun probe(context: Context): CameraResolutionCapabilities {
        val manager = context.getSystemService(CameraManager::class.java) ?: return CameraResolutionCapabilities()
        val ids = runCatching { manager.cameraIdList.toList() }.getOrDefault(emptyList())
        if (ids.isEmpty()) return CameraResolutionCapabilities()
        val backId =
            CharacteristicsFacade.resolveCamera2Id(manager, LensFacing.BACK)
                ?: ids.firstOrNull()
        val snapshots =
            ids.mapNotNull { id ->
                CharacteristicsFacade.tryFromCameraManager(manager, id)?.snapshot
            }
        val backSnapshot = snapshots.firstOrNull { it.cameraId == backId } ?: snapshots.firstOrNull()
        return probeFromSnapshots(backSnapshot, snapshots)
    }

    /** Pure snapshot-only entry point for unit tests. */
    fun probeFromSnapshots(
        backSnapshot: LensCharacteristicsSnapshot?,
        allSnapshots: List<LensCharacteristicsSnapshot>,
    ): CameraResolutionCapabilities {
        val jpegSizes =
            backSnapshot
                ?.let { snapshot ->
                    StreamSelection
                        .supportedJpegSizes(snapshot, includeHighResolution = true)
                        .map { ResolutionSize(it.width, it.height) }
                }.orEmpty()
        val supports4k =
            allSnapshots.any { snapshot ->
                val privateSizes =
                    snapshot.streamConfig
                        .sizesFor(ImageFormat.PRIVATE)
                        .map { ResolutionSize(it.width, it.height) }
                VideoResolutionTier.UHD_4K in ResolutionPolicy.supportedVideoTiers(privateSizes)
            }
        return CameraResolutionCapabilities(
            backLensJpegSizes = jpegSizes,
            supportsUhd4k = supports4k,
        )
    }
}

/**
 * Resolves the concrete [VideoQualityTier] to record with for [requested], constrained by the
 * active lens's advertised [privateSizes] and the chosen [mime] encoder's capabilities.
 *
 * Gracefully falls back to the highest supported resolution at or below [requested] without ever
 * mutating the user's saved preference, and falls back to [VideoQualityTier.SD] only when none of
 * the standard HD+ tiers fit the lens.
 */
internal fun resolveRecordingVideoTier(
    requested: VideoResolutionTier,
    privateSizes: List<Size>,
    mime: String,
    supportsBitrate: (String, Int, Int, Int, Int) -> Boolean = CodecSupport::supportsVideoBitrate,
    supportsFrameRate: (String, Int, Int, Int) -> Boolean = CodecSupport::supportsVideoFrameRate,
): VideoQualityTier {
    val cameraTiers =
        if (privateSizes.isEmpty()) {
            VideoResolutionTier.entries.toSet()
        } else {
            ResolutionPolicy.supportedVideoTiers(privateSizes.map { ResolutionSize(it.width, it.height) })
        }
    if (cameraTiers.isEmpty()) {
        val sdFits =
            privateSizes.any {
                it.width == VideoQualityTier.SD.width && it.height == VideoQualityTier.SD.height
            }
        return if (sdFits) VideoQualityTier.SD else VideoQualityTier.FHD
    }
    val bitrateSupported =
        cameraTiers.filterTo(linkedSetOf()) { candidate ->
            supportsBitrate(
                mime,
                candidate.width,
                candidate.height,
                RECORDING_STANDARD_FPS,
                candidate.qualityTier.baseBitrateBps,
            )
        }
    if (bitrateSupported.isNotEmpty()) {
        return ResolutionPolicy.selectVideoQuality(bitrateSupported, requested).qualityTier
    }
    val fpsSupported =
        cameraTiers.filterTo(linkedSetOf()) { candidate ->
            supportsFrameRate(mime, candidate.width, candidate.height, RECORDING_STANDARD_FPS)
        }
    if (fpsSupported.isNotEmpty()) {
        return ResolutionPolicy.selectVideoQuality(fpsSupported, requested).qualityTier
    }
    return ResolutionPolicy.selectVideoQuality(cameraTiers, requested).qualityTier
}

private const val RECORDING_STANDARD_FPS = 30
