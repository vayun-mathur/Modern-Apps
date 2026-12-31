package com.vayunmathur.library.ml

import android.content.Context
import android.graphics.Bitmap
import com.vayunmathur.library.log.Log

/**
 * One detected hand palm from MediaPipe's `palm_detection_full` network, in normalized `0..1`
 * coordinates of the upright analysis bitmap.
 */
data class DetectedPalm(
    /** Detector confidence, post-sigmoid (`0..1`). */
    val score: Float,
    /** Palm bounding box (normalized `0..1`). */
    val palmLeft: Float,
    val palmTop: Float,
    val palmRight: Float,
    val palmBottom: Float,
    /** Estimated whole-hand bounding box including fingers (normalized `0..1`). */
    val handLeft: Float,
    val handTop: Float,
    val handRight: Float,
    val handBottom: Float,
    /** Palm length (wrist to middle finger base) in analysis bitmap pixels. */
    val palmPx: Float,
    /** Cosine between wrist -> finger-base vector and straight up (`1` = fingers up). */
    val upright: Float,
    /** True when canonical-frame frontal geometry, color and Sobel edge cues confirm an open palm. */
    val isOpenPalm: Boolean,
) {
    /** Horizontal center of the palm box (`0..1`). */
    val centerX: Float get() = (palmLeft + palmRight) * 0.5f

    /** Vertical center of the palm box (`0..1`). */
    val centerY: Float get() = (palmTop + palmBottom) * 0.5f

    /** Larger normalized extent of the estimated whole hand box (`0..1`). */
    val handSize: Float get() = maxOf(handRight - handLeft, handBottom - handTop)
}

/**
 * MediaPipe Hands palm detector (`palm_detection.maml`, Apache-2.0) running on Vulkan compute
 * with fp16 weights via `libmodelrunner.so` (`nets::palm_detector` + `post::palm` +
 * `post::palm_verify`).
 *
 * GPU-only, like [SelfieSegmenter] and [FaceDetector]: if [isAvailable] is false the device has no
 * Vulkan fp16 compute and [detect] returns an empty list rather than throwing.
 *
 * Not thread-safe: [detect] and [close] must not overlap (caller holds a lock).
 *
 * @param context used only to read the asset; not retained.
 * @param assetName the `.maml` in the app's assets.
 */
class PalmDetector(
    context: Context,
    assetName: String = DEFAULT_ASSET,
) : AutoCloseable {
    @Volatile
    private var handle: Long =
        if (!MlNative.isAvailable) {
            0L
        } else {
            try {
                MlNative.createPalmDetector(context.assets.open(assetName).use { it.readBytes() })
            } catch (expected: Exception) {
                Log.error(TAG, "cannot load $assetName", expected)
                0L
            }
        }

    /** Whether the detector came up on this device. */
    val isAvailable: Boolean get() = handle != 0L

    /** Reused across frames so live preview analysis avoids per-frame array allocations. */
    private var pixels: IntArray? = null

    /**
     * Detect palms in an upright [bitmap], or return an empty list when none are found or the
     * detector is unavailable.
     */
    fun detect(bitmap: Bitmap): List<DetectedPalm> {
        val live = handle
        if (live == 0L) return emptyList()
        val readable =
            if (bitmap.config == Bitmap.Config.HARDWARE || bitmap.config == null) {
                bitmap.copy(Bitmap.Config.ARGB_8888, false)
            } else {
                bitmap
            } ?: return emptyList()

        return try {
            if (readable.isRecycled) return emptyList()
            val countLong = readable.width.toLong() * readable.height.toLong()
            if (countLong <= 0L || countLong > Int.MAX_VALUE) return emptyList()
            val count = countLong.toInt()
            var buffer = pixels
            if (buffer == null || buffer.size != count) {
                buffer = IntArray(count)
                pixels = buffer
            }
            try {
                readable.getPixels(buffer, 0, readable.width, 0, 0, readable.width, readable.height)
            } catch (_: IllegalStateException) {
                return emptyList()
            }
            val flat =
                MlNative.detectPalms(live, buffer, readable.width, readable.height)
                    ?: return emptyList()
            if (flat.isNotEmpty() && flat.size % FLOATS_PER_PALM != 0) {
                Log.error(TAG, "${flat.size} floats is not a whole number of palms")
                return emptyList()
            }
            unpack(flat)
        } finally {
            if (readable !== bitmap) readable.recycle()
        }
    }

    override fun close() {
        val toDestroy =
            synchronized(this) {
                val current = handle
                handle = 0L
                pixels = null
                current
            }
        if (toDestroy != 0L) MlNative.destroy(toDestroy)
    }

    /** Asset and wire-format constants for [PalmDetector]. */
    companion object {
        /** Bundled asset shipped by `:camera`. */
        const val DEFAULT_ASSET: String = "palm_detection.maml"
        internal const val FLOATS_PER_PALM: Int = 12
        private const val TAG = "PalmDetector"
        private const val OPEN_THRESHOLD = 0.5f

        /** Unpacks the flat JNI array (`FLOATS_PER_PALM` floats per palm) into [DetectedPalm]s. */
        internal fun unpack(flat: FloatArray): List<DetectedPalm> {
            if (flat.isEmpty() || flat.size % FLOATS_PER_PALM != 0) {
                return emptyList()
            }
            val out = ArrayList<DetectedPalm>(flat.size / FLOATS_PER_PALM)
            var at = 0
            while (at + FLOATS_PER_PALM <= flat.size) {
                out +=
                    DetectedPalm(
                        score = flat[at],
                        palmLeft = flat[at + 1],
                        palmTop = flat[at + 2],
                        palmRight = flat[at + 3],
                        palmBottom = flat[at + 4],
                        handLeft = flat[at + 5],
                        handTop = flat[at + 6],
                        handRight = flat[at + 7],
                        handBottom = flat[at + 8],
                        palmPx = flat[at + 9],
                        upright = flat[at + 10],
                        isOpenPalm = flat[at + 11] > OPEN_THRESHOLD,
                    )
                at += FLOATS_PER_PALM
            }
            return out
        }
    }
}
