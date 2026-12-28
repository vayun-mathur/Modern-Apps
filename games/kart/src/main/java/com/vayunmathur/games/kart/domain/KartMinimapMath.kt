package com.vayunmathur.games.kart.domain

import com.vayunmathur.games.kart.data.KartSplitBranch
import com.vayunmathur.games.kart.data.KartTrack
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Complete normalized 2D minimap geometry: primary route (closed loop for circuits,
 * open Start→Finish polyline for Point-to-Point runs) plus any branching split paths.
 */
data class MinimapGeometry(
    val primary: List<Pair<Float, Float>>,
    val splits: List<List<Pair<Float, Float>>>,
    val isClosed: Boolean,
)

/**
 * Pure 2D minimap geometry for all 16 tracks (looping circuits + sequential 3-part
 * point-to-point courses + split branches) & 2 Battle Arenas, with Mirror 150cc flip,
 * mirroring the Rust spline & oval normalization (`[0.08, 0.92]` aspect-preserving).
 */
@Suppress("TooManyFunctions")
object KartMinimapMath {
    private const val OVAL_STRAIGHT = 480f
    private const val OVAL_RADIUS = 140f
    private const val ARENA_RADIUS = 80f
    private const val CIRCUIT_SAMPLES = 128
    private const val OPEN_SAMPLES = 168
    private const val SPLIT_SAMPLES = 24
    private const val SPLIT_TRANSITION = 0.22f
    private const val MAP_SCALE = 0.84f
    private const val MAP_CENTER = 0.5f
    private const val MAP_MIN = 0.02f
    private const val MAP_MAX = 0.98f

    /** Normalized primary spline + split-branch polylines for [track], optionally mirrored. */
    fun geometry(
        track: KartTrack,
        mirrored: Boolean = false,
    ): MinimapGeometry {
        val primaryWorld = sampleWorld(track)
        if (primaryWorld.isEmpty()) return MinimapGeometry(emptyList(), emptyList(), isClosed = !track.isPointToPoint)
        val isClosed = !track.isPointToPoint
        val splitWorlds =
            track.splitBranches.map { branch ->
                sampleSplitBranch(primaryWorld, branch, isClosed)
            }
        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY

        fun include(pts: List<Pair<Float, Float>>) {
            for ((x, z) in pts) {
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (z < minZ) minZ = z
                if (z > maxZ) maxZ = z
            }
        }
        include(primaryWorld)
        splitWorlds.forEach(::include)
        val span = maxOf(maxX - minX, maxZ - minZ, 1f)
        val cx = (minX + maxX) * 0.5f
        val cz = (minZ + maxZ) * 0.5f

        fun normalize(pts: List<Pair<Float, Float>>): List<Pair<Float, Float>> =
            pts.map { (x, z) ->
                val rawMx = (MAP_CENTER + (x - cx) / span * MAP_SCALE).coerceIn(MAP_MIN, MAP_MAX)
                val mx = if (mirrored) (1f - rawMx).coerceIn(MAP_MIN, MAP_MAX) else rawMx
                val mz = (MAP_CENTER + (z - cz) / span * MAP_SCALE).coerceIn(MAP_MIN, MAP_MAX)
                mx to mz
            }
        return MinimapGeometry(
            primary = normalize(primaryWorld),
            splits = splitWorlds.map(::normalize),
            isClosed = isClosed,
        )
    }

    /** Normalized `(mx, mz)` primary outline points for [track], optionally horizontally mirrored. */
    fun outline(
        track: KartTrack,
        mirrored: Boolean = false,
    ): List<Pair<Float, Float>> = geometry(track, mirrored).primary

    /** Interpolated `(mx, mz)` position along [track] for a `0..1` fraction. */
    fun pointAtProgress(
        track: KartTrack,
        progress: Float,
        mirrored: Boolean = false,
    ): Pair<Float, Float> {
        val pts = outline(track, mirrored)
        if (pts.isEmpty()) return MAP_CENTER to MAP_CENTER
        val safe = if (progress.isFinite()) progress.coerceIn(0f, 1f) else 0f
        return if (track.isPointToPoint) {
            val scaled = safe * (pts.size - 1)
            val i0 = scaled.toInt().coerceIn(0, pts.size - 1)
            val i1 = (i0 + 1).coerceAtMost(pts.size - 1)
            val f = (scaled - i0).coerceIn(0f, 1f)
            val (x0, z0) = pts[i0]
            val (x1, z1) = pts[i1]
            (x0 + (x1 - x0) * f) to (z0 + (z1 - z0) * f)
        } else {
            val scaled = safe * pts.size
            val i0 = scaled.toInt() % pts.size
            val i1 = (i0 + 1) % pts.size
            val f = scaled - scaled.toInt()
            val (x0, z0) = pts[i0]
            val (x1, z1) = pts[i1]
            (x0 + (x1 - x0) * f) to (z0 + (z1 - z0) * f)
        }
    }

    private fun sampleWorld(track: KartTrack): List<Pair<Float, Float>> =
        when {
            track.isArena -> sampleArena()
            track.isOval || track.controlPoints.size < 3 -> sampleOval()
            track.isPointToPoint ->
                resampleUniform(sampleOpenCatmullRom(track.controlPoints), OPEN_SAMPLES, closed = false)
            else -> resampleUniform(sampleClosedCatmullRom(track.controlPoints), CIRCUIT_SAMPLES, closed = true)
        }

    private fun sampleArena(): List<Pair<Float, Float>> =
        List(CIRCUIT_SAMPLES) { idx ->
            val theta = 2f * PI.toFloat() * idx / CIRCUIT_SAMPLES
            (ARENA_RADIUS * cos(theta)) to (ARENA_RADIUS * sin(theta))
        }

    private fun sampleOval(): List<Pair<Float, Float>> {
        val capLen = PI.toFloat() * OVAL_RADIUS
        val total = 2f * OVAL_STRAIGHT + 2f * capLen
        val capCx = OVAL_STRAIGHT * 0.5f
        return List(CIRCUIT_SAMPLES) { idx ->
            val s = total * idx / CIRCUIT_SAMPLES
            when {
                s < OVAL_STRAIGHT -> (capCx - s) to -OVAL_RADIUS
                s < OVAL_STRAIGHT + capLen -> {
                    val theta = (s - OVAL_STRAIGHT) / OVAL_RADIUS
                    (-capCx - OVAL_RADIUS * sin(theta)) to (-OVAL_RADIUS * cos(theta))
                }
                s < 2f * OVAL_STRAIGHT + capLen -> {
                    val t = s - OVAL_STRAIGHT - capLen
                    (-capCx + t) to OVAL_RADIUS
                }
                else -> {
                    val theta = (s - 2f * OVAL_STRAIGHT - capLen) / OVAL_RADIUS
                    (capCx + OVAL_RADIUS * sin(theta)) to (OVAL_RADIUS * cos(theta))
                }
            }
        }
    }

    private fun sampleClosedCatmullRom(pts: List<Pair<Float, Float>>): List<Pair<Float, Float>> {
        val n = pts.size
        val sub = 12
        val out = ArrayList<Pair<Float, Float>>(n * sub + 1)
        for (i in 0 until n) {
            val p0 = pts[(i + n - 1) % n]
            val p1 = pts[i]
            val p2 = pts[(i + 1) % n]
            val p3 = pts[(i + 2) % n]
            for (k in 0 until sub) {
                out.add(evalCatmull(p0, p1, p2, p3, k.toFloat() / sub))
            }
        }
        out.add(out.first())
        return out
    }

    private fun sampleOpenCatmullRom(pts: List<Pair<Float, Float>>): List<Pair<Float, Float>> {
        val n = pts.size
        val sub = 10
        val phantomStart = (2f * pts[0].first - pts[1].first) to (2f * pts[0].second - pts[1].second)
        val phantomEnd = (2f * pts[n - 1].first - pts[n - 2].first) to (2f * pts[n - 1].second - pts[n - 2].second)
        val out = ArrayList<Pair<Float, Float>>((n - 1) * sub + 1)
        for (i in 0 until n - 1) {
            val p0 = if (i == 0) phantomStart else pts[i - 1]
            val p1 = pts[i]
            val p2 = pts[i + 1]
            val p3 = if (i + 2 >= n) phantomEnd else pts[i + 2]
            for (k in 0 until sub) {
                out.add(evalCatmull(p0, p1, p2, p3, k.toFloat() / sub))
            }
        }
        out.add(pts.last())
        return out
    }

    private fun evalCatmull(
        p0: Pair<Float, Float>,
        p1: Pair<Float, Float>,
        p2: Pair<Float, Float>,
        p3: Pair<Float, Float>,
        t: Float,
    ): Pair<Float, Float> {
        val t2 = t * t
        val t3 = t2 * t
        val x =
            0.5f *
                (
                    2f * p1.first +
                        (-p0.first + p2.first) * t +
                        (2f * p0.first - 5f * p1.first + 4f * p2.first - p3.first) * t2 +
                        (-p0.first + 3f * p1.first - 3f * p2.first + p3.first) * t3
                )
        val z =
            0.5f *
                (
                    2f * p1.second +
                        (-p0.second + p2.second) * t +
                        (2f * p0.second - 5f * p1.second + 4f * p2.second - p3.second) * t2 +
                        (-p0.second + 3f * p1.second - 3f * p2.second + p3.second) * t3
                )
        return x to z
    }

    private fun resampleUniform(
        raw: List<Pair<Float, Float>>,
        count: Int,
        closed: Boolean,
    ): List<Pair<Float, Float>> {
        if (raw.size < 2) return raw
        val cum = FloatArray(raw.size)
        var total = 0f
        for (i in 1 until raw.size) {
            total += hypot(raw[i].first - raw[i - 1].first, raw[i].second - raw[i - 1].second)
            cum[i] = total
        }
        if (total <= 1e-4f) return raw.take(count)
        val denom = if (closed) count.toFloat() else (count - 1).coerceAtLeast(1).toFloat()
        var cursor = 0
        return List(count) { k ->
            val target = total * (k / denom)
            while (cursor + 1 < cum.size && cum[cursor + 1] < target) cursor++
            val s0 = cum[cursor]
            val s1 = cum[(cursor + 1).coerceAtMost(cum.lastIndex)]
            val f = if (s1 - s0 > 1e-5f) ((target - s0) / (s1 - s0)).coerceIn(0f, 1f) else 0f
            val a = raw[cursor]
            val b = raw[(cursor + 1).coerceAtMost(raw.lastIndex)]
            (a.first + (b.first - a.first) * f) to (a.second + (b.second - a.second) * f)
        }
    }

    private fun sampleSplitBranch(
        primary: List<Pair<Float, Float>>,
        branch: KartSplitBranch,
        closed: Boolean,
    ): List<Pair<Float, Float>> {
        val n = primary.size
        if (n < 3) return emptyList()
        return List(SPLIT_SAMPLES + 1) { step ->
            val u = step.toFloat() / SPLIT_SAMPLES
            val frac = (branch.startFrac + (branch.endFrac - branch.startFrac) * u).coerceIn(0f, 1f)
            val idxF = if (closed) frac * n else frac * (n - 1)
            val i0 = if (closed) idxF.toInt() % n else idxF.toInt().coerceIn(0, n - 1)
            val iPrev = if (closed) (i0 + n - 1) % n else (i0 - 1).coerceAtLeast(0)
            val iNext = if (closed) (i0 + 1) % n else (i0 + 1).coerceAtMost(n - 1)
            val f = (idxF - idxF.toInt()).coerceIn(0f, 1f)
            val a = primary[i0]
            val b = primary[iNext]
            val px = a.first + (b.first - a.first) * f
            val pz = a.second + (b.second - a.second) * f
            val dx = primary[iNext].first - primary[iPrev].first
            val dz = primary[iNext].second - primary[iPrev].second
            val hlen = hypot(dx, dz).coerceAtLeast(1e-4f)
            val nx = -dz / hlen
            val nz = dx / hlen
            val lat = branch.lateralOffset * branchProfile(u)
            (px + nx * lat) to (pz + nz * lat)
        }
    }

    private fun branchProfile(u: Float): Float =
        when {
            u <= 0f || u >= 1f -> 0f
            u < SPLIT_TRANSITION -> {
                val t = u / SPLIT_TRANSITION
                t * t * (3f - 2f * t)
            }
            u > 1f - SPLIT_TRANSITION -> {
                val t = (1f - u) / SPLIT_TRANSITION
                t * t * (3f - 2f * t)
            }
            else -> 1f
        }
}
