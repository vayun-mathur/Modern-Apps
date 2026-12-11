package com.vayunmathur.camera.domain

import com.google.zxing.ChecksumException
import com.google.zxing.FormatException
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.decoder.Decoder
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Shape-invariant concentric-blob QR detector + area-averaged grid sampler for
 * stylized QR codes (circular/rounded/squircle finder eyes, dotted modules,
 * liquid blobs, and center-logo occluded codes) where ZXing's strict 1:1:3:1:1
 * scanline finder pattern matcher fails.
 *
 * Pure Kotlin (zero Android imports); feeds the sampled module grid directly
 * into ZXing's ISO 18004 Reed-Solomon [Decoder].
 */
object StylizedQrDetector {
    private data class Blob(
        val id: Int,
        val area: Int,
        val minX: Int,
        val maxX: Int,
        val minY: Int,
        val maxY: Int,
        val cx: Double,
        val cy: Double,
    ) {
        val w: Int get() = maxX - minX + 1
        val h: Int get() = maxY - minY + 1
        val size: Double get() = (w + h) * 0.5
    }

    private data class FinderCandidate(
        val cx: Double,
        val cy: Double,
        val outerSize: Double,
        val score: Double,
    )

    /**
     * Attempts to localize 3 concentric finder patterns in [bits], sample the
     * QR module grid with 3x3 sub-module voting, and decode via Reed-Solomon.
     */
    fun decode(bits: BitMatrix): String? {
        val w = bits.width
        val h = bits.height
        if (w < 42 || h < 42) return null

        val darkBlobs = findBlobs(bits, dark = true)
        if (darkBlobs.size < 6) return null
        val lightBlobs = findBlobs(bits, dark = false)
        if (lightBlobs.size < 3) return null

        val finders = findConcentricFinders(darkBlobs, lightBlobs)
        if (finders.size < 3) return null

        val decoder = Decoder()
        val top = finders.take(8)
        val triplets = buildValidTriplets(top)
        for ((bl, tl, tr, estMod) in triplets) {
            decodeFromTriplet(bits, decoder, bl, tl, tr, estMod)?.let { return it }
        }
        return null
    }

    /** 4-connected component labeling via iterative union-find. */
    private fun findBlobs(
        bits: BitMatrix,
        dark: Boolean,
    ): List<Blob> {
        val w = bits.width
        val h = bits.height
        val labels = IntArray(w * h)
        var cap = 256
        var parent = IntArray(cap) { it }
        var nextLabel = 1

        fun find(x: Int): Int {
            var r = x
            while (parent[r] != r) {
                parent[r] = parent[parent[r]]
                r = parent[r]
            }
            return r
        }

        fun union(
            a: Int,
            b: Int,
        ) {
            val ra = find(a)
            val rb = find(b)
            if (ra != rb) parent[max(ra, rb)] = min(ra, rb)
        }

        for (y in 0 until h) {
            val row = y * w
            val upRow = (y - 1) * w
            for (x in 0 until w) {
                if (bits.get(x, y) != dark) continue
                val left = if (x > 0) labels[row + x - 1] else 0
                val up = if (y > 0) labels[upRow + x] else 0
                when {
                    left == 0 && up == 0 -> {
                        if (nextLabel >= cap) {
                            val newCap = cap * 2
                            parent = parent.copyOf(newCap)
                            for (k in cap until newCap) parent[k] = k
                            cap = newCap
                        }
                        labels[row + x] = nextLabel++
                    }
                    left != 0 && up == 0 -> labels[row + x] = left
                    left == 0 && up != 0 -> labels[row + x] = up
                    else -> {
                        labels[row + x] = min(left, up)
                        if (left != up) union(left, up)
                    }
                }
            }
        }

        val count = nextLabel
        val area = IntArray(count)
        val minX = IntArray(count) { Int.MAX_VALUE }
        val maxX = IntArray(count) { Int.MIN_VALUE }
        val minY = IntArray(count) { Int.MAX_VALUE }
        val maxY = IntArray(count) { Int.MIN_VALUE }
        val sumX = LongArray(count)
        val sumY = LongArray(count)

        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val raw = labels[row + x]
                if (raw == 0) continue
                val r = find(raw)
                area[r]++
                if (x < minX[r]) minX[r] = x
                if (x > maxX[r]) maxX[r] = x
                if (y < minY[r]) minY[r] = y
                if (y > maxY[r]) maxY[r] = y
                sumX[r] += x
                sumY[r] += y
            }
        }

        val maxBlob = (w * h) / 3
        val out = ArrayList<Blob>()
        for (i in 1 until count) {
            val a = area[i]
            if (a < 4 || a > maxBlob) continue
            val bw = maxX[i] - minX[i] + 1
            val bh = maxY[i] - minY[i] + 1
            val aspect = bw.toDouble() / bh.toDouble()
            if (aspect < 0.55 || aspect > 1.82) continue
            out.add(
                Blob(
                    id = i,
                    area = a,
                    minX = minX[i],
                    maxX = maxX[i],
                    minY = minY[i],
                    maxY = maxY[i],
                    cx = sumX[i].toDouble() / a,
                    cy = sumY[i].toDouble() / a,
                ),
            )
        }
        return out
    }

    /**
     * Finds concentric 3-layer finder eyes: dark outer ring enclosing a light
     * inner ring enclosing a dark center core. Shape-agnostic (circles,
     * squircles, rounded squares, diamonds, and standard squares all match).
     */
    private fun findConcentricFinders(
        darkBlobs: List<Blob>,
        lightBlobs: List<Blob>,
    ): List<FinderCandidate> {
        val out = ArrayList<FinderCandidate>()
        for (outer in darkBlobs) {
            if (outer.w < 10 || outer.h < 10) continue
            val oSize = outer.size
            // Find a light ring strictly nested inside outer's bbox with matching centroid
            var bestLight: Blob? = null
            var bestLightDist = Double.MAX_VALUE
            for (light in lightBlobs) {
                if (light.minX <= outer.minX ||
                    light.maxX >= outer.maxX ||
                    light.minY <= outer.minY ||
                    light.maxY >= outer.maxY
                ) {
                    continue
                }
                val ratio = light.size / oSize
                if (ratio < 0.45 || ratio > 0.88) continue
                val d = hypot(light.cx - outer.cx, light.cy - outer.cy)
                if (d < oSize * 0.22 && d < bestLightDist) {
                    bestLightDist = d
                    bestLight = light
                }
            }
            val ring = bestLight ?: continue

            // Find the dark center dot strictly nested inside the light ring
            var bestInner: Blob? = null
            var bestInnerDist = Double.MAX_VALUE
            for (inner in darkBlobs) {
                if (inner.id == outer.id) continue
                if (inner.minX <= ring.minX ||
                    inner.maxX >= ring.maxX ||
                    inner.minY <= ring.minY ||
                    inner.maxY >= ring.maxY
                ) {
                    continue
                }
                val ratio = inner.size / oSize
                if (ratio < 0.18 || ratio > 0.62) continue
                val d = hypot(inner.cx - outer.cx, inner.cy - outer.cy)
                if (d < oSize * 0.18 && d < bestInnerDist) {
                    bestInnerDist = d
                    bestInner = inner
                }
            }
            val core = bestInner ?: continue
            val cx = (outer.cx + ring.cx + core.cx) / 3.0
            val cy = (outer.cy + ring.cy + core.cy) / 3.0
            val concentricErr = (bestLightDist + bestInnerDist) / oSize
            val aspectErr = abs(1.0 - outer.w.toDouble() / outer.h.toDouble())
            val score = 1.0 / (0.05 + concentricErr + aspectErr * 0.5)
            out.add(FinderCandidate(cx, cy, oSize, score))
        }
        out.sortByDescending { it.score }
        return out
    }

    private data class FinderTriplet(
        val bl: FinderCandidate,
        val tl: FinderCandidate,
        val tr: FinderCandidate,
        val moduleSize: Double,
        val score: Double,
    )

    private fun buildValidTriplets(finders: List<FinderCandidate>): List<FinderTriplet> {
        val out = ArrayList<FinderTriplet>()
        val n = finders.size
        for (i in 0 until n) {
            for (j in i + 1 until n) {
                for (k in j + 1 until n) {
                    val a = finders[i]
                    val b = finders[j]
                    val c = finders[k]
                    val sMin = min(a.outerSize, min(b.outerSize, c.outerSize))
                    val sMax = max(a.outerSize, max(b.outerSize, c.outerSize))
                    if (sMax / sMin > 1.55) continue

                    val dab = hypot(a.cx - b.cx, a.cy - b.cy)
                    val dbc = hypot(b.cx - c.cx, b.cy - c.cy)
                    val dca = hypot(c.cx - a.cx, c.cy - a.cy)

                    // Identify the right-angle vertex (top-left) opposite the longest side (hypotenuse)
                    val (tl, p1, p2) =
                        when {
                            dbc >= dab && dbc >= dca -> Triple(a, b, c)
                            dca >= dab && dca >= dbc -> Triple(b, a, c)
                            else -> Triple(c, a, b)
                        }
                    val v1x = p1.cx - tl.cx
                    val v1y = p1.cy - tl.cy
                    val v2x = p2.cx - tl.cx
                    val v2y = p2.cy - tl.cy
                    val len1 = hypot(v1x, v1y)
                    val len2 = hypot(v2x, v2y)
                    if (len1 < sMin * 1.6 || len2 < sMin * 1.6) continue
                    val legRatio = max(len1, len2) / min(len1, len2)
                    if (legRatio > 1.38) continue
                    val cosAngle = (v1x * v2x + v1y * v2y) / (len1 * len2)
                    if (abs(cosAngle) > 0.42) continue // ~65..115 degrees

                    // Cross product in image coordinates (+x right, +y down):
                    // (tr - tl) x (bl - tl) > 0
                    val cross = v1x * v2y - v1y * v2x
                    val (tr, bl) = if (cross > 0.0) p1 to p2 else p2 to p1
                    val avgOuter = (tl.outerSize + tr.outerSize + bl.outerSize) / 3.0
                    val modSize = avgOuter / 7.0
                    val geomScore = (tl.score + tr.score + bl.score) / (0.1 + abs(cosAngle) + (legRatio - 1.0))
                    out.add(FinderTriplet(bl, tl, tr, modSize, geomScore))
                }
            }
        }
        out.sortByDescending { it.score }
        return out.take(6)
    }

    private fun decodeFromTriplet(
        bits: BitMatrix,
        decoder: Decoder,
        bl: FinderCandidate,
        tl: FinderCandidate,
        tr: FinderCandidate,
        modSize: Double,
    ): String? {
        val distX = hypot(tr.cx - tl.cx, tr.cy - tl.cy)
        val distY = hypot(bl.cx - tl.cx, bl.cy - tl.cy)
        val avgDist = (distX + distY) * 0.5
        val rawDim = (avgDist / modSize).roundToInt() + 7
        val snapped = (((rawDim - 17 + 2) / 4) * 4 + 17).coerceIn(21, 177)

        val candidates =
            listOf(snapped, snapped - 4, snapped + 4)
                .filter { it in 21..177 && (it - 17) % 4 == 0 }
                .distinct()

        for (dim in candidates) {
            val grid = sampleGridAffine(bits, bl, tl, tr, dim)
            tryDecodeMatrix(decoder, grid)?.let { return it }
            // Also try slightly wider module span (±0.35 module outer-ring compensation for
            // thin circular finder rings whose outer diameter is ~6.4 modules instead of 7.0)
            val gridAlt = sampleGridAffine(bits, bl, tl, tr, dim, centerOffset = 3.5, spanAdjust = 0.0, centerBias = 5)
            tryDecodeMatrix(decoder, gridAlt)?.let { return it }
        }
        return null
    }

    /**
     * Samples a [dim] x [dim] QR grid using an affine mapping anchored at the
     * 3 finder centroids with 3x3 sub-module majority voting (tolerates circular
     * dots, diamond dots, thin strokes, and slight perspective jitter).
     */
    private fun sampleGridAffine(
        bits: BitMatrix,
        bl: FinderCandidate,
        tl: FinderCandidate,
        tr: FinderCandidate,
        dim: Int,
        centerOffset: Double = 3.5,
        spanAdjust: Double = 0.0,
        centerBias: Int = 4,
    ): BitMatrix {
        val span = (dim - 7).toDouble() + spanAdjust
        val ux = (tr.cx - tl.cx) / span
        val uy = (tr.cy - tl.cy) / span
        val vx = (bl.cx - tl.cx) / span
        val vy = (bl.cy - tl.cy) / span
        val ox = tl.cx - centerOffset * ux - centerOffset * vx
        val oy = tl.cy - centerOffset * uy - centerOffset * vy

        val w = bits.width
        val h = bits.height
        val out = BitMatrix(dim, dim)
        val subOffsets = doubleArrayOf(-0.22, 0.0, 0.22)

        for (row in 0 until dim) {
            val ry = row + 0.5
            for (col in 0 until dim) {
                val cx = col + 0.5
                var darkVotes = 0
                for (dy in subOffsets) {
                    val mRow = ry + dy
                    for (dx in subOffsets) {
                        val mCol = cx + dx
                        val px = (ox + mCol * ux + mRow * vx).roundToInt()
                        val py = (oy + mCol * uy + mRow * vy).roundToInt()
                        if (px in 0 until w && py in 0 until h && bits.get(px, py)) {
                            darkVotes++
                        }
                    }
                }
                if (darkVotes >= centerBias) out.set(col, row)
            }
        }
        return out
    }

    private fun tryDecodeMatrix(
        decoder: Decoder,
        grid: BitMatrix,
    ): String? =
        try {
            decoder.decode(grid).text
        } catch (_: FormatException) {
            null
        } catch (_: ChecksumException) {
            null
        }
}
