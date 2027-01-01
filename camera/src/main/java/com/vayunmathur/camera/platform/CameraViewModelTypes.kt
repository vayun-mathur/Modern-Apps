package com.vayunmathur.camera.platform

import android.graphics.ColorMatrix
import androidx.annotation.StringRes
import com.vayunmathur.camera.R
import kotlin.math.roundToInt

/**
 * Capture modes selectable in the camera UI. There is deliberately no
 * QR mode: QR/barcode decoding runs inside PHOTO on the analysis
 * stream (stock-camera style, and the pre-Camera2-removal CameraX
 * behaviour — the old app never had a QR mode either), surfacing the
 * shared result chip without blocking the shutter.
 */
enum class CameraMode { PHOTO, PORTRAIT, PANORAMA, PHOTOSPHERE, VIDEO, SLOW_MO, TIMELAPSE, CINEMATIC }

/** Flash behaviour for still capture. */
enum class FlashMode { ON, OFF, AUTO }

/** Shutter-timer durations (seconds). */
private const val TIMER_ONE_SECOND = 1
private const val TIMER_THREE_SECONDS = 3
private const val TIMER_FIVE_SECONDS = 5
private const val TIMER_TEN_SECONDS = 10

/** Shutter-timer delay options. */
enum class TimerDuration(
    val seconds: Int,
) {
    NONE(0),
    ONE(TIMER_ONE_SECOND),
    THREE(TIMER_THREE_SECONDS),
    FIVE(TIMER_FIVE_SECONDS),
    TEN(TIMER_TEN_SECONDS),
}

/** Viewfinder and capture aspect-ratio options. */
enum class AspectRatioOption(
    val label: String,
) {
    RATIO_16_9("16:9"),
    RATIO_4_3("4:3"),
    RATIO_3_2("3:2"),
    RATIO_1_1("1:1"),
}

/** Video codecs selectable for recording, with display text. */
enum class VideoCodec(
    @StringRes val labelRes: Int,
    @StringRes val descriptionRes: Int,
) {
    AVC(R.string.codec_avc_label, R.string.codec_avc_description),
    HEVC(R.string.codec_hevc_label, R.string.codec_hevc_description),
    AV1(R.string.codec_av1_label, R.string.codec_av1_description),
}

/** Still photo formats selectable in settings. AVIF is encoded natively (ravif). */
enum class PhotoFormat(
    @StringRes val labelRes: Int,
    @StringRes val descriptionRes: Int,
) {
    JPEG(R.string.photo_format_jpeg_label, R.string.photo_format_jpeg_description),
    AVIF(R.string.photo_format_avif_label, R.string.photo_format_avif_description),
}

/** Motion-Photo clip durations (seconds). */
private const val MOTION_OFF_SECONDS = 0
private const val MOTION_ONE_SECOND = 1
private const val MOTION_THREE_SECONDS = 3
private const val MOTION_FIVE_SECONDS = 5

/**
 * The single Motion Photo setting (issue #712): [OFF] or a clip length —
 * how far back the ring buffer reaches. One value replaces the former
 * on/off toggle plus separate length picker. [isEnabled] is the capture
 * gate; [seconds] is the ring-buffer window (unused while [OFF]).
 */
enum class MotionPhotoDuration(
    val seconds: Int,
) {
    OFF(MOTION_OFF_SECONDS),
    ONE(MOTION_ONE_SECOND),
    THREE(MOTION_THREE_SECONDS),
    FIVE(MOTION_FIVE_SECONDS),
    ;

    val isEnabled: Boolean get() = this != OFF
}

/**
 * The bind-time recording settings snapshot: video codec, audio input
 * device and front mirroring are baked into the recording engine when the
 * session binds and cannot change mid-recording. (Audio is always Opus —
 * see AudioEncoderPolicy — so there is no audio-codec value to snapshot.
 * The internal `MediaRecorder.AudioSource` is always CAMCORDER for video;
 * [audioInputDevice] only picks the physical microphone feeding it.)
 * The user's chosen (desired) values live in the individual
 * CameraViewModel flows and persist immediately; this snapshot is what
 * a bind actually uses, held unchanged while a recording is in progress and
 * released to the desired values when it stops (see CameraViewModel.bindTimeSettings).
 */
data class BindTimeSettings(
    val videoCodec: VideoCodec,
    val audioInputDevice: com.vayunmathur.camera.platform.camera2.AudioInputDeviceSelection =
        com.vayunmathur.camera.platform.camera2.AudioInputDeviceSelection.AUTO,
    val mirrorFront: Boolean,
    val photoResolution: com.vayunmathur.camera.domain.PhotoResolutionTier =
        com.vayunmathur.camera.domain.PhotoResolutionTier.FULL,
    val videoResolution: com.vayunmathur.camera.domain.VideoResolutionTier =
        com.vayunmathur.camera.domain.VideoResolutionTier.FHD_1080P,
)

/** Zoom-label tuning: sub-1x threshold, decimal scaling, near-integer snap tolerance. */
private const val ZOOM_SUB_UNIT_MAX = 1f
private const val ZOOM_DECIMAL_SCALE = 10f
private const val ZOOM_INTEGER_SNAP_TOLERANCE = 0.05f

/** Formats a zoom ratio for the zoom bar: ".5", "1x", or "1.5x". */
fun formatZoomLabel(ratio: Float): String =
    when {
        ratio < ZOOM_SUB_UNIT_MAX -> ".${(ratio * ZOOM_DECIMAL_SCALE).roundToInt()}"
        else -> {
            val rounded = (ratio * ZOOM_DECIMAL_SCALE).roundToInt() / ZOOM_DECIMAL_SCALE
            if (kotlin.math.abs(rounded - rounded.roundToInt()) < ZOOM_INTEGER_SNAP_TOLERANCE) {
                "${rounded.roundToInt()}x"
            } else {
                "%.1fx".format(rounded)
            }
        }
    }

/** One selectable exposure-time stop for manual capture. */
data class ExposureTimeStop(
    val label: String,
    val nanos: Long?,
)

/** Warmth/shadows color-matrix tuning (red/blue channel tilt, shadow lift). */
private const val COLOR_WARMTH_RED_GAIN = 0.15f
private const val COLOR_WARMTH_GREEN_GAIN = 0.05f
private const val COLOR_SHADOW_LIFT = 40f

/**
 * Builds the warmth/shadows color matrix shared by the live preview and the
 * saved capture, so a photo looks the same as what the viewfinder showed.
 */
fun buildColorAdjustmentMatrix(
    warmth: Float,
    shadows: Float,
): ColorMatrix =
    ColorMatrix(
        floatArrayOf(
            1f + warmth * COLOR_WARMTH_RED_GAIN,
            0f,
            0f,
            0f,
            shadows * COLOR_SHADOW_LIFT,
            0f,
            1f + warmth * COLOR_WARMTH_GREEN_GAIN,
            0f,
            0f,
            shadows * COLOR_SHADOW_LIFT,
            0f,
            0f,
            1f - warmth * COLOR_WARMTH_RED_GAIN,
            0f,
            shadows * COLOR_SHADOW_LIFT,
            0f,
            0f,
            0f,
            1f,
            0f,
        ),
    )

/** One held-boolean input sample: wanted value plus whether a capture or burst is in flight. */
internal class CaptureBindGate(
    val value: Boolean,
    val capturing: Boolean,
)

/** One [CameraViewModel.bindTimeSettings] input sample: desired settings plus deferral state. */
internal class BindSettingsGate(
    val settings: BindTimeSettings,
    val deferRebind: Boolean,
)
