package com.vayunmathur.games.kart.domain

import com.vayunmathur.games.kart.data.KartTrack
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure 2D minimap geometry for all 16 circuits + 2 Battle Arenas, with Mirror 150cc flip,
 * mirroring the Rust spline & oval normalization (`[0.08, 0.92]` aspect-preserving).
 */
object KartMinimapMath {
    private const val OVAL_STRAIGHT = 200f
    private const val OVAL_RADIUS = 60f
    private const val ARENA_RADIUS = 80f
    private const val SAMPLE_COUNT = 96
    private const val MAP_SCALE = 0.84f
    private const val MAP_CENTER = 0.5f
    private const val MAP_MIN = 0.02f
    private const val MAP_MAX = 0.98f

    /** Normalized `(mx, mz)` closed outline points for [track], optionally horizontally mirrored. */
    fun outline(
        track: KartTrack,
        mirrored: Boolean = false,
    ): List<Pair<Float, Float>> {
        val raw = sampleWorld(track)
        if (raw.isEmpty()) return emptyList()
        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        for ((x, z) in raw) {
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (z < minZ) minZ = z
            if (z > maxZ) maxZ = z
        }
        val span = maxOf(maxX - minX, maxZ - minZ, 1f)
        val cx = (minX + maxX) * 0.5f
        val cz = (minZ + maxZ) * 0.5f
        return raw.map { (x, z) ->
            val rawMx = (MAP_CENTER + (x - cx) / span * MAP_SCALE).coerceIn(MAP_MIN, MAP_MAX)
            val mx = if (mirrored) (1f - rawMx).coerceIn(MAP_MIN, MAP_MAX) else rawMx
            val mz = (MAP_CENTER + (z - cz) / span * MAP_SCALE).coerceIn(MAP_MIN, MAP_MAX)
            mx to mz
        }
    }

    /** Interpolated `(mx, mz)` position along [track] for a `0..1` lap fraction. */
    fun pointAtProgress(
        track: KartTrack,
        progress: Float,
        mirrored: Boolean = false,
    ): Pair<Float, Float> {
        val pts = outline(track, mirrored)
        if (pts.isEmpty()) return MAP_CENTER to MAP_CENTER
        val safe = if (progress.isFinite()) progress.coerceIn(0f, 1f) else 0f
        val scaled = safe * pts.size
        val i0 = scaled.toInt() % pts.size
        val i1 = (i0 + 1) % pts.size
        val f = scaled - scaled.toInt()
        val (x0, z0) = pts[i0]
        val (x1, z1) = pts[i1]
        return (x0 + (x1 - x0) * f) to (z0 + (z1 - z0) * f)
    }

    private fun sampleWorld(track: KartTrack): List<Pair<Float, Float>> =
        when {
            track.isArena -> sampleArena()
            track.isOval || track.controlPoints.size < 3 -> sampleOval()
            else -> sampleCatmullRom(track.controlPoints)
        }

    private fun sampleArena(): List<Pair<Float, Float>> =
        List(SAMPLE_COUNT) { idx ->
            val theta = 2f * PI.toFloat() * idx / SAMPLE_COUNT
            (ARENA_RADIUS * cos(theta)) to (ARENA_RADIUS * sin(theta))
        }

    private fun sampleOval(): List<Pair<Float, Float>> {
        val capLen = PI.toFloat() * OVAL_RADIUS
        val total = 2f * OVAL_STRAIGHT + 2f * capLen
        val capCx = OVAL_STRAIGHT * 0.5f
        return List(SAMPLE_COUNT) { idx ->
            val s = total * idx / SAMPLE_COUNT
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

    private fun sampleCatmullRom(pts: List<Pair<Float, Float>>): List<Pair<Float, Float>> {
        val n = pts.size
        val sub = (SAMPLE_COUNT / n).coerceAtLeast(6)
        val out = ArrayList<Pair<Float, Float>>(n * sub)
        for (i in 0 until n) {
            val p0 = pts[(i + n - 1) % n]
            val p1 = pts[i]
            val p2 = pts[(i + 1) % n]
            val p3 = pts[(i + 2) % n]
            for (k in 0 until sub) {
                val t = k.toFloat() / sub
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
                out.add(x to z)
            }
        }
        return out
    }
}
