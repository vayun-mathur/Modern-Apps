package com.vayunmathur.findfamily.domain

import kotlin.math.max
import kotlin.math.min

/**
 * Learned stationary reference position for one Wi-Fi access point (BSSID).
 *
 * Pure value type (no Android dependencies) maintained inside [WifiAnchorPolicy]'s
 * bounded in-memory LRU cache.
 */
data class WifiAnchor(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Double,
    val learnedAtElapsedMs: Long,
    val confirmedFixes: Int,
) {
    /** True once enough consistent settled fixes have confirmed this AP as stationary. */
    val isConfirmed: Boolean
        get() = confirmedFixes >= WifiAnchorPolicy.MIN_CONFIRMATIONS
}

/** Result of evaluating an incoming location fix against [WifiAnchorPolicy]. */
sealed interface WifiAnchorVerdict {
    /** Pass the incoming fix through unmodified. */
    data object PassThrough : WifiAnchorVerdict

    /**
     * Suppress an indoor drift jump by clamping to the confirmed stationary
     * Wi-Fi [anchor] so downstream motion detection and publishing stay steady.
     */
    data class Suppressed(
        val anchor: WifiAnchor,
    ) : WifiAnchorVerdict
}

private data class EscapeObservation(
    val latitude: Double,
    val longitude: Double,
    val distanceFromAnchorMeters: Double,
    val elapsedMs: Long,
)

/**
 * Deterministic Wi-Fi anchor filter that suppresses noisy indoor GPS/cell
 * drift spikes while connected to a stationary Wi-Fi access point.
 *
 * - Normalizes BSSID strings to lowercase `xx:xx:xx:xx:xx:xx`, rejecting
 *   malformed, broadcast, multicast, and OS sentinel values such as
 *   `00:00:00:00:00:00` and `02:00:00:00:00:00`.
 * - Learns and refines stationary anchors per BSSID in a bounded LRU table
 *   (up to [MAX_ANCHORS] entries) from high-accuracy, low-speed fixes that
 *   agree within [CONSISTENCY_RADIUS_METERS].
 * - Suppresses indoor jumps outside the jitter band while still connected to a
 *   confirmed stationary BSSID so they do not wake active GPS or trigger false
 *   movement or waypoint exits.
 * - Immediately stops anchoring on Wi-Fi disconnect or BSSID change.
 * - Includes a mobile-AP escape hatch (hotspots, car/train/plane Wi-Fi):
 *   [ESCAPE_STREAK_REQUIRED] consecutive non-coarse fixes showing sustained
 *   speed or displacement evict the anchor and mark the BSSID mobile for the
 *   session so real travel always passes through unmodified.
 */
class WifiAnchorPolicy {
    private val anchors = LinkedHashMap<String, WifiAnchor>()
    private val mobileBssids = LinkedHashMap<String, Unit>()

    /** Currently connected normalized BSSID, or null when disconnected/unavailable. */
    var connectedBssid: String? = null
        private set

    private var escapeStreak: Int = 0
    private var lastEscape: EscapeObservation? = null

    /** Number of learned anchors currently retained in the LRU cache. */
    val anchorCount: Int
        get() = anchors.size

    /** Returns the learned anchor for [bssid] (normalized), or null if absent. */
    fun anchorFor(bssid: String?): WifiAnchor? {
        val normalized = normalizeBssid(bssid) ?: return null
        return anchors[normalized]
    }

    /** True iff [bssid] (normalized) has been marked mobile for this session. */
    fun isMobileBssid(bssid: String?): Boolean {
        val normalized = normalizeBssid(bssid) ?: return false
        return normalized in mobileBssids
    }

    /**
     * Updates the currently connected Wi-Fi BSSID. Passing null or a sentinel
     * BSSID immediately clears anchoring. Changing to a different BSSID resets
     * any in-progress escape streak; repeating the same BSSID is a no-op.
     */
    fun setConnectedBssid(rawBssid: String?) {
        val normalized = normalizeBssid(rawBssid)
        if (normalized == connectedBssid) return
        connectedBssid = normalized
        resetEscapeStreak()
    }

    /** Clears all runtime anchor, mobile-BSSID, and connection state. */
    fun reset() {
        anchors.clear()
        mobileBssids.clear()
        connectedBssid = null
        resetEscapeStreak()
    }

    /**
     * Evaluates one incoming [sample] at monotonic time [nowMs] against the
     * active Wi-Fi anchor state and updates learned anchors / escape tracking.
     */
    fun filter(
        sample: FixSample,
        nowMs: Long,
    ): WifiAnchorVerdict {
        if (!FixPolicy.isValidCoordinate(sample.latitude, sample.longitude)) {
            return WifiAnchorVerdict.PassThrough
        }
        if (nowMs - sample.elapsedMs > MAX_SAMPLE_AGE_MS) {
            return WifiAnchorVerdict.PassThrough
        }
        val bssid = connectedBssid ?: return WifiAnchorVerdict.PassThrough
        if (bssid in mobileBssids) {
            touchMobileBssid(bssid)
            return WifiAnchorVerdict.PassThrough
        }

        val acc = validAccuracy(sample.accuracyMeters)
        val effSpeed = effectiveSpeed(sample)
        val isNonCoarse = acc != null && acc <= MAX_ESCAPE_ACCURACY_METERS
        val isFastEscape = isNonCoarse && effSpeed != null && effSpeed > ESCAPE_SPEED_MPS
        val existing = touchAnchor(bssid)

        if (existing == null || !existing.isConfirmed) {
            return handleUnconfirmed(bssid, existing, sample, acc, effSpeed, isNonCoarse, isFastEscape, nowMs)
        }
        return handleConfirmed(bssid, existing, sample, acc, effSpeed, isNonCoarse, isFastEscape)
    }

    @Suppress("LongParameterList")
    private fun handleUnconfirmed(
        bssid: String,
        existing: WifiAnchor?,
        sample: FixSample,
        acc: Double?,
        effSpeed: Double?,
        isNonCoarse: Boolean,
        isFastEscape: Boolean,
        nowMs: Long,
    ): WifiAnchorVerdict {
        if (isFastEscape) {
            if (advanceEscapeStreak(sample, distanceFromAnchor = 0.0)) {
                evictAndMarkMobile(bssid)
            }
            return WifiAnchorVerdict.PassThrough
        }
        if (isNonCoarse) resetEscapeStreak()

        if (isGoodAnchorFix(acc, effSpeed) && acc != null) {
            if (existing == null) {
                putAnchor(bssid, WifiAnchor(sample.latitude, sample.longitude, acc, nowMs, confirmedFixes = 1))
            } else {
                val dist = distanceMeters(existing, sample)
                val updated =
                    if (dist <= CONSISTENCY_RADIUS_METERS) {
                        refineAnchor(existing, sample.latitude, sample.longitude, acc)
                    } else {
                        WifiAnchor(sample.latitude, sample.longitude, acc, nowMs, confirmedFixes = 1)
                    }
                putAnchor(bssid, updated)
            }
        }
        return WifiAnchorVerdict.PassThrough
    }

    @Suppress("LongParameterList")
    private fun handleConfirmed(
        bssid: String,
        existing: WifiAnchor,
        sample: FixSample,
        acc: Double?,
        effSpeed: Double?,
        isNonCoarse: Boolean,
        isFastEscape: Boolean,
    ): WifiAnchorVerdict {
        val dist = distanceMeters(existing, sample)
        val jitterBand = max(INDOOR_JITTER_BAND_METERS, existing.accuracyMeters)
        if (dist <= jitterBand && !isFastEscape) {
            if (isNonCoarse) resetEscapeStreak()
            if (isGoodAnchorFix(acc, effSpeed) && acc != null && dist <= CONSISTENCY_RADIUS_METERS) {
                putAnchor(bssid, refineAnchor(existing, sample.latitude, sample.longitude, acc))
            }
            return WifiAnchorVerdict.PassThrough
        }

        if (!isNonCoarse || acc == null) {
            return WifiAnchorVerdict.Suppressed(existing)
        }
        return evaluateNonCoarseJump(bssid, existing, sample, acc, dist, isFastEscape)
    }

    @Suppress("LongParameterList")
    private fun evaluateNonCoarseJump(
        bssid: String,
        existing: WifiAnchor,
        sample: FixSample,
        acc: Double,
        dist: Double,
        isFastEscape: Boolean,
    ): WifiAnchorVerdict {
        val prev = lastEscape
        if (escapeStreak > 0 && prev != null && sample.elapsedMs <= prev.elapsedMs) {
            return WifiAnchorVerdict.Suppressed(existing)
        }

        val farGoodAccuracy = dist > ESCAPE_DISTANCE_METERS && acc <= MAX_ANCHOR_ACCURACY_METERS
        val farProgressive = isProgressiveFarEscape(sample, dist)
        if (isFastEscape || farGoodAccuracy || farProgressive) {
            if (advanceEscapeStreak(sample, dist)) {
                evictAndMarkMobile(bssid)
                return WifiAnchorVerdict.PassThrough
            }
            return WifiAnchorVerdict.Suppressed(existing)
        }

        resetEscapeStreak()
        return WifiAnchorVerdict.Suppressed(existing)
    }

    private fun isProgressiveFarEscape(
        sample: FixSample,
        distFromAnchor: Double,
    ): Boolean {
        if (distFromAnchor <= ESCAPE_DISTANCE_METERS) return false
        val prev = lastEscape ?: return true
        if (escapeStreak == 0) return true
        if (sample.elapsedMs - prev.elapsedMs > ESCAPE_STREAK_MAX_GAP_MS) return true
        val step =
            NoShowPolicy.haversineMeters(
                prev.latitude,
                prev.longitude,
                sample.latitude,
                sample.longitude,
            )
        return step >= PROGRESSIVE_STEP_METERS && distFromAnchor > prev.distanceFromAnchorMeters
    }

    /** Records one escape observation and returns true once [ESCAPE_STREAK_REQUIRED] is reached. */
    private fun advanceEscapeStreak(
        sample: FixSample,
        distanceFromAnchor: Double,
    ): Boolean {
        val prev = lastEscape
        if (escapeStreak > 0 && prev != null && sample.elapsedMs <= prev.elapsedMs) {
            return false
        }
        val withinGap = prev != null && (sample.elapsedMs - prev.elapsedMs) <= ESCAPE_STREAK_MAX_GAP_MS
        escapeStreak = if (escapeStreak > 0 && withinGap) escapeStreak + 1 else 1
        lastEscape = EscapeObservation(sample.latitude, sample.longitude, distanceFromAnchor, sample.elapsedMs)
        return escapeStreak >= ESCAPE_STREAK_REQUIRED
    }

    private fun evictAndMarkMobile(bssid: String) {
        anchors.remove(bssid)
        touchMobileBssid(bssid)
        resetEscapeStreak()
    }

    private fun resetEscapeStreak() {
        escapeStreak = 0
        lastEscape = null
    }

    private fun touchAnchor(bssid: String): WifiAnchor? {
        val existing = anchors.remove(bssid) ?: return null
        anchors[bssid] = existing
        return existing
    }

    private fun putAnchor(
        bssid: String,
        anchor: WifiAnchor,
    ) {
        anchors.remove(bssid)
        anchors[bssid] = anchor
        while (anchors.size > MAX_ANCHORS) {
            val eldest = anchors.keys.first()
            anchors.remove(eldest)
        }
    }

    private fun touchMobileBssid(bssid: String) {
        mobileBssids.remove(bssid)
        mobileBssids[bssid] = Unit
        while (mobileBssids.size > MAX_MOBILE_BSSIDS) {
            val eldest = mobileBssids.keys.first()
            mobileBssids.remove(eldest)
        }
    }

    private fun isGoodAnchorFix(
        acc: Double?,
        effSpeed: Double?,
    ): Boolean {
        if (acc == null || acc > MAX_ANCHOR_ACCURACY_METERS) return false
        return effSpeed == null || effSpeed <= MAX_STATIONARY_SPEED_MPS
    }

    private fun validAccuracy(raw: Double?): Double? = raw?.takeIf { it.isFinite() && it >= 0.0 }

    private fun effectiveSpeed(sample: FixSample): Double? {
        val speed = sample.speedMps?.takeIf { it.isFinite() && it >= 0.0 } ?: return null
        val unc = sample.speedAccuracyMps?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        return max(0.0, speed - unc)
    }

    private fun distanceMeters(
        anchor: WifiAnchor,
        sample: FixSample,
    ): Double =
        NoShowPolicy.haversineMeters(
            anchor.latitude,
            anchor.longitude,
            sample.latitude,
            sample.longitude,
        )

    private fun refineAnchor(
        existing: WifiAnchor,
        lat: Double,
        lon: Double,
        accuracyMeters: Double,
    ): WifiAnchor {
        val existingSamples = existing.confirmedFixes.coerceAtMost(MAX_SMOOTHING_SAMPLES).toDouble()
        val existingSigma = max(existing.accuracyMeters, MIN_WEIGHT_ACCURACY_METERS)
        val sampleSigma = max(accuracyMeters, MIN_WEIGHT_ACCURACY_METERS)
        val wExisting = existingSamples / (existingSigma * existingSigma)
        val wSample = 1.0 / (sampleSigma * sampleSigma)
        val blendedLat = (existing.latitude * wExisting + lat * wSample) / (wExisting + wSample)
        val blendedLon = blendLongitude(existing.longitude, lon, wExisting, wSample)
        return existing.copy(
            latitude = blendedLat,
            longitude = blendedLon,
            accuracyMeters = min(existing.accuracyMeters, accuracyMeters),
            confirmedFixes = existing.confirmedFixes + 1,
        )
    }

    private fun blendLongitude(
        lon1: Double,
        lon2: Double,
        w1: Double,
        w2: Double,
    ): Double {
        var delta = lon2 - lon1
        if (delta > HALF_CIRCLE_DEGREES) delta -= FULL_CIRCLE_DEGREES
        if (delta < -HALF_CIRCLE_DEGREES) delta += FULL_CIRCLE_DEGREES
        var blended = lon1 + delta * (w2 / (w1 + w2))
        if (blended > HALF_CIRCLE_DEGREES) blended -= FULL_CIRCLE_DEGREES
        if (blended < -HALF_CIRCLE_DEGREES) blended += FULL_CIRCLE_DEGREES
        return blended
    }

    /** Constants and BSSID validation helpers for [WifiAnchorPolicy]. */
    companion object {
        /** Maximum learned stationary BSSID anchors retained in memory (LRU). */
        const val MAX_ANCHORS: Int = 64

        /** Maximum mobile/moving BSSIDs remembered for the session (LRU). */
        const val MAX_MOBILE_BSSIDS: Int = 64

        /** Consistent settled fixes required before an anchor suppresses drift. */
        const val MIN_CONFIRMATIONS: Int = 2

        /** Maximum horizontal accuracy (meters) eligible to learn or refine an anchor. */
        const val MAX_ANCHOR_ACCURACY_METERS: Double = 50.0

        /** Maximum effective speed (m/s) eligible to learn or refine a stationary anchor. */
        const val MAX_STATIONARY_SPEED_MPS: Double = 1.5

        /** Maximum separation (meters) for a settled fix to confirm or refine an anchor. */
        const val CONSISTENCY_RADIUS_METERS: Double = 40.0

        /** Normal indoor jitter radius (meters) around a confirmed anchor that passes through. */
        const val INDOOR_JITTER_BAND_METERS: Double = 35.0

        /** Maximum accuracy (meters) for a non-coarse fix eligible to advance an escape streak. */
        const val MAX_ESCAPE_ACCURACY_METERS: Double = FixPolicy.MAX_FIX_ACCURACY_METERS

        /** Distance from anchor (meters) that counts toward mobile-AP escape. */
        const val ESCAPE_DISTANCE_METERS: Double = 150.0

        /** Effective speed (m/s) that counts toward mobile-AP escape. */
        const val ESCAPE_SPEED_MPS: Double = 2.5

        /** Minimum displacement step (meters) between consecutive progressive escape fixes. */
        const val PROGRESSIVE_STEP_METERS: Double = 75.0

        /** Consecutive non-coarse escape fixes required to evict an anchor and mark the AP mobile. */
        const val ESCAPE_STREAK_REQUIRED: Int = 3

        /** Maximum monotonic gap (ms) between consecutive fixes in an escape streak. */
        const val ESCAPE_STREAK_MAX_GAP_MS: Long = 3 * 60_000L

        /** Maximum age (ms) of an incoming sample before it is ignored as stale/cached. */
        const val MAX_SAMPLE_AGE_MS: Long = MovementDetector.MAX_SAMPLE_AGE_MS

        /** Accuracy floor (meters) in inverse-variance anchor smoothing. */
        const val MIN_WEIGHT_ACCURACY_METERS: Double = 5.0

        /** Cap on accumulated sample weight during inverse-variance smoothing. */
        const val MAX_SMOOTHING_SAMPLES: Int = 10

        private const val MAC_OCTET_COUNT = 6
        private const val HEX_RADIX = 16
        private const val MULTICAST_BIT = 0x01
        private const val HALF_CIRCLE_DEGREES = 180.0
        private const val FULL_CIRCLE_DEGREES = 360.0

        private val SENTINEL_BSSIDS =
            setOf(
                "00:00:00:00:00:00",
                "02:00:00:00:00:00",
                "ff:ff:ff:ff:ff:ff",
            )

        /**
         * Normalizes a raw BSSID string to lowercase `xx:xx:xx:xx:xx:xx` (padding
         * single-digit hex octets) and returns null for blank, malformed, multicast,
         * broadcast, or OS sentinel/anonymized BSSIDs.
         */
        fun normalizeBssid(raw: String?): String? {
            val trimmed = raw?.trim() ?: return null
            if (trimmed.isEmpty()) return null
            val parts = trimmed.split(':')
            if (parts.size != MAC_OCTET_COUNT) return null

            val normalizedParts = ArrayList<String>(MAC_OCTET_COUNT)
            var firstByte = 0
            for (i in 0 until MAC_OCTET_COUNT) {
                val part = parts[i]
                if (part.isEmpty() || part.length > 2) return null
                val parsed = part.toIntOrNull(HEX_RADIX) ?: return null
                if (parsed < 0) return null
                if (i == 0) firstByte = parsed
                normalizedParts.add(part.lowercase().padStart(2, '0'))
            }
            if ((firstByte and MULTICAST_BIT) != 0) return null
            val joined = normalizedParts.joinToString(":")
            return if (joined in SENTINEL_BSSIDS) null else joined
        }
    }
}
