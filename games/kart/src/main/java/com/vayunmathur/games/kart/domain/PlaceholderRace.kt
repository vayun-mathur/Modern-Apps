package com.vayunmathur.games.kart.domain

import com.vayunmathur.games.kart.data.CUPS
import com.vayunmathur.games.kart.data.KartItem
import com.vayunmathur.games.kart.data.SpeedClass
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Software fallback race model matching the native Rust engine's tuning, speed classes,
 * multi-tier drift mini-turbos, and items. Used when `libkart_engine` is unavailable
 * (host JVM tests, unsupported ABIs).
 */
class PlaceholderRace(
    val playerIds: List<String>,
    val laps: Int = 3,
    private val aiCount: Int = 3,
    val speedClass: SpeedClass = SpeedClass.CC_100,
    val trackId: Int = 0,
) {
    /** Shared constants and helpers for PlaceholderRace. */
    companion object {
        /** Units per lap. */
        const val TRACK_LENGTH = 1000f

        /** Base units per second at full throttle in 100cc. */
        const val TOP_SPEED = 40f

        /** Fraction of speed kept while drifting through full lock. */
        const val DRIFT_KEEP = 0.88f

        /** AI pace as a fraction of top speed, before the per-driver wobble. */
        const val AI_PACE = 0.78f

        /** Rubber-band gain: pace points earned per [RUBBER_STEP] laps of deficit. */
        const val RUBBER_GAIN = 0.02f

        /** Deficit step (in laps, fractional) that earns one [RUBBER_GAIN]. */
        const val RUBBER_STEP = 0.05f

        /** Hard cap on effective AI pace. */
        const val AI_PACE_MAX = 0.95f

        private const val DRIFT_TIER1_S = 0.75f
        private const val DRIFT_TIER2_S = 1.55f
        private const val MINI_BOOST_S = 0.95f
        private const val SUPER_BOOST_S = 1.75f
        private const val ITEM_BOX_INTERVAL = 250f
        private const val KM_PER_UNIT = 3.6f

        /** Rubber-band boost in pace points for [deficitLaps] behind the leader. */
        fun rubberBoost(deficitLaps: Float): Float {
            if (deficitLaps <= 0f) return 0f
            return floor(deficitLaps / RUBBER_STEP) * RUBBER_GAIN
        }

        /** Effective AI pace combining wobble, rubber-banding, and hard cap. */
        fun effectiveAiPace(
            wobble: Float,
            deficitLaps: Float,
        ): Float = (AI_PACE * wobble + rubberBoost(deficitLaps)).coerceAtMost(AI_PACE_MAX)
    }

    private data class Kart(
        val id: String,
        val ai: Boolean,
        var progress: Float = 0f,
        var wobble: Float = 0f,
        var speed: Float = 0f,
        var driftCharge: Float = 0f,
        var driftTier: Int = 0,
        var boostLeft: Float = 0f,
        var starLeft: Float = 0f,
        var heldItem: KartItem = KartItem.NONE,
        var lastBoxBucket: Int = 0,
    )

    private val karts =
        (
            playerIds.map { Kart(it, ai = false) } +
                List(aiCount) { i -> Kart("ai-$i", ai = true, wobble = 0.92f + 0.04f * i) }
        ).toMutableList()

    private val controls = mutableMapOf<String, KartControl>()
    private val itemLatch = mutableMapOf<String, Boolean>()

    val finished: Boolean get() = karts.any { lapOf(it) >= laps }

    /** Completed laps for [id]. */
    fun lapOf(id: String): Int = karts.firstOrNull { it.id == id }?.let { lapOf(it) } ?: 0

    private fun lapOf(kart: Kart): Int = (kart.progress / TRACK_LENGTH).toInt()

    /** 0..1 through the current lap, for the progress bar and minimap. */
    fun lapProgress(id: String): Float {
        val kart = karts.firstOrNull { it.id == id } ?: return 0f
        return ((kart.progress % TRACK_LENGTH) / TRACK_LENGTH).coerceIn(0f, 1f)
    }

    /** Current displayed speed in km/h for [id]. */
    fun speedKmh(id: String): Int =
        karts
            .firstOrNull { it.id == id }
            ?.let { (it.speed * KM_PER_UNIT).roundToInt().coerceAtLeast(0) }
            ?: 0

    /** Current held item for [id]. */
    fun heldItem(id: String): KartItem = karts.firstOrNull { it.id == id }?.heldItem ?: KartItem.NONE

    /** Normalized drift charge `0..1` for [id]. */
    fun driftCharge(id: String): Float =
        karts
            .firstOrNull { it.id == id }
            ?.let { (it.driftCharge / DRIFT_TIER2_S).coerceIn(0f, 1f) }
            ?: 0f

    /** Current drift tier (`0..2`) for [id]. */
    fun driftTier(id: String): Int = karts.firstOrNull { it.id == id }?.driftTier ?: 0

    /** True when boost burn is active for [id]. */
    fun isBoosting(id: String): Boolean = (karts.firstOrNull { it.id == id }?.boostLeft ?: 0f) > 0f

    /** True when Invincibility Star is active for [id]. */
    fun isStarActive(id: String): Boolean = (karts.firstOrNull { it.id == id }?.starLeft ?: 0f) > 0f

    /** Player ids ordered by total progress descending. */
    fun leaderboard(): List<String> = karts.sortedByDescending { it.progress }.map { it.id }

    /** The winner: first across the line once [finished]. */
    fun winner(): String? = if (finished) karts.maxByOrNull { it.progress }?.id else null

    fun setControl(
        playerId: String,
        control: KartControl,
    ) {
        controls[playerId] = control
    }

    /** Fire the held item for [playerId]. True only on the rising edge. */
    fun useItem(playerId: String): Boolean {
        val held = controls[playerId]?.itemUse == true
        val was = itemLatch[playerId] ?: false
        itemLatch[playerId] = held
        if (!held || was) return false
        val kart = karts.firstOrNull { it.id == playerId } ?: return true
        when (kart.heldItem) {
            KartItem.MUSHROOM -> kart.boostLeft = maxOf(kart.boostLeft, 1.6f)
            KartItem.STAR -> kart.starLeft = maxOf(kart.starLeft, 6.5f)
            KartItem.GREEN_SHELL, KartItem.RED_SHELL, KartItem.BANANA -> kart.boostLeft = maxOf(kart.boostLeft, 0.35f)
            KartItem.NONE -> Unit
        }
        kart.heldItem = KartItem.NONE
        return true
    }

    /** Advance the race by [dtSeconds]. */
    fun tick(dtSeconds: Float) {
        if (!dtSeconds.isFinite()) return
        val dt = dtSeconds.coerceIn(0f, 1f)
        if (dt <= 0f) return
        val baseTop = TOP_SPEED * speedClass.speedMultiplier
        val leaderProgress = karts.maxOfOrNull { it.progress } ?: 0f
        for (kart in karts) {
            if (lapOf(kart) >= laps) continue
            if (kart.boostLeft > 0f) kart.boostLeft = (kart.boostLeft - dt).coerceAtLeast(0f)
            if (kart.starLeft > 0f) kart.starLeft = (kart.starLeft - dt).coerceAtLeast(0f)
            val speed =
                if (kart.ai) {
                    val deficitLaps = (leaderProgress - kart.progress) / TRACK_LENGTH
                    val pace =
                        (effectiveAiPace(kart.wobble, deficitLaps.coerceAtLeast(0f)) * speedClass.aiPaceMultiplier)
                            .coerceAtMost(AI_PACE_MAX)
                    baseTop * pace
                } else {
                    tickHumanSpeed(kart, baseTop, dt)
                }
            kart.speed = speed
            kart.progress = (kart.progress + speed * dt).coerceAtLeast(0f)
            maybeDealItem(kart)
        }
    }

    private fun tickHumanSpeed(
        kart: Kart,
        baseTop: Float,
        dt: Float,
    ): Float {
        val control = controls[kart.id] ?: KartControl.NEUTRAL
        val throttle = finiteClamp(control.throttle, 0f, 1f)
        val steering = finiteClamp(control.steering, -1f, 1f)
        val brake = finiteClamp(control.brake, 0f, 1f)
        val scrub = 1f - abs(steering) * (if (control.drift) 1f - DRIFT_KEEP else 0.18f)
        updateDrift(kart, control.drift, steering, throttle, dt)
        val mult = activeSpeedMultiplier(kart)
        return (baseTop * throttle * scrub * mult - baseTop * 0.5f * brake).coerceAtLeast(0f)
    }

    private fun finiteClamp(
        value: Float,
        min: Float,
        max: Float,
    ): Float = if (value.isFinite()) value.coerceIn(min, max) else 0f

    private fun updateDrift(
        kart: Kart,
        drifting: Boolean,
        steering: Float,
        throttle: Float,
        dt: Float,
    ) {
        if (drifting && abs(steering) > 0.35f && throttle > 0.4f) {
            kart.driftCharge += dt
            kart.driftTier =
                when {
                    kart.driftCharge >= DRIFT_TIER2_S -> 2
                    kart.driftCharge >= DRIFT_TIER1_S -> 1
                    else -> 0
                }
            return
        }
        if (kart.driftTier == 2) {
            kart.boostLeft = maxOf(kart.boostLeft, SUPER_BOOST_S)
        } else if (kart.driftTier == 1) {
            kart.boostLeft = maxOf(kart.boostLeft, MINI_BOOST_S)
        }
        kart.driftCharge = 0f
        kart.driftTier = 0
    }

    private fun activeSpeedMultiplier(kart: Kart): Float =
        when {
            kart.boostLeft > 0f -> 1.35f
            kart.starLeft > 0f -> 1.30f
            else -> 1f
        }

    private fun maybeDealItem(kart: Kart) {
        if (kart.ai || kart.heldItem != KartItem.NONE) return
        val bucket = (kart.progress / ITEM_BOX_INTERVAL).toInt()
        if (bucket > kart.lastBoxBucket) {
            kart.lastBoxBucket = bucket
            val pool =
                listOf(
                    KartItem.MUSHROOM,
                    KartItem.GREEN_SHELL,
                    KartItem.RED_SHELL,
                    KartItem.BANANA,
                    KartItem.STAR,
                )
            kart.heldItem = pool[bucket % pool.size]
        }
    }

    /** Which cup this race counts for, so results can bank progress. */
    fun cupIndex(cup: Int): Int = cup.mod(CUPS.size)
}
