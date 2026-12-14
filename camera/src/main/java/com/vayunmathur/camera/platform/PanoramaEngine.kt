package com.vayunmathur.camera.platform

import com.vayunmathur.camera.domain.PanoInfo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import androidx.exifinterface.media.ExifInterface
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import com.vayunmathur.camera.data.MediaStoreSaver
import com.vayunmathur.camera.domain.PanoXmp
import com.vayunmathur.camera.domain.SphereOrientation
import com.vayunmathur.camera.domain.SphereWaypoints
import com.vayunmathur.camera.data.SafDocuments
import com.vayunmathur.camera.data.SaveTarget

/** Alignment state of one panorama guide dot. */
enum class GuideDotState {
    PENDING,
    ALIGNING,
    CAPTURING,
    CAPTURED
}

/** A panorama sweep target at a given angle and pitch. */
data class GuideDot(
    val index: Int,
    val targetAngle: Float,
    val targetPitch: Float = 0f,
    val state: GuideDotState
)


/**
 * Drives the panorama/photo-sphere sweep with a guide-dot system: the user aligns
 * the reticle to each target dot and a frame is captured when steady on it. Frames
 * are captured at full resolution, stored JPEG-compressed, and fed to the native
 * [StitchNative] Rust stitcher (OpenCV-free). Panorama and photo-sphere share the
 * exact same capture + stitch path; only the dot layout and GPano tag differ.
 */
class PanoramaEngine(private val context: Context) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val gyroscope = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    // Fused absolute orientation is preferred over gyro dead reckoning: pure
    // gyro integration drifts without bound over a multi-minute sphere sweep
    // (an uncalibrated Xiaomi gyro bias of ~0.5°/s is ~30° by the last row),
    // which misplaces every guide dot after the first ring and feeds the
    // stitcher gyro angles that no longer match the frames.
    private val rotationVector = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        ?: sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
    private val accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val magnetometer = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

    /** Which sensor family currently drives heading/pitch. */
    private enum class TrackingSource { FUSED, GYRO, ACCEL_MAG, NONE }

    private var trackingSource = TrackingSource.NONE
    /** Sweep-start orientation (row-major 3x3) for fused tracking; null until seeded. */
    private var fusedReference: FloatArray? = null
    private var fusedMatrix = FloatArray(9)
    private var lastAccel: FloatArray? = null
    private var lastMag: FloatArray? = null
    private var prevFusedYaw = 0f
    private var prevFusedPitch = 0f
    private var prevFusedTimestamp = 0L

    private val _isSweeping = MutableStateFlow(false)
    val isSweeping = _isSweeping.asStateFlow()

    private val _isStitching = MutableStateFlow(false)
    val isStitching = _isStitching.asStateFlow()

    private val _frameCount = MutableStateFlow(0)
    val frameCount = _frameCount.asStateFlow()

    private val _sweepAngle = MutableStateFlow(0f)
    val sweepAngle = _sweepAngle.asStateFlow()

    private val _guideDots = MutableStateFlow<List<GuideDot>>(emptyList())
    val guideDots: StateFlow<List<GuideDot>> = _guideDots.asStateFlow()

    private val _currentAngle = MutableStateFlow(0f)
    val currentAngle: StateFlow<Float> = _currentAngle.asStateFlow()

    private val _currentPitch = MutableStateFlow(0f)
    val currentPitch: StateFlow<Float> = _currentPitch.asStateFlow()

    private val _sweepDirection = MutableStateFlow(0)
    val sweepDirection: StateFlow<Int> = _sweepDirection.asStateFlow()

    private var nativeHandle: Long = 0L
    private val capturedFrames = mutableListOf<ByteArray>()
    private var accumulatedAngle = 0f
    private var accumulatedPitch = 0f
    private var accumulatedRoll = 0f
    private var lastTimestamp = 0L
    private var angularVelocity = 0f
    private var pitchVelocity = 0f

    private var sphereMode = false

    /**
     * Latest analysis frame for panorama capture, with the sensor rotation (degrees) needed
     * to upright it. Delivered every frame by the analyzer; only the newest is kept — the
     * setter recycles any undelivered previous bitmap so a sweep doesn't leak one per frame.
     * All access is under [frameLock]: the analyzer writes on the main executor while
     * captureFrame() reads on the sensor thread, so an unsynchronized recycle would
     * use-after-free the bitmap mid-compress.
     */
    private val frameLock = Any()
    private var _latestFrame: Bitmap? = null
    private var _latestFrameRotation: Int = 0
    var latestFrame: Bitmap?
        get() = synchronized(frameLock) { _latestFrame }
        set(value) = synchronized(frameLock) {
            val old = _latestFrame
            _latestFrame = value
            if (old !== value && old != null && !old.isRecycled) {
                try {
                    old.recycle()
                } catch (e: IllegalStateException) {
                    Log.dev("PanoramaEngine", "old latestFrame recycle failed", e)
                }
            }
        }
    var latestFrameRotation: Int
        get() = synchronized(frameLock) { _latestFrameRotation }
        set(value) = synchronized(frameLock) { _latestFrameRotation = value }

    /** Atomically publishes one analyzer frame plus its rotation. */
    fun offerFrame(frame: Bitmap?, rotation: Int) = synchronized(frameLock) {
        val old = _latestFrame
        _latestFrame = frame
        _latestFrameRotation = rotation
        if (old !== frame && old != null && !old.isRecycled) {
            try {
                old.recycle()
            } catch (e: IllegalStateException) {
                Log.dev("PanoramaEngine", "replaced frame recycle failed", e)
            }
        }
    }

    /** Atomically takes ownership of the pending frame (clearing the slot); caller must recycle. */
    fun takeFrame(): Pair<Bitmap?, Int> = synchronized(frameLock) {
        val f = _latestFrame
        val r = _latestFrameRotation
        _latestFrame = null
        f to r
    }

    /**
     * Invoked once when a sweep auto-completes (all guide dots captured, or a flat
     * panorama reaches its angular limit). The owner runs stitch + save.
     */
    var onSweepComplete: (() -> Unit)? = null

    /** Sweep thresholds and capture constants for the panorama engine. */
    companion object {
        /** Sweep-direction detection threshold. */
        private const val SWEEP_DIRECTION_MIN_ANGLE = 10f
        private const val FULL_CIRCLE_DEGREES_INT = 360

        // Frames are captured at full analysis resolution and stored
        // JPEG-compressed (decoded one at a time by the native stitcher).
        private const val JPEG_QUALITY = 92
        // A frame is captured when the reticle is within this of a dot and steady.
        private const val ALIGNMENT_THRESHOLD_DEGREES = 3f
        private const val PITCH_THRESHOLD_DEGREES = 5f
        private const val MAX_VELOCITY_DPS = 30f
        /** |pitch| at or beyond this is a pole (zenith/nadir) target. */
        private const val POLE_PITCH_DEGREES = 90f
        // Safety auto-finish once a flat panorama has swept a full circle (+ margin).
        private const val PANO_MAX_ANGLE = 380f
    }

    /**
     * Starts a sweep. [hFovDeg]/[vFovDeg] are the upright capture frame's
     * field of view (from the active lens; defaults assume a typical 1x wide
     * lens) — sphere waypoints are spaced from them at
     * [SphereWaypoints.OVERLAP_FRACTION] overlap, and [focalOverWidth] seeds
     * the stitcher's focal estimate with the real lens intrinsics.
     */
    fun startSweep(
        fullSphere: Boolean = false,
        hFovDeg: Float = SphereWaypoints.DEFAULT_H_FOV_DEG,
        vFovDeg: Float = SphereWaypoints.DEFAULT_V_FOV_DEG,
        focalOverWidth: Float = SphereWaypoints.focalOverWidth(hFovDeg),
    ) {
        sphereMode = fullSphere
        accumulatedAngle = 0f
        accumulatedPitch = 0f
        accumulatedRoll = 0f
        lastTimestamp = 0L
        angularVelocity = 0f
        pitchVelocity = 0f
        fusedReference = null
        lastAccel = null
        lastMag = null
        prevFusedTimestamp = 0L
        prevFusedYaw = 0f
        prevFusedPitch = 0f
        _frameCount.value = 0
        _sweepAngle.value = 0f
        _sweepDirection.value = 0
        _currentAngle.value = 0f
        _currentPitch.value = 0f

        // Guide-dot layout: an FOV-derived full-sphere grid (pitch rows whose
        // frame edges reach the poles) or a full horizontal ring.
        val dots = if (fullSphere) {
            SphereWaypoints.generate(hFovDeg, vFovDeg).mapIndexed { idx, wp ->
                GuideDot(
                    idx,
                    wp.yawDeg,
                    wp.pitchDeg,
                    if (idx == 0) GuideDotState.CAPTURING else GuideDotState.PENDING
                )
            }
        } else {
            // Full horizontal ring: 12 dots every 30° around the whole circle.
            (0 until 12).map { i ->
                GuideDot(i, i * 30f, 0f, if (i == 0) GuideDotState.CAPTURING else GuideDotState.PENDING)
            }
        }
        _guideDots.value = dots

        if (nativeHandle != 0L && StitchNative.isAvailable) StitchNative.free(nativeHandle)
        nativeHandle = if (StitchNative.isAvailable) {
            StitchNative.newSession(fullSphere, focalOverWidth)
        } else {
            0L
        }
        capturedFrames.clear()

        // Seed with the starting frame, but only mark dot 0 captured if a frame was actually
        // available: the analyzer may not have delivered one yet, and marking it captured with
        // zero frames produced an empty sweep that could never complete.
        captureFrame()
        if (_frameCount.value > 0) {
            updateDotState(0, GuideDotState.CAPTURED)
        }

        _isSweeping.value = true
        // Sensor selection, best first: fused rotation vector (absolute,
        // drift-free) -> gyro dead reckoning -> accelerometer+magnetometer
        // fusion. The old code registered the gyroscope only, so a device
        // without one silently never advanced the sweep.
        trackingSource = when {
            rotationVector != null -> {
                sensorManager.registerListener(this, rotationVector, SensorManager.SENSOR_DELAY_GAME)
                TrackingSource.FUSED
            }
            gyroscope != null -> {
                sensorManager.registerListener(this, gyroscope, SensorManager.SENSOR_DELAY_GAME)
                TrackingSource.GYRO
            }
            accelerometer != null && magnetometer != null -> {
                sensorManager.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_GAME)
                sensorManager.registerListener(this, magnetometer, SensorManager.SENSOR_DELAY_GAME)
                TrackingSource.ACCEL_MAG
            }
            else -> {
                Log.error("PanoramaEngine", "no orientation sensor available; sweep cannot track")
                TrackingSource.NONE
            }
        }
    }

    fun stopSweep() {
        _isSweeping.value = false
        sensorManager.unregisterListener(this)
    }

    private fun captureFrame(): Boolean {
        // Takes ownership of the pending analyzer frame (clearing the slot); the source bitmap
        // is always consumed here — either compressed to JPEG bytes or recycled on failure.
        val (frame, rotation) = takeFrame()
        if (frame == null) return false
        try {
            if (frame.isRecycled || frame.width <= 0 || frame.height <= 0) return false
            val handle = nativeHandle
            if (handle == 0L) return false
            // Upright the sensor-oriented frame with the rotation the analyzer reported for it
            // (instead of the old hardcoded 90° that sideways-stitched landscape sensors), then
            // JPEG-compress for storage: frames are decoded on demand by the native stitcher,
            // one at a time, so a long high-resolution sweep stays memory-bounded.
            val rotated = uprightFrame(frame, rotation) ?: return false
            val jpeg = compressFrame(frame, rotated) ?: return false
            // Keep the same JPEG bytes the native registrar receives, so the GPU
            // compositor can decode kept frames into textures by capture index.
            capturedFrames.add(jpeg)
            StitchNative.addFrame(handle, jpeg, accumulatedAngle, accumulatedPitch, accumulatedRoll)
            _frameCount.value = _frameCount.value + 1
            return true
        } finally {
            // The analyzer hands off ownership; either the rotated copy above survives as JPEG
            // bytes or nothing does — the source bitmap is always consumed here.
            try {
                frame.recycle()
            } catch (e: IllegalStateException) {
                Log.dev("PanoramaEngine", "captured frame recycle failed", e)
            }
        }
    }

    /** Rotates the sensor-oriented frame upright; null when rotation fails. */
    private fun uprightFrame(frame: Bitmap, rotation: Int): Bitmap? {
        val normalized = ((rotation % FULL_CIRCLE_DEGREES_INT) + FULL_CIRCLE_DEGREES_INT) %
            FULL_CIRCLE_DEGREES_INT
        if (normalized == 0) return frame
        val rotMatrix = Matrix().apply { postRotate(normalized.toFloat()) }
        return try {
            Bitmap.createBitmap(frame, 0, 0, frame.width, frame.height, rotMatrix, true)
        } catch (e: IllegalArgumentException) {
            Log.debug("PanoramaEngine", "uprightFrame rotation failed", e)
            null
        } catch (e: IllegalStateException) {
            Log.debug("PanoramaEngine", "uprightFrame rotation failed", e)
            null
        }
    }

    /** JPEG-compresses the upright frame; null when compression fails or is empty. */
    private fun compressFrame(frame: Bitmap, rotated: Bitmap): ByteArray? {
        val baos = ByteArrayOutputStream()
        val ok = try {
            rotated.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, baos)
        } catch (e: IllegalStateException) {
            Log.debug("PanoramaEngine", "compressFrame failed", e)
            false
        }
        if (rotated !== frame) {
            try {
                rotated.recycle()
            } catch (e: IllegalStateException) {
                Log.dev("PanoramaEngine", "rotated frame recycle failed", e)
            }
        }
        if (!ok) return null
        val jpeg = baos.toByteArray()
        if (jpeg.isEmpty()) return null
        return jpeg
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!_isSweeping.value) return
        when (event.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR, Sensor.TYPE_GAME_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(fusedMatrix, event.values)
                onFusedOrientation(event.timestamp)
            }
            Sensor.TYPE_ACCELEROMETER -> {
                lastAccel = event.values.copyOf()
                tryAccelMagOrientation(event.timestamp)
            }
            Sensor.TYPE_MAGNETIC_FIELD -> {
                lastMag = event.values.copyOf()
                tryAccelMagOrientation(event.timestamp)
            }
            Sensor.TYPE_GYROSCOPE -> onGyroEvent(event)
            else -> Unit
        }
    }

    /** Gyro dead reckoning (fallback when no fused orientation sensor exists). */
    private fun onGyroEvent(event: SensorEvent) {
        val timestamp = event.timestamp
        if (lastTimestamp != 0L) {
            val dt = (timestamp - lastTimestamp) / 1_000_000_000f
            val pitchRate = Math.toDegrees(event.values[0].toDouble()).toFloat()
            val yawRate = -Math.toDegrees(event.values[1].toDouble()).toFloat()
            val rollRate = Math.toDegrees(event.values[2].toDouble()).toFloat()
            pitchVelocity = pitchRate
            angularVelocity = yawRate
            accumulatedPitch += pitchRate * dt
            accumulatedAngle += yawRate * dt
            accumulatedRoll += rollRate * dt
            _currentPitch.value = accumulatedPitch
            _currentAngle.value = accumulatedAngle
            _sweepAngle.value = Math.abs(accumulatedAngle)
            onOrientationUpdated()
        }
        lastTimestamp = timestamp
    }

    /** Accelerometer+magnetometer fusion fallback (no rotation vector, no gyro). */
    private fun tryAccelMagOrientation(timestamp: Long) {
        val accel = lastAccel ?: return
        val mag = lastMag ?: return
        // Fails near free fall or magnetic poles; the next event retries.
        if (!SensorManager.getRotationMatrix(fusedMatrix, null, accel, mag)) return
        onFusedOrientation(timestamp)
    }

    /**
     * Absolute heading/pitch from the fused orientation in [fusedMatrix],
     * relative to the sweep-start orientation. Unlike gyro integration this
     * cannot drift: every event re-derives the angle from the fused matrix.
     * Fused yaw wraps at ±180°; dot matching wraps differences, so the ring
     * still completes across the seam.
     */
    private fun onFusedOrientation(timestamp: Long) {
        val ref = fusedReference
        if (ref == null) {
            fusedReference = fusedMatrix.copyOf()
            prevFusedTimestamp = timestamp
            return
        }
        val rel = SphereOrientation.relativeRotation(ref, fusedMatrix)
        val (yawDeg, pitchDeg) = SphereOrientation.yawPitchDegrees(rel)
        // Same sign convention as the gyro path (angle grows with -omega_y),
        // so dots progress identically whichever sensor source is running.
        val newYaw = -yawDeg
        if (prevFusedTimestamp != 0L) {
            val dt = (timestamp - prevFusedTimestamp) / 1_000_000_000f
            if (dt > 0f) {
                angularVelocity = SphereOrientation.wrapDegrees(newYaw - prevFusedYaw) / dt
                pitchVelocity = (pitchDeg - prevFusedPitch) / dt
            }
        }
        prevFusedYaw = newYaw
        prevFusedPitch = pitchDeg
        prevFusedTimestamp = timestamp
        accumulatedAngle = newYaw
        accumulatedPitch = pitchDeg
        _currentPitch.value = accumulatedPitch
        _currentAngle.value = accumulatedAngle
        _sweepAngle.value = Math.abs(accumulatedAngle)
        onOrientationUpdated()
    }

    /** Dot-ring direction mirroring, alignment capture, and sweep completion. */
    private fun onOrientationUpdated() {
        // Mirror the dot ring to match the sweep direction (flat pano only).
        if (_sweepDirection.value == 0 && Math.abs(accumulatedAngle) > SWEEP_DIRECTION_MIN_ANGLE) {
            val dir = if (accumulatedAngle > 0) 1 else -1
            _sweepDirection.value = dir
            if (dir == -1 && !sphereMode) {
                _guideDots.value = _guideDots.value.map { it.copy(targetAngle = -it.targetAngle) }
            }
        }
        checkDotAlignment()
        val allCaptured = _guideDots.value.all { it.state == GuideDotState.CAPTURED }
        if (allCaptured || (!sphereMode && Math.abs(accumulatedAngle) > PANO_MAX_ANGLE)) {
            stopSweep()
            onSweepComplete?.invoke()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    /** Capture the frame for the nearest aligned, steady dot; update dot states. */
    private fun checkDotAlignment() {
        val dots = _guideDots.value
        val currentAng = accumulatedAngle
        var captured = false

        _guideDots.value = dots.map { dot ->
            if (dot.state == GuideDotState.CAPTURED) return@map dot

            // Pole dots (zenith/nadir) have no meaningful yaw: pointing
            // straight up or down captures them at any yaw, and the fused
            // yaw reading spins freely there, so neither the yaw offset nor
            // the yaw velocity may gate them.
            val isPole = Math.abs(dot.targetPitch) >= POLE_PITCH_DEGREES
            val angleDiff = if (isPole) {
                0f
            } else {
                Math.abs(SphereOrientation.wrapDegrees(currentAng - dot.targetAngle))
            }
            val pitchDiff = Math.abs(accumulatedPitch - dot.targetPitch)
            val withinCapture = angleDiff < ALIGNMENT_THRESHOLD_DEGREES && pitchDiff < PITCH_THRESHOLD_DEGREES
            val withinAligning = angleDiff < ALIGNMENT_THRESHOLD_DEGREES * 2 && pitchDiff < PITCH_THRESHOLD_DEGREES * 2
            val steadyEnough = (isPole || Math.abs(angularVelocity) < MAX_VELOCITY_DPS) &&
                Math.abs(pitchVelocity) < MAX_VELOCITY_DPS

            when {
                withinCapture && steadyEnough && !captured -> {
                    if (captureFrame()) {
                        captured = true
                        dot.copy(state = GuideDotState.CAPTURED)
                    } else {
                        dot.copy(state = GuideDotState.CAPTURING)
                    }
                }
                withinCapture -> dot.copy(state = GuideDotState.CAPTURING)
                withinAligning -> dot.copy(state = GuideDotState.ALIGNING)
                dot.state != GuideDotState.PENDING -> dot.copy(state = GuideDotState.PENDING)
                else -> dot
            }
        }
    }

    private fun updateDotState(index: Int, state: GuideDotState) {
        _guideDots.value = _guideDots.value.map {
            if (it.index == index) it.copy(state = state) else it
        }
    }

    /**
     * Produces the stitched panorama. Tries the GPU compositor first (Rust
     * registration → [GpuStitcher] warp+blend), falling back to the full Rust
     * CPU stitcher if registration, EGL/GLES, or GPU compositing fails. Returns
     * the JPEG bytes plus GPano geometry, or null.
     */
    suspend fun stitch(): Pair<ByteArray, PanoInfo>? {
        val handle = nativeHandle
        if (handle == 0L || _frameCount.value < 2) {
            Log.status("PanoramaEngine", "stitch skipped: handle=$handle frames=${_frameCount.value}")
            return null
        }
        _isStitching.value = true
        return withContext(Dispatchers.IO) {
            try {
                Log.status("PanoramaEngine", "stitch start: frames=${_frameCount.value} sphere=$sphereMode")
                val gpu = gpuStitch(handle)
                if (gpu != null) {
                    gpu
                } else {
                    Log.status("PanoramaEngine", "GPU path failed; falling back to CPU stitch")
                    cpuStitch(handle)
                }
            } catch (e: IllegalStateException) {
                Log.error("PanoramaEngine", "GPU stitch threw; falling back to CPU", e)
                try {
                    cpuStitch(handle)
                } catch (e2: IllegalStateException) {
                    Log.error("PanoramaEngine", "CPU stitch also failed", e2)
                    null
                } catch (e2: IllegalArgumentException) {
                    Log.error("PanoramaEngine", "CPU stitch also failed", e2)
                    null
                }
            } catch (e: IllegalArgumentException) {
                Log.error("PanoramaEngine", "GPU stitch threw; falling back to CPU", e)
                try {
                    cpuStitch(handle)
                } catch (e2: IllegalStateException) {
                    Log.error("PanoramaEngine", "CPU stitch also failed", e2)
                    null
                } catch (e2: IllegalArgumentException) {
                    Log.error("PanoramaEngine", "CPU stitch also failed", e2)
                    null
                }
            } finally {
                _isStitching.value = false
            }
        }
    }

    /** GPU path: Rust registration blob → [GpuStitcher] → JPEG. Null on any failure. */
    private fun gpuStitch(handle: Long): Pair<ByteArray, PanoInfo>? {
        val t0 = System.currentTimeMillis()
        val blob = StitchNative.estimate(handle)
        if (blob == null) {
            Log.status("PanoramaEngine", "estimate returned null (registration failed)")
            return null
        }
        val estimate = GpuStitcher.parseEstimate(blob)
        if (estimate == null) {
            Log.status("PanoramaEngine", "parseEstimate returned null (bad blob, ${blob.size} bytes)")
            return null
        }
        val tReg = System.currentTimeMillis()
        Log.status(
            "PanoramaEngine",
            "estimate ok in ${tReg - t0}ms: " +
                "canvas=${estimate.canvasW}x${estimate.canvasH} " +
                "cams=${estimate.cams.size} frames=${capturedFrames.size}"
        )
        val result = GpuStitcher.composite(estimate, capturedFrames, fullSphere = sphereMode)
        if (result == null) {
            Log.status("PanoramaEngine", "GpuStitcher.composite returned null")
            return null
        }
        val tComp = System.currentTimeMillis()

        val baos = ByteArrayOutputStream()
        val ok = result.bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, baos)
        val cw = result.bitmap.width
        val ch = result.bitmap.height
        result.bitmap.recycle()
        if (!ok || cw <= 0 || ch <= 0) return null

        val info = PanoInfo(
            projectionType = if (sphereMode) "equirectangular" else "cylindrical",
            fullWidth = result.fullWidth,
            fullHeight = result.fullHeight,
            croppedWidth = cw,
            croppedHeight = ch,
            croppedLeft = result.croppedLeft,
            croppedTop = result.croppedTop,
        )
        Log.status(
            "PanoramaEngine",
            "GPU stitch: estimate=${tReg - t0}ms composite=${tComp - tReg}ms -> ${cw}x$ch"
        )
        return Pair(baos.toByteArray(), info)
    }

    /** CPU fallback: the full Rust stitcher. */
    private fun cpuStitch(handle: Long): Pair<ByteArray, PanoInfo>? {
        val t0 = System.currentTimeMillis()
        val jpeg = StitchNative.stitch(handle)
        if (jpeg == null) {
            Log.error("PanoramaEngine", "CPU stitch returned null (registration/stitch failed)")
            return null
        }
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, opts)
        val w = opts.outWidth
        val h = opts.outHeight
        if (w <= 0 || h <= 0) return null
        Log.status("PanoramaEngine", "CPU stitch ok in ${System.currentTimeMillis() - t0}ms -> ${w}x$h")
        val info = PanoInfo(
            projectionType = if (sphereMode) "equirectangular" else "cylindrical",
            fullWidth = w,
            fullHeight = h,
            croppedWidth = w,
            croppedHeight = h,
            croppedLeft = 0,
            croppedTop = 0,
        )
        return Pair(jpeg, info)
    }

    fun saveToMediaStore(
        jpeg: ByteArray,
        info: PanoInfo,
        saveTarget: SaveTarget = SaveTarget.MediaStoreDefault,
        gpsLocation: Location? = null,
    ): android.net.Uri? {
        val prefix = if (sphereMode) "SPHERE" else "PANO"
        val name = "${prefix}_${MediaStoreSaver.timestamp()}.jpg"
        val tagged = PanoXmp.injectXmp(jpeg, PanoXmp.buildGPanoXmp(info))
        // Geotag exactly like every other still (see CameraCaptureProcessing):
        // the caller passes the capture-time fix only when the location
        // setting is on, so an off setting keeps the stitched bytes untouched.
        val stamped = if (gpsLocation != null) stampJpegGps(tagged, gpsLocation) else tagged
        val treeUri = (saveTarget as? SaveTarget.SafTree)?.treeUri
        if (treeUri != null) {
            val doc = SafDocuments.createImageDoc(context.contentResolver, treeUri, name)
            if (doc != null) {
                MediaStoreSaver.saveJpegBytesToUri(context.contentResolver, doc, stamped)?.let { uri ->
                    Log.status("PanoramaEngine", "Saved $prefix to $uri ${stamped.size} bytes")
                    return uri
                }
                runCatching { android.provider.DocumentsContract.deleteDocument(context.contentResolver, doc) }
                Log.status("PanoramaEngine", "SAF save failed for $prefix; using MediaStore")
            }
        }
        val contentValues = MediaStoreSaver.imageValues(name)
        return MediaStoreSaver.saveJpegBytes(context.contentResolver, contentValues, stamped).also { uri ->
            if (uri == null) {
                Log.error("PanoramaEngine", "MediaStore save failed for $prefix")
            } else {
                Log.status("PanoramaEngine", "Saved $prefix to $uri ${stamped.size} bytes")
            }
        }
    }

    /**
     * Returns [jpeg] with GPS EXIF from [location] (the GPano XMP segment
     * already injected is preserved). On any failure the original bytes are
     * returned: a pano is never lost over a geotag. Blocking (temp-file I/O):
     * call off the main thread.
     */
    internal fun stampJpegGps(
        jpeg: ByteArray,
        location: Location,
    ): ByteArray {
        var tmp: java.io.File? = null
        return try {
            tmp = java.io.File.createTempFile("pano_gps_", ".jpg", context.cacheDir)
            tmp.writeBytes(jpeg)
            val exif = ExifInterface(tmp.absolutePath)
            exif.setGpsInfo(location)
            exif.saveAttributes()
            tmp.readBytes()
        } catch (e: java.io.IOException) {
            Log.status("PanoramaEngine", "Failed to stamp GPS on panorama", e)
            jpeg
        } catch (e: SecurityException) {
            Log.status("PanoramaEngine", "Failed to stamp GPS on panorama", e)
            jpeg
        } finally {
            try {
                tmp?.delete()
            } catch (e: SecurityException) {
                Log.dev("PanoramaEngine", "Failed to delete temp pano GPS file", e)
            }
        }
    }

    fun reset() {
        if (nativeHandle != 0L && StitchNative.isAvailable) StitchNative.free(nativeHandle)
        nativeHandle = 0L
        capturedFrames.clear()
        _frameCount.value = 0
        _sweepAngle.value = 0f
        _isSweeping.value = false
        _isStitching.value = false
        _currentAngle.value = 0f
        _currentPitch.value = 0f
        _sweepDirection.value = 0
        _guideDots.value = emptyList()
        accumulatedPitch = 0f
        accumulatedRoll = 0f
        pitchVelocity = 0f
        // takeFrame() takes ownership; recycle whatever the analyzer left pending.
        val (pending, _) = takeFrame()
        if (pending != null && !pending.isRecycled) {
            try {
                pending.recycle()
            } catch (e: IllegalStateException) {
                Log.dev("PanoramaEngine", "pending frame recycle failed on reset", e)
            }
        }
    }
}
