package com.vayunmathur.measure.platform

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.util.Size
import com.vayunmathur.library.log.Log

/**
 * Pinhole intrinsics for the analysis stream, in analysis-resolution pixels.
 */
data class Intrinsics(
    val fx: Double,
    val fy: Double,
    val cx: Double,
    val cy: Double,
    /** True when these came from the factory calibration rather than an FOV estimate. */
    val calibrated: Boolean,
)

/**
 * Resolves camera intrinsics for un-projecting pixels into rays.
 *
 * Prefers `LENS_INTRINSIC_CALIBRATION`, which recent Pixels populate with per-device
 * factory values — far better than deriving a focal length from the advertised FOV,
 * which ignores lens distortion and manufacturing spread. Falls back to focal length
 * and sensor size when the calibration tag is absent.
 *
 * The calibration is expressed against the sensor's **active array**, so it must be
 * rescaled to whatever resolution the analysis stream actually delivers. The stream
 * is centre-cropped to its own aspect ratio and then uniformly scaled, so a single
 * scale factor (plus the crop origin offset for the principal point) maps active-array
 * pixels to analysis pixels — per-axis scales would describe an anamorphic stretch
 * the camera never performs, and mis-state `fy`/`cy` whenever the delivered aspect
 * differs from the active array's.
 */
object CameraIntrinsicsResolver {
    private const val TAG = "CameraIntrinsics"

    /** Entries in LENS_INTRINSIC_CALIBRATION: fx, fy, cx, cy. */
    private const val MIN_CALIBRATION_VALUES = 4

    fun resolve(
        context: Context,
        analysisSize: Size,
        cameraId: String? = null,
    ): Intrinsics? {
        if (analysisSize.width <= 0 || analysisSize.height <= 0) return null
        val chars = cameraCharacteristics(context, cameraId) ?: return null
        val activeArray = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return null
        val arrayW = activeArray.width().toDouble()
        val arrayH = activeArray.height().toDouble()
        if (arrayW <= 0 || arrayH <= 0) return null
        val crop = CropTransform.of(arrayW, arrayH, analysisSize)
        return calibrationIntrinsics(chars, crop)
            ?: fallbackIntrinsics(chars, arrayW, arrayH, crop, analysisSize)
    }

    /**
     * Active-array → analysis-stream mapping: the centred crop of the active array
     * matching the analysis aspect ratio, and the one uniform scale from that crop
     * to the delivered size.
     */
    private data class CropTransform(
        val scale: Double,
        val left: Double,
        val top: Double,
    ) {
        companion object {
            fun of(
                arrayW: Double,
                arrayH: Double,
                analysisSize: Size,
            ): CropTransform {
                val analysisAspect = analysisSize.width.toDouble() / analysisSize.height
                val arrayAspect = arrayW / arrayH
                val cropW: Double
                val cropH: Double
                if (arrayAspect > analysisAspect) {
                    cropH = arrayH
                    cropW = arrayH * analysisAspect
                } else {
                    cropW = arrayW
                    cropH = arrayW / analysisAspect
                }
                return CropTransform(
                    scale = analysisSize.width / cropW,
                    left = (arrayW - cropW) / 2.0,
                    top = (arrayH - cropH) / 2.0,
                )
            }
        }
    }

    private fun calibrationIntrinsics(
        chars: CameraCharacteristics,
        crop: CropTransform,
    ): Intrinsics? {
        val calibration =
            chars.get(CameraCharacteristics.LENS_INTRINSIC_CALIBRATION)
                ?: return null
        if (calibration.size < MIN_CALIBRATION_VALUES) return null
        val fx = calibration[0].toDouble() * crop.scale
        val fy = calibration[1].toDouble() * crop.scale
        if (fx <= 1.0 || fy <= 1.0) return null
        return Intrinsics(
            fx = fx,
            fy = fy,
            cx = (calibration[2].toDouble() - crop.left) * crop.scale,
            cy = (calibration[3].toDouble() - crop.top) * crop.scale,
            calibrated = true,
        )
    }

    private fun fallbackIntrinsics(
        chars: CameraCharacteristics,
        arrayW: Double,
        arrayH: Double,
        crop: CropTransform,
        analysisSize: Size,
    ): Intrinsics? {
        // Fallback: focal length in millimetres against physical sensor size.
        // The focal length in active-array pixels is unchanged by the centred
        // crop (crop and focal share the cropped extent), then scales uniformly.
        val focalMm =
            chars
                .get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
                ?.firstOrNull()
                ?.toDouble()
                ?: return null
        val physical =
            chars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
                ?: return null
        if (physical.width <= 0f || physical.height <= 0f) return null
        return Intrinsics(
            fx = focalMm / physical.width * arrayW * crop.scale,
            fy = focalMm / physical.height * arrayH * crop.scale,
            cx = analysisSize.width / 2.0,
            cy = analysisSize.height / 2.0,
            calibrated = false,
        )
    }

    /**
     * True when camera frame timestamps share the `elapsedRealtimeNanos` clock the
     * sensors use. Without this the two streams cannot be fused and VIO will not
     * converge, so the UI should refuse rather than produce silent nonsense.
     */
    fun timestampsAlignWithSensors(
        context: Context,
        cameraId: String? = null,
    ): Boolean {
        val chars = cameraCharacteristics(context, cameraId) ?: return false
        return chars.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE) ==
            CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME
    }

    private fun cameraCharacteristics(
        context: Context,
        cameraId: String?,
    ): CameraCharacteristics? {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return null
        val id = cameraId ?: firstBackCameraId(manager) ?: return null
        return runCatching { manager.getCameraCharacteristics(id) }
            .onFailure { Log.debug(TAG, "Failed to read characteristics for camera '$id'", it) }
            .getOrNull()
    }

    private fun firstBackCameraId(manager: CameraManager): String? =
        runCatching {
            manager.cameraIdList.firstOrNull { id ->
                manager
                    .getCameraCharacteristics(id)
                    .get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            }
        }.onFailure { Log.debug(TAG, "Failed to enumerate camera devices", it) }
            .getOrNull()
}
