package com.vayunmathur.measure.platform.vio

import com.vayunmathur.library.log.Log
import com.vayunmathur.measure.data.model.TrackingQuality
import com.vayunmathur.measure.domain.FittedPlane
import com.vayunmathur.measure.domain.HitCandidate
import com.vayunmathur.measure.domain.HitKind
import com.vayunmathur.measure.domain.PlaneClass
import com.vayunmathur.measure.domain.Pose3
import com.vayunmathur.measure.domain.Vec3
import com.vayunmathur.measure.domain.chainPose
import com.vayunmathur.measure.domain.estimateScale
import com.vayunmathur.measure.domain.gravityClass
import com.vayunmathur.measure.domain.project
import com.vayunmathur.measure.domain.projectionMatrix
import com.vayunmathur.measure.domain.ransacPlane
import com.vayunmathur.measure.domain.reprojectionErrorPx
import com.vayunmathur.measure.domain.rotate3
import com.vayunmathur.measure.domain.solveCameraCentre
import com.vayunmathur.measure.domain.triangulate
import com.vayunmathur.measure.platform.Intrinsics
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Per-frame result the analyzer forwards to the ViewModel. */
data class VioFrameResult(
    val quality: TrackingQuality,
    val hasPlane: Boolean,
    val trackedFeatures: Int,
    val landmarkCount: Int,
    val scaleConfidence: Double,
)

/** One triangulated landmark, in visual (scale-free) world units. */
private data class Landmark(
    val id: Long,
    val position: Vec3,
    var observations: Int,
    val birthFrame: Int = 0,
)

/** One triangulated keyframe correspondence carrying its resolved keyframe pixel. */
private data class TriangulatedPair(
    val pair: CvPair,
    val kfPoint: Pair<Double, Double>,
    val world: Vec3,
)

/**
 * Visual-inertial tracker behind the AR measurement flow.
 *
 * Pipeline per analysis frame (all on the camera executor thread): the
 * in-tree Rust CV core (`measure_cv`, see [MeasureCvNative]) detects
 * Shi-Tomasi corners, tracks them with pyramidal Lucas-Kanade plus a
 * forward-backward consistency check, and recovers frame-to-frame
 * motion from an essential matrix (normalised eight-point + RANSAC +
 * cheirality); that pose is chained into a world pose here. Landmarks
 * by DLT triangulation between keyframes (reprojection and parallax
 * filtered, math in `domain/VioMath`); the dominant surface by RANSAC
 * plane fit; and metric scale by aligning visual displacements with
 * double-integrated IMU displacement windows.
 *
 * Mutable Kotlin state is guarded by [stateLock] so UI-thread queries
 * ([centreCandidates], [projectPoints]) and [reset] cannot race with
 * the CameraX analyzer thread. The native JNI frame call runs outside
 * [stateLock] so the main thread never waits on Rust CV work.
 */
class VioEngine(
    private val intrinsics: Intrinsics,
    /** Actual analysis-frame size the intrinsics were resolved for (0 = unknown). */
    val frameWidth: Int = 0,
    val frameHeight: Int = 0,
    /** Clockwise rotation of the analysis frames vs the display (from ImageProxy). */
    private val rotationDegrees: Int = 0,
) {
    /** Native-engine availability and per-frame tuning constants for [VioEngine]. */
    companion object {
        /** True when the in-tree Rust CV library loaded on this device/host. */
        val available: Boolean
            get() = MeasureCvNative.available

        private const val VALUES_PER_POINT = 3
        private const val IMU_SAMPLE_STRIDE = 7
        private const val IMU_GYRO_OFFSET = 1
        private const val IMU_ACCEL_OFFSET = 4
        private const val DIAGNOSTIC_LOG_INTERVAL = 30
        private const val INITIALISING_FRAME_WINDOW = 30
        private const val MATURE_OBSERVATIONS = 4
        private const val PRE_SOLVE_PURGE_DELAY_FRAMES = 20
        private const val KEYFRAME_BA_ITERATIONS = 3
        private const val NORM_EPS = 1e-12
        private const val MIN_TRACKED_FOR_POSE = 15
        private const val GOOD_TRACKED = 40
        private const val GOOD_LANDMARKS = 20
        private const val KEYFRAME_PARALLAX_PX = 14.0
        private const val MAX_REPROJECTION_PX = 2.0
        private const val SCALE_CONFIDENCE_MIN = 0.6
        private const val SCALE_WINDOWS_MIN = 4
        private const val MAX_LANDMARKS = 400
        private const val MIN_LANDMARKS_FOR_CENTRE = 12
        private const val LOST_AFTER_FAILURES = 3
        private const val PLANE_EXTENT_MARGIN_M = 0.5
        private const val MIN_LANDMARK_SEPARATION = 0.01
        private const val MAX_SCALE_WINDOWS = 6
        private const val MIN_LANDMARKS_FOR_PLANE = 12
        const val TAG = "MeasureCv"
    }

    private val stateLock = Any()
    private val closed = AtomicBoolean(false)

    private val cameraMatrix =
        doubleArrayOf(
            intrinsics.fx,
            0.0,
            intrinsics.cx,
            0.0,
            intrinsics.fy,
            intrinsics.cy,
            0.0,
            0.0,
            1.0,
        )

    /** Rust CV session handle; 0 when the native library is unavailable. */
    private val nativeHandle: Long =
        if (available) {
            MeasureCvNative.createSession(intrinsics.fx, intrinsics.fy, intrinsics.cx, intrinsics.cy)
        } else {
            0L
        }

    private var worldFromCam: Pose3 = Pose3.identity()
    private var keyframePose: Pose3? = null

    /** Keyframe points by stable feature id (see CvPair.id). */
    private var keyframePoints: Map<Long, Pair<Double, Double>> = emptyMap()
    private var keyframeTimeNs: Long = 0L

    private val landmarks = ArrayList<Landmark>()
    private val landmarkById = HashMap<Long, Landmark>()
    private var plane: FittedPlane? = null
    private var planeExtentM: Double = 0.0

    private var scale: Double? = null
    private var scaleConfidence: Double = 0.0
    private val visualWindows = ArrayList<Vec3>()
    private val imuWindows = ArrayList<Vec3>()
    private var lastKeyframeCentre: Vec3? = null

    /** Gravity-up in world coordinates, seeded from the first accelerometer window. */
    private var worldUp: Vec3 = Vec3(0.0, 1.0, 0.0)
    private var upSeeded = false

    private val imu = ImuIntegrator()
    private var consecutiveFailures = 0
    private var framesSeen = 0

    @Volatile private var lastQuality: TrackingQuality = TrackingQuality.Initialising

    /**
     * Device->camera rotation for the accel/gyro axes, as a row-major 3x3:
     * `Rz(-rotation) * diag(1, -1, -1)`.
     */
    private val deviceToCameraR: DoubleArray =
        run {
            val theta = Math.toRadians(-rotationDegrees.toDouble())
            val c = cos(theta)
            val s = sin(theta)
            doubleArrayOf(c, s, 0.0, s, -c, 0.0, 0.0, 0.0, -1.0)
        }

    /** Feed the packed IMU batch (`[tNs, gx, gy, gz, ax, ay, az]` per sample). */
    fun pushImu(packed: DoubleArray) {
        val r = deviceToCameraR
        var i = 0
        while (i + IMU_SAMPLE_STRIDE <= packed.size) {
            rotateSampleTripleInPlace(packed, i + IMU_GYRO_OFFSET, r)
            rotateSampleTripleInPlace(packed, i + IMU_ACCEL_OFFSET, r)
            i += IMU_SAMPLE_STRIDE
        }
        synchronized(stateLock) {
            imu.push(packed)
            if (!upSeeded) {
                imu.meanAccelCam()?.let { a ->
                    val len = sqrt(a.x * a.x + a.y * a.y + a.z * a.z)
                    if (len > 1.0) {
                        worldUp = Vec3(-a.x / len, -a.y / len, -a.z / len)
                        upSeeded = true
                    }
                }
            }
        }
    }

    fun processFrame(
        yPlane: ByteArray,
        width: Int,
        height: Int,
        rowStride: Int,
        timestampNs: Long,
    ): VioFrameResult {
        val flow =
            if (closed.get()) null else MeasureCvNative.processFrame(nativeHandle, yPlane, width, height, rowStride)
        return synchronized(stateLock) {
            framesSeen++
            processFlow(flow, width, height, rowStride, timestampNs)
        }
    }

    /**
     * Direct-buffer overload: the CameraX Y plane is de-strided natively
     * from its own address, with no per-frame Kotlin copy of the plane.
     */
    fun processFrame(
        yPlane: ByteBuffer,
        width: Int,
        height: Int,
        rowStride: Int,
        timestampNs: Long,
    ): VioFrameResult {
        val flow =
            if (closed.get()) null else MeasureCvNative.processFrame(nativeHandle, yPlane, width, height, rowStride)
        return synchronized(stateLock) {
            framesSeen++
            processFlow(flow, width, height, rowStride, timestampNs)
        }
    }

    private fun processFlow(
        flowOrNull: CvFrameFlow?,
        width: Int,
        height: Int,
        rowStride: Int,
        timestampNs: Long,
    ): VioFrameResult {
        val flow =
            flowOrNull ?: run {
                if (framesSeen % DIAGNOSTIC_LOG_INTERVAL == 1) {
                    Log.dev(TAG, "frame=$framesSeen native=null handle=$nativeHandle avail=$available")
                }
                return trackingFailure(0)
            }
        logFrameDiagnostics(flow, width, height, rowStride)
        if (flow.firstFrame) return result(TrackingQuality.Initialising, flow.pointCount)
        if (flow.pairs.size < MIN_TRACKED_FOR_POSE) return trackingFailure(flow.pairs.size)
        val rel = flow.pose ?: return trackingFailure(flow.pairs.size, allowInitialising = false)

        consecutiveFailures = 0
        worldFromCam = chainPose(worldFromCam, rel)
        solveCentreAgainstMap(flow.pairs)
        updateKeyframes(flow.pairs, timestampNs)

        val trackedCount = flow.pairs.size
        val q =
            when {
                scale == null -> TrackingQuality.Initialising
                trackedCount >= GOOD_TRACKED && landmarks.size >= GOOD_LANDMARKS -> TrackingQuality.Good
                else -> TrackingQuality.Limited
            }
        return result(q, trackedCount)
    }

    private fun logFrameDiagnostics(
        flow: CvFrameFlow,
        width: Int,
        height: Int,
        rowStride: Int,
    ) {
        if (framesSeen % DIAGNOSTIC_LOG_INTERVAL != 1 && !flow.firstFrame) return
        Log.dev(
            TAG,
            "frame=$framesSeen ${width}x$height stride=$rowStride first=${flow.firstFrame} " +
                "seeded=${flow.seeded} cornersNext=${flow.pointCount} fwdOk=${flow.forwardOk} " +
                "fb=${flow.fbSurvivors} pairs=${flow.pairs.size} ransac=${flow.ransacInliers} " +
                "pose=${flow.pose != null} landmarks=${landmarks.size} scaleConf=$scaleConfidence scale=$scale",
        )
    }

    private fun solveCentreAgainstMap(pairs: List<CvPair>) {
        if (landmarks.size < MIN_LANDMARKS_FOR_CENTRE) return
        val matched =
            pairs.mapNotNull { pair ->
                val lm = landmarkById[pair.id] ?: return@mapNotNull null
                lm.observations++
                lm to pair
            }
        val mature = matched.filter { it.first.observations >= MATURE_OBSERVATIONS }
        val use = if (mature.size >= MIN_LANDMARKS_FOR_CENTRE) mature else matched
        val observations =
            use.map { (lm, pair) ->
                lm.position to rotate3(worldFromCam.r, pixelBearing(intrinsics, pair.currX, pair.currY))
            }
        debugCentreAttempts++
        val solved = solveCameraCentre(observations) ?: return
        debugCentreSolves++
        if (centreSolveBirthFrame < 0) centreSolveBirthFrame = framesSeen
        purgePreSolveMapIfReady()
        if (framesSeen % DIAGNOSTIC_LOG_INTERVAL == 1) {
            Log.dev(TAG, "centre solve obs=${observations.size} chained=${worldFromCam.t} solved=$solved")
        }
        worldFromCam = Pose3(worldFromCam.r, solved)
    }

    private fun purgePreSolveMapIfReady() {
        if (preSolveMapPurged || framesSeen - centreSolveBirthFrame <= PRE_SOLVE_PURGE_DELAY_FRAMES) return
        preSolveMapPurged = true
        val before = landmarks.size
        landmarks.removeAll { it.birthFrame < centreSolveBirthFrame }
        landmarkById.clear()
        landmarks.forEach { landmarkById[it.id] = it }
        visualWindows.clear()
        imuWindows.clear()
        scale = null
        scaleConfidence = 0.0
        Log.dev(TAG, "map heal: purged ${before - landmarks.size} pre-solve landmarks")
    }

    private fun trackingFailure(
        trackedCount: Int,
        allowInitialising: Boolean = true,
    ): VioFrameResult {
        consecutiveFailures++
        val q =
            when {
                consecutiveFailures >= LOST_AFTER_FAILURES -> TrackingQuality.Lost
                allowInitialising && framesSeen < INITIALISING_FRAME_WINDOW -> TrackingQuality.Initialising
                else -> TrackingQuality.Limited
            }
        return result(q, trackedCount)
    }

    private fun updateKeyframes(
        pairs: List<CvPair>,
        timestampNs: Long,
    ) {
        val kf = keyframePose
        if (kf == null) {
            setKeyframe(pairs, timestampNs)
            return
        }
        val matched = pairs.filter { keyframePoints.containsKey(it.id) }
        if (matched.size < MIN_TRACKED_FOR_POSE) {
            debugReanchors++
            Log.dev(TAG, "keyframe re-anchor: only ${matched.size} kf features survive")
            setKeyframe(pairs, timestampNs)
        } else if (meanKeyframeFlow(matched, keyframePoints) >= KEYFRAME_PARALLAX_PX) {
            debugKeyframes++
            onKeyframe(kf, matched, timestampNs)
            setKeyframe(pairs, timestampNs)
        }
    }

    private fun result(
        quality: TrackingQuality,
        tracked: Int,
    ): VioFrameResult {
        lastQuality = quality
        return VioFrameResult(
            quality = quality,
            hasPlane = plane != null,
            trackedFeatures = tracked,
            landmarkCount = landmarks.size,
            scaleConfidence = scaleConfidence,
        )
    }

    /** Centre-ray hit candidates: landmarks plus the fitted-plane intersection. */
    fun centreCandidates(
        width: Int,
        height: Int,
    ): List<HitCandidate> =
        synchronized(stateLock) {
            val s = scale ?: return emptyList()
            val p = currentProjection()
            val centre = (width / 2.0) to (height / 2.0)
            val camCentre = worldFromCam.t
            val out = ArrayList<HitCandidate>()
            for (lm in landmarks) {
                val uv = project(p, lm.position) ?: continue
                val du = uv.first - centre.first
                val dv = uv.second - centre.second
                val angleDeg = Math.toDegrees(atan2(sqrt(du * du + dv * dv), intrinsics.fx))
                val distVisual = camCentre.distanceTo(lm.position)
                out +=
                    HitCandidate(
                        kind = HitKind.FeaturePoint,
                        position = lm.position * s,
                        distanceM = distVisual * s,
                        angularErrorDeg = angleDeg,
                    )
            }
            plane?.let { pl ->
                val dir = centreRayWorld()
                val hit = pl.intersectRay(camCentre, dir) ?: return@let
                if (hit.distanceTo(pl.point) <= planeExtentM) {
                    out +=
                        HitCandidate(
                            kind = HitKind.Plane,
                            position = hit * s,
                            distanceM = camCentre.distanceTo(hit) * s,
                            angularErrorDeg = 0.0,
                            normalDotUp =
                                abs(
                                    pl.normal.x * worldUp.x +
                                        pl.normal.y * worldUp.y +
                                        pl.normal.z * worldUp.z,
                                ),
                        )
                }
            }
            out
        }

    /**
     * Project metric world points to normalised screen coordinates
     * (`[nx, ny, visible]` per point), the contract the overlay consumes.
     * [width]/[height] are analysis-stream pixels.
     */
    fun projectPoints(
        world: DoubleArray,
        width: Double,
        height: Double,
    ): DoubleArray =
        synchronized(stateLock) {
            if (world.isEmpty() || width <= 0.0 || height <= 0.0) return DoubleArray(0)
            val s = scale ?: return DoubleArray(world.size / VALUES_PER_POINT * VALUES_PER_POINT)
            val p = currentProjection()
            val out = DoubleArray((world.size / VALUES_PER_POINT) * VALUES_PER_POINT)
            for (i in 0 until world.size / VALUES_PER_POINT) {
                val visual =
                    Vec3(
                        world[i * VALUES_PER_POINT] / s,
                        world[i * VALUES_PER_POINT + 1] / s,
                        world[i * VALUES_PER_POINT + 2] / s,
                    )
                val uv = project(p, visual)
                out[i * VALUES_PER_POINT] = (uv?.first ?: 0.0) / width
                out[i * VALUES_PER_POINT + 1] = (uv?.second ?: 0.0) / height
                out[i * VALUES_PER_POINT + 2] = if (uv != null) 1.0 else 0.0
            }
            out
        }

    /** Harness/diagnostics accessors: current world pose and locked scale. */
    internal fun debugPose(): Pose3 = synchronized(stateLock) { worldFromCam }

    internal fun debugScale(): Double? = synchronized(stateLock) { scale }

    internal var debugCentreSolves = 0
    internal var debugCentreAttempts = 0
    internal var debugKeyframes = 0
    internal var debugTriangulated = 0
    internal var debugReprojRejected = 0
    internal var debugReanchors = 0

    /** Frame of the first successful centre solve; -1 until then. */
    private var centreSolveBirthFrame = -1
    private var preSolveMapPurged = false

    /** Per-window (visualMag, imuMag) pairs feeding the scale estimator. */
    internal fun debugScaleWindows(): List<Pair<Double, Double>> =
        synchronized(stateLock) {
            visualWindows.zip(imuWindows) { v, m ->
                val vm = sqrt(v.x * v.x + v.y * v.y + v.z * v.z)
                val im = sqrt(m.x * m.x + m.y * m.y + m.z * m.z)
                vm to im
            }
        }

    fun reset() {
        if (!closed.get()) {
            MeasureCvNative.reset(nativeHandle)
        }
        synchronized(stateLock) {
            worldFromCam = Pose3.identity()
            keyframePose = null
            keyframePoints = emptyMap()
            landmarks.clear()
            landmarkById.clear()
            plane = null
            planeExtentM = 0.0
            scale = null
            scaleConfidence = 0.0
            visualWindows.clear()
            imuWindows.clear()
            lastKeyframeCentre = null
            imu.reset()
            consecutiveFailures = 0
            framesSeen = 0
            centreSolveBirthFrame = -1
            preSolveMapPurged = false
            debugCentreSolves = 0
            debugCentreAttempts = 0
            debugKeyframes = 0
            debugTriangulated = 0
            debugReprojRejected = 0
            debugReanchors = 0
            lastQuality = TrackingQuality.Initialising
        }
    }

    fun close() {
        if (closed.compareAndSet(false, true)) {
            MeasureCvNative.destroySession(nativeHandle)
        }
    }

    private fun onKeyframe(
        prevKfPose: Pose3,
        matched: List<CvPair>,
        timestampNs: Long,
    ) {
        val kfPoints = keyframePoints
        if (kfPoints.size < MIN_TRACKED_FOR_POSE || matched.size < MIN_TRACKED_FOR_POSE) return
        val (refinedPoseB, refinedWorld) = refineKeyframeWindow(prevKfPose, matched, kfPoints)
        worldFromCam = refinedPoseB
        val reprojRejected = matched.size - refinedWorld.size
        debugReprojRejected += reprojRejected
        val added = ingestRefinedLandmarks(refinedWorld)
        Log.dev(
            TAG,
            "keyframe kfPts=${kfPoints.size} matched=${matched.size} triangulated=$added " +
                "reprojRejected=$reprojRejected landmarks=${landmarks.size} plane=${plane != null}",
        )
        if (added > 0) refitPlane()
        updateScaleWindows(timestampNs)
    }

    private fun refineKeyframeWindow(
        prevKfPose: Pose3,
        matched: List<CvPair>,
        kfPoints: Map<Long, Pair<Double, Double>>,
    ): Pair<Pose3, List<TriangulatedPair>> {
        var poseA = prevKfPose
        var poseB = worldFromCam
        var refinedWorld: List<TriangulatedPair> = emptyList()
        repeat(KEYFRAME_BA_ITERATIONS) {
            val paR = projectionMatrix(cameraMatrix, poseA)
            val pbR = projectionMatrix(cameraMatrix, poseB)
            val tri =
                matched.mapNotNull { pair ->
                    val a = kfPoints[pair.id] ?: return@mapNotNull null
                    val b = pair.currX to pair.currY
                    val world = triangulate(paR, a, pbR, b) ?: return@mapNotNull null
                    val errA = reprojectionErrorPx(paR, world, a)
                    val errB = reprojectionErrorPx(pbR, world, b)
                    if (errA <= MAX_REPROJECTION_PX && errB <= MAX_REPROJECTION_PX) {
                        TriangulatedPair(pair, a, world)
                    } else {
                        null
                    }
                }
            refinedWorld = tri
            if (tri.size < MIN_TRACKED_FOR_POSE) return@repeat
            val obsA =
                tri.map { it.world to rotate3(poseA.r, pixelBearing(intrinsics, it.kfPoint.first, it.kfPoint.second)) }
            val obsB =
                tri.map { it.world to rotate3(poseB.r, pixelBearing(intrinsics, it.pair.currX, it.pair.currY)) }
            solveCameraCentre(obsA)?.let { poseA = Pose3(poseA.r, it) }
            solveCameraCentre(obsB)?.let { poseB = Pose3(poseB.r, it) }
        }
        return poseB to refinedWorld
    }

    private fun ingestRefinedLandmarks(refinedWorld: List<TriangulatedPair>): Int {
        var added = 0
        for (item in refinedWorld) {
            val existing = landmarkById[item.pair.id]
            if (existing != null) {
                landmarks.remove(existing)
                val refreshed = Landmark(item.pair.id, item.world, existing.observations + 1, framesSeen)
                landmarks += refreshed
                landmarkById[item.pair.id] = refreshed
            } else if (landmarks.none { it.position.distanceTo(item.world) < MIN_LANDMARK_SEPARATION }) {
                val lm = Landmark(item.pair.id, item.world, observations = 2, birthFrame = framesSeen)
                landmarks += lm
                debugTriangulated++
                landmarkById[lm.id] = lm
                added++
            }
        }
        if (landmarks.size > MAX_LANDMARKS) {
            landmarks.sortBy { it.observations }
            landmarks.subList(0, landmarks.size - MAX_LANDMARKS).clear()
            landmarkById.clear()
            landmarks.forEach { landmarkById[it.id] = it }
        }
        return added
    }

    private fun setKeyframe(
        points: List<CvPair>,
        timestampNs: Long,
    ) {
        keyframePose = worldFromCam
        keyframePoints = points.associate { it.id to (it.currX to it.currY) }
        keyframeTimeNs = timestampNs
        lastKeyframeCentre = worldFromCam.t
    }

    private fun updateScaleWindows(timestampNs: Long) {
        val centre = worldFromCam.t
        val last = lastKeyframeCentre ?: return
        val visual = centre - last
        val imuDisp = imu.displacementBetween(keyframeTimeNs, timestampNs)
        if (imuDisp != null) {
            visualWindows += visual
            imuWindows += imuDisp
            if (visualWindows.size > MAX_SCALE_WINDOWS) {
                visualWindows.removeAt(0)
                imuWindows.removeAt(0)
            }
            estimateScale(visualWindows, imuWindows)?.let { est ->
                scaleConfidence = est.confidence
                if (est.pairs >= SCALE_WINDOWS_MIN && est.confidence >= SCALE_CONFIDENCE_MIN) {
                    scale = est.scale
                }
                Log.dev(
                    TAG,
                    "scale windows=${visualWindows.size} pairs=${est.pairs} conf=${est.confidence} " +
                        "scale=${est.scale} locked=${scale != null} visual=$visual imu=$imuDisp",
                )
            } ?: Log.dev(TAG, "scale windows=${visualWindows.size} estimate=null imuDisp=$imuDisp")
        } else {
            Log.dev(TAG, "scale imuDisp=null window $keyframeTimeNs..$timestampNs (too few IMU samples?)")
        }
        lastKeyframeCentre = centre
    }

    private fun refitPlane() {
        if (landmarks.size < MIN_LANDMARKS_FOR_PLANE) return
        val fitted = ransacPlane(landmarks.map { it.position }) ?: return
        val (pl, inliers) = fitted
        if (gravityClass(pl.normal, worldUp) == PlaneClass.Slanted) return
        plane = pl
        planeExtentM =
            inliers
                .maxOfOrNull { it.distanceTo(pl.point) }
                ?.plus(PLANE_EXTENT_MARGIN_M)
                ?: 0.0
    }

    private fun currentProjection(): DoubleArray = projectionMatrix(cameraMatrix, worldFromCam)

    /** World-space direction of the centre-pixel ray. */
    private fun centreRayWorld(): Vec3 {
        val worldDir = rotate3(worldFromCam.r, Vec3(0.0, 0.0, 1.0))
        val len = sqrt(worldDir.x * worldDir.x + worldDir.y * worldDir.y + worldDir.z * worldDir.z)
        if (len < NORM_EPS) return Vec3(0.0, 0.0, 1.0)
        return Vec3(worldDir.x / len, worldDir.y / len, worldDir.z / len)
    }
}

private fun pixelBearing(
    intrinsics: Intrinsics,
    x: Double,
    y: Double,
): Vec3 = Vec3((x - intrinsics.cx) / intrinsics.fx, (y - intrinsics.cy) / intrinsics.fy, 1.0)

private fun meanKeyframeFlow(
    matched: List<CvPair>,
    keyframePoints: Map<Long, Pair<Double, Double>>,
): Double {
    if (matched.isEmpty()) return 0.0
    var sum = 0.0
    for (p in matched) {
        val kfPt = keyframePoints[p.id] ?: continue
        sum += kfPt.distanceTo(p.currX to p.currY)
    }
    return sum / matched.size
}

private fun rotateSampleTripleInPlace(
    packed: DoubleArray,
    base: Int,
    r: DoubleArray,
) {
    val rotated = rotate3(r, Vec3(packed[base], packed[base + 1], packed[base + 2]))
    packed[base] = rotated.x
    packed[base + 1] = rotated.y
    packed[base + 2] = rotated.z
}

private operator fun Vec3.times(s: Double): Vec3 = Vec3(x * s, y * s, z * s)

private fun Pair<Double, Double>.distanceTo(other: Pair<Double, Double>): Double {
    val dx = first - other.first
    val dy = second - other.second
    return sqrt(dx * dx + dy * dy)
}
