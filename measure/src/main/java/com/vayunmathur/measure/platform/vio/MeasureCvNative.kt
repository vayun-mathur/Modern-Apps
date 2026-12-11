package com.vayunmathur.measure.platform.vio

import com.vayunmathur.library.log.NativeLoader
import com.vayunmathur.measure.domain.Pose3
import com.vayunmathur.measure.domain.Vec3
import java.nio.ByteBuffer
import kotlin.math.sqrt

/** One tracked correspondence, in pixels: previous -> current. [id] is stable for the feature's life. */
data class CvPair(
    val id: Long,
    val prevX: Double,
    val prevY: Double,
    val currX: Double,
    val currY: Double,
)

/** Per-frame output of the Rust CV core. */
data class CvFrameFlow(
    val firstFrame: Boolean,
    val pairs: List<CvPair>,
    /** Relative pose previous -> current (`X_curr = R * X_prev + t`, unit `t`). */
    val pose: Pose3?,
    /** Feature points seeded for the next frame, after top-up. */
    val pointCount: Int,
    val seeded: Int = 0,
    val forwardOk: Int = 0,
    val fbSurvivors: Int = 0,
    /** RANSAC inliers; -1 = did not run, -2 = ran but no pose. */
    val ransacInliers: Int = -1,
)

/**
 * JNI bridge to the in-tree Rust CV core (`measure/src/main/rust`, crate
 * `measure_cv`): Shi-Tomasi corners, pyramidal Lucas-Kanade tracking with a
 * forward-backward check, and essential-matrix pose recovery. No third-party
 * native CV library ships in the APK.
 *
 * [available] guards every call: Compose previews, JVM unit tests and any
 * host without the `.so` degrade to "AR unavailable" rather than crashing.
 */
object MeasureCvNative {
    val available: Boolean by lazy { NativeLoader.load("measure_cv", "MeasureCvNative") }

    fun createSession(
        fx: Double,
        fy: Double,
        cx: Double,
        cy: Double,
    ): Long = if (!available) 0L else nativeCreateSession(fx, fy, cx, cy)

    fun destroySession(handle: Long) {
        if (available && handle != 0L) nativeDestroySession(handle)
    }

    fun reset(handle: Long) {
        if (available && handle != 0L) nativeReset(handle)
    }

    /**
     * Feed one luminance plane. [rowStride] is passed through so the caller
     * can hand over the CameraX `ImageProxy` Y plane without repacking it.
     * Null when the session is unavailable or the frame was rejected.
     */
    fun processFrame(
        handle: Long,
        yPlane: ByteArray,
        width: Int,
        height: Int,
        rowStride: Int,
    ): CvFrameFlow? {
        if (!available || handle == 0L) return null
        return parseFlow(nativeProcessFrame(handle, yPlane, width, height, rowStride))
    }

    /**
     * Direct-buffer twin of the [ByteArray] overload: a direct [yPlane] (the
     * CameraX Y plane) is de-strided natively from its own address, with no
     * Kotlin copy. A heap buffer, or one whose position is not the plane
     * start, falls back to the [ByteArray] path so correctness does not
     * depend on buffer provenance. The buffer is only read during this
     * synchronous call, so the caller may close its frame afterwards.
     */
    fun processFrame(
        handle: Long,
        yPlane: ByteBuffer,
        width: Int,
        height: Int,
        rowStride: Int,
    ): CvFrameFlow? {
        if (!available || handle == 0L) return null
        if (!yPlane.isDirect || yPlane.position() != 0) {
            val copy = ByteArray(yPlane.remaining())
            yPlane.duplicate().get(copy)
            return processFrame(handle, copy, width, height, rowStride)
        }
        return parseFlow(nativeProcessFrameDirect(handle, yPlane, width, height, rowStride))
    }

    private fun parseFlow(raw: DoubleArray): CvFrameFlow? {
        if (raw.size < HEADER_SIZE) return null
        val pairCount = raw[0].toInt()
        val pose =
            if (raw[1] != 0.0) {
                val r = DoubleArray(ROTATION_SIZE) { raw[ROTATION_START + it] }
                val t = Vec3(raw[TX_INDEX], raw[TY_INDEX], raw[TZ_INDEX])
                val len = sqrt(t.x * t.x + t.y * t.y + t.z * t.z)
                if (len > NORM_EPS) Pose3(r, Vec3(t.x / len, t.y / len, t.z / len)) else null
            } else {
                null
            }
        val pairs = ArrayList<CvPair>(pairCount)
        for (i in 0 until pairCount) {
            val base = HEADER_SIZE + i * VALUES_PER_PAIR
            if (base + CURR_Y_OFFSET >= raw.size) break
            pairs +=
                CvPair(
                    raw[base].toLong(),
                    raw[base + PREV_X_OFFSET],
                    raw[base + PREV_Y_OFFSET],
                    raw[base + CURR_X_OFFSET],
                    raw[base + CURR_Y_OFFSET],
                )
        }
        return CvFrameFlow(
            firstFrame = raw[FIRST_FRAME_INDEX] != 0.0,
            pairs = pairs,
            pose = pose,
            pointCount = raw[POINT_COUNT_INDEX].toInt(),
            seeded = if (raw.size > SEEDED_INDEX) raw[SEEDED_INDEX].toInt() else 0,
            forwardOk = if (raw.size > FORWARD_OK_INDEX) raw[FORWARD_OK_INDEX].toInt() else 0,
            fbSurvivors = if (raw.size > FB_SURVIVORS_INDEX) raw[FB_SURVIVORS_INDEX].toInt() else 0,
            ransacInliers = if (raw.size > RANSAC_INLIERS_INDEX) raw[RANSAC_INLIERS_INDEX].toInt() else -1,
        )
    }

    private const val HEADER_SIZE = 20
    private const val FIRST_FRAME_INDEX = 2
    private const val POINT_COUNT_INDEX = 3
    private const val ROTATION_START = 4
    private const val ROTATION_SIZE = 9
    private const val TX_INDEX = 13
    private const val TY_INDEX = 14
    private const val TZ_INDEX = 15
    private const val SEEDED_INDEX = 16
    private const val FORWARD_OK_INDEX = 17
    private const val FB_SURVIVORS_INDEX = 18
    private const val RANSAC_INLIERS_INDEX = 19
    private const val NORM_EPS = 1e-9

    /** Values per tracked pair in the native array: id, prevX, prevY, currX, currY. */
    private const val VALUES_PER_PAIR = 5
    private const val PREV_X_OFFSET = 1
    private const val PREV_Y_OFFSET = 2
    private const val CURR_X_OFFSET = 3
    private const val CURR_Y_OFFSET = 4

    private external fun nativeCreateSession(
        fx: Double,
        fy: Double,
        cx: Double,
        cy: Double,
    ): Long

    private external fun nativeDestroySession(handle: Long)

    private external fun nativeReset(handle: Long)

    private external fun nativeProcessFrame(
        handle: Long,
        yPlane: ByteArray,
        width: Int,
        height: Int,
        rowStride: Int,
    ): DoubleArray

    private external fun nativeProcessFrameDirect(
        handle: Long,
        yPlane: ByteBuffer,
        width: Int,
        height: Int,
        rowStride: Int,
    ): DoubleArray
}
