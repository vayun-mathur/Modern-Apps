package com.vayunmathur.camera.platform

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import androidx.core.graphics.scale
import com.vayunmathur.camera.domain.PalmGestureStateMachine
import com.vayunmathur.camera.domain.PalmObservation
import com.vayunmathur.camera.platform.camera2.AnalysisFrame
import com.vayunmathur.camera.platform.camera2.toBitmapFromPlanes
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ml.PalmDetector
import java.util.concurrent.ExecutorService
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean

/** Throttle palm analysis to ~7 fps so preview stays 60 fps and CPU/GPU stay cool. */
private const val MIN_PALM_ANALYZE_INTERVAL_MS = 140L

/** Downscale analysis bitmaps before orienting/detecting (model input is 192x192). */
private const val MAX_PALM_ANALYSIS_SIDE = 384

/**
 * Throttled Camera2 analysis-stream consumer for the offline open-palm selfie timer.
 *
 * Mirrors [BokehAnalyzer]'s locking and bitmap-recycling discipline:
 * - Zero work and zero bitmap allocation when disabled, in non-photo/portrait modes, or while a
 *   countdown or capture is already in flight.
 * - Lazily opens [PalmDetector] on the dedicated [executor] only on the first enabled frame.
 * - Rotates each frame upright using [AnalysisFrame.rotationDegrees] and mirrors front-camera
 *   frames horizontally before running inference.
 */
internal class PalmGestureAnalyzer(
    private val appContext: Context,
    private val executor: ExecutorService,
    private val isFrontFacing: () -> Boolean,
    private val isEnabled: () -> Boolean,
    private val isModeEligible: () -> Boolean,
    private val isBusy: () -> Boolean,
    private val onProgress: (Float) -> Unit,
    private val onTriggered: () -> Unit,
) {
    private val lock = Any()
    private val stateMachine = PalmGestureStateMachine()
    private val inFlight = AtomicBoolean(false)

    @Volatile private var closed = false

    @Volatile private var lastAnalyzeMs = 0L

    private var wasBusy = false
    private var lastRotationDegrees = -1
    private var detectorLoaded = false
    private var detector: PalmDetector? = null

    /**
     * Synchronous entry called from Camera2's analysis thread. Drops immediately (zero allocation)
     * when disabled, ineligible, busy, throttled, or while a prior inference is still running.
     */
    fun offerFrame(frame: AnalysisFrame) {
        if (closed) return
        if (!isEnabled() || !isModeEligible()) {
            resetIfNeeded()
            return
        }
        val busy = isBusy()
        if (busy) {
            wasBusy = true
            resetHoldOnly()
            return
        }
        if (wasBusy) {
            wasBusy = false
            synchronized(lock) { stateMachine.onCaptureCompleted() }
        }
        val now = SystemClock.elapsedRealtime()
        if (now - lastAnalyzeMs < MIN_PALM_ANALYZE_INTERVAL_MS) return
        if (!inFlight.compareAndSet(false, true)) return
        lastAnalyzeMs = now

        val raw =
            try {
                frame.toBitmapFromPlanes()
            } catch (e: IllegalStateException) {
                Log.dev(TAG, "toBitmapFromPlanes failed", e)
                null
            } catch (e: IllegalArgumentException) {
                Log.dev(TAG, "toBitmapFromPlanes failed", e)
                null
            }
        if (raw == null) {
            inFlight.set(false)
            return
        }
        val rotationDegrees = frame.rotationDegrees
        val front = isFrontFacing()
        try {
            executor.execute {
                try {
                    processBitmap(raw, rotationDegrees, front, now)
                } finally {
                    inFlight.set(false)
                }
            }
        } catch (e: RejectedExecutionException) {
            raw.recycle()
            inFlight.set(false)
            Log.dev(TAG, "palmExecutor rejected frame", e)
        }
    }

    /** Clears hold progress without touching native resources (e.g. when toggled off). */
    fun resetProgress() {
        synchronized(lock) { stateMachine.reset() }
        wasBusy = false
        onProgress(0f)
    }

    fun close() {
        val toClose: PalmDetector?
        synchronized(lock) {
            if (closed) return
            closed = true
            toClose = detector
            detector = null
            stateMachine.reset()
        }
        onProgress(0f)
        try {
            toClose?.close()
        } catch (e: IllegalStateException) {
            Log.dev(TAG, "PalmDetector.close failed", e)
        }
    }

    private fun resetIfNeeded() {
        wasBusy = false
        synchronized(lock) { stateMachine.reset() }
        onProgress(0f)
    }

    private fun resetHoldOnly() {
        synchronized(lock) {
            stateMachine.onFrame(SystemClock.elapsedRealtime(), emptyList(), busy = true)
        }
        onProgress(0f)
    }

    private fun shouldRunFrame(): Boolean = !closed && isEnabled() && isModeEligible() && !isBusy()

    private fun processBitmap(
        raw: Bitmap,
        rotationDegrees: Int,
        frontFacing: Boolean,
        nowMs: Long,
    ) {
        if (!shouldRunFrame()) {
            raw.recycle()
            onProgress(0f)
            return
        }
        val downscaled = downscaleIfNeeded(raw, MAX_PALM_ANALYSIS_SIDE)
        if (downscaled !== raw) raw.recycle()
        val upright = orientUpright(downscaled, rotationDegrees, frontFacing)
        if (upright !== downscaled) downscaled.recycle()

        val snapshot = runDetection(upright, rotationDegrees, nowMs) ?: return
        if (closed) return
        if (snapshot.triggered) {
            onProgress(0f)
            onTriggered()
        } else {
            onProgress(if (snapshot.detected) snapshot.progress else 0f)
        }
    }

    private fun runDetection(
        upright: Bitmap,
        rotationDegrees: Int,
        nowMs: Long,
    ): com.vayunmathur.camera.domain.PalmGestureSnapshot? =
        try {
            synchronized(lock) { detectLocked(upright, rotationDegrees, nowMs) }
        } catch (e: IllegalStateException) {
            Log.error(TAG, "palm detection failed", e)
            null
        } catch (e: IllegalArgumentException) {
            Log.error(TAG, "palm detection failed", e)
            null
        } finally {
            if (!upright.isRecycled) upright.recycle()
        }

    private fun detectLocked(
        upright: Bitmap,
        rotationDegrees: Int,
        nowMs: Long,
    ): com.vayunmathur.camera.domain.PalmGestureSnapshot? {
        if (closed) return null
        if (rotationDegrees != lastRotationDegrees) {
            lastRotationDegrees = rotationDegrees
            stateMachine.reset()
        }
        val det = ensureDetectorLocked()
        if (det == null || !det.isAvailable) {
            stateMachine.reset()
            return null
        }
        val observations =
            det.detect(upright).map { palm ->
                PalmObservation(
                    score = palm.score,
                    centerX = palm.centerX,
                    centerY = palm.centerY,
                    palmPx = palm.palmPx,
                    handSize = palm.handSize,
                    upright = palm.upright,
                    isOpenPalm = palm.isOpenPalm,
                )
            }
        return stateMachine.onFrame(nowMs, observations, busy = isBusy())
    }

    private fun ensureDetectorLocked(): PalmDetector? {
        if (!detectorLoaded) {
            detectorLoaded = true
            detector =
                try {
                    PalmDetector(appContext)
                } catch (e: LinkageError) {
                    Log.error(TAG, "PalmDetector unavailable", e)
                    null
                }
        }
        return detector
    }

    private fun downscaleIfNeeded(
        src: Bitmap,
        maxSide: Int,
    ): Bitmap {
        val max = maxOf(src.width, src.height)
        if (max <= maxSide) return src
        val scale = maxSide.toFloat() / max
        val newW = (src.width * scale).toInt().coerceAtLeast(1)
        val newH = (src.height * scale).toInt().coerceAtLeast(1)
        return src.scale(newW, newH, false)
    }

    private fun orientUpright(
        src: Bitmap,
        rotationDegrees: Int,
        frontFacing: Boolean,
    ): Bitmap {
        if (rotationDegrees == 0 && !frontFacing) return src
        val matrix = Matrix()
        matrix.postRotate(rotationDegrees.toFloat())
        if (frontFacing) matrix.postScale(-1f, 1f)
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, false)
    }

    private companion object {
        const val TAG = "PalmGestureAnalyzer"
    }
}
