package com.vayunmathur.games.kart.domain

import com.vayunmathur.games.kart.data.AiDifficulty
import com.vayunmathur.games.kart.data.CUPS
import com.vayunmathur.games.kart.data.GameMode
import com.vayunmathur.games.kart.data.ItemRule
import com.vayunmathur.games.kart.data.KartItem
import com.vayunmathur.games.kart.data.SpeedClass
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Software fallback race/battle model matching the native Rust engine's 5 speed classes,
 * 3-tier drift mini-turbos, coins, double item slots, 18 items, Time Trials, and Battle Modes.
 */
@Suppress("TooManyFunctions")
class PlaceholderRace(
    val playerIds: List<String>,
    val laps: Int = 3,
    private val aiCount: Int = 3,
    val speedClass: SpeedClass = SpeedClass.CC_100,
    val trackId: Int = 0,
    val gameMode: GameMode = GameMode.GRAND_PRIX,
    val aiDifficulty: AiDifficulty = AiDifficulty.NORMAL,
    val itemRule: ItemRule = ItemRule.NORMAL,
    val autoAccelerate: Boolean = false,
) {
    /** Shared constants and helpers for PlaceholderRace. */
    companion object {
        const val TRACK_LENGTH = 1000f
        const val TOP_SPEED = 40f
        const val DRIFT_KEEP = 0.88f
        const val AI_PACE = 0.78f
        const val RUBBER_GAIN = 0.02f
        const val RUBBER_STEP = 0.05f
        const val AI_PACE_MAX = 0.96f
        const val BATTLE_DURATION_S = 90f

        private const val DRIFT_TIER1_S = 0.70f
        private const val DRIFT_TIER2_S = 1.50f
        private const val DRIFT_TIER3_S = 2.45f
        private const val MINI_BOOST_S = 0.95f
        private const val SUPER_BOOST_S = 1.75f
        private const val ULTRA_BOOST_S = 2.50f
        private const val ITEM_BOX_INTERVAL = 250f
        private const val COIN_INTERVAL = 140f
        private const val KM_PER_UNIT = 3.6f
        private const val HIDDEN_PLACEMENT_START_FRACTION = 0.78f

        fun rubberBoost(deficitLaps: Float): Float {
            if (deficitLaps <= 0f) return 0f
            return floor(deficitLaps / RUBBER_STEP) * RUBBER_GAIN
        }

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
        var bulletLeft: Float = 0f,
        var phantomLeft: Float = 0f,
        var heldItem: KartItem = KartItem.NONE,
        var itemCharges: Int = 0,
        var secondaryItem: KartItem = KartItem.NONE,
        var coins: Int = 0,
        var balloons: Int = 3,
        var battleScore: Int = 0,
        var lastBoxBucket: Int = 0,
        var lastCoinBucket: Int = 0,
    )

    private val effectiveAi = if (gameMode == GameMode.TIME_TRIALS) 0 else aiCount

    private val karts =
        (
            playerIds.map { id ->
                Kart(
                    id = id,
                    ai = false,
                    heldItem = if (gameMode == GameMode.TIME_TRIALS) KartItem.TRIPLE_TURBO else KartItem.NONE,
                    itemCharges = if (gameMode == GameMode.TIME_TRIALS) 3 else 0,
                )
            } +
                List(effectiveAi) { i ->
                    Kart("ai-$i", ai = true, wobble = 0.90f + 0.015f * i)
                }
        ).toMutableList()

    private val controls = mutableMapOf<String, KartControl>()
    private val itemLatch = mutableMapOf<String, Boolean>()
    var battleTimeLeftS: Float = BATTLE_DURATION_S
        private set

    val finished: Boolean
        get() =
            if (gameMode.isBattle) battleTimeLeftS <= 0f else karts.any { lapOf(it) >= laps }

    fun lapOf(id: String): Int = karts.firstOrNull { it.id == id }?.let { lapOf(it) } ?: 0

    private fun lapOf(kart: Kart): Int = (kart.progress / TRACK_LENGTH).toInt()

    fun lapProgress(id: String): Float {
        val kart = karts.firstOrNull { it.id == id } ?: return 0f
        return ((kart.progress % TRACK_LENGTH) / TRACK_LENGTH).coerceIn(0f, 1f)
    }

    /** True while [id] is inside the final-stretch hidden-placement zone on the final lap. */
    fun isPlacementHidden(id: String): Boolean {
        if (gameMode.isBattle || gameMode == GameMode.TIME_TRIALS) return false
        val kart = karts.firstOrNull { it.id == id } ?: return false
        val currentLap = lapOf(kart)
        if (currentLap >= laps) return false
        return currentLap == laps - 1 && lapProgress(id) >= HIDDEN_PLACEMENT_START_FRACTION
    }

    fun speedKmh(id: String): Int =
        karts.firstOrNull { it.id == id }?.let { (it.speed * KM_PER_UNIT).roundToInt().coerceAtLeast(0) } ?: 0

    fun heldItem(id: String): KartItem = karts.firstOrNull { it.id == id }?.heldItem ?: KartItem.NONE

    fun secondaryItem(id: String): KartItem = karts.firstOrNull { it.id == id }?.secondaryItem ?: KartItem.NONE

    fun itemCharges(id: String): Int = karts.firstOrNull { it.id == id }?.itemCharges ?: 0

    fun coins(id: String): Int = karts.firstOrNull { it.id == id }?.coins ?: 0

    fun balloons(id: String): Int = karts.firstOrNull { it.id == id }?.balloons ?: 3

    fun battleScore(id: String): Int = karts.firstOrNull { it.id == id }?.battleScore ?: 0

    fun driftCharge(id: String): Float =
        karts.firstOrNull { it.id == id }?.let { (it.driftCharge / DRIFT_TIER3_S).coerceIn(0f, 1f) } ?: 0f

    fun driftTier(id: String): Int = karts.firstOrNull { it.id == id }?.driftTier ?: 0

    fun isBoosting(id: String): Boolean = (karts.firstOrNull { it.id == id }?.boostLeft ?: 0f) > 0f

    fun isStarActive(id: String): Boolean = (karts.firstOrNull { it.id == id }?.starLeft ?: 0f) > 0f

    fun isBulletActive(id: String): Boolean = (karts.firstOrNull { it.id == id }?.bulletLeft ?: 0f) > 0f

    fun leaderboard(): List<String> =
        if (gameMode.isBattle) {
            karts
                .sortedWith(
                    compareByDescending<Kart> { it.battleScore }.thenByDescending { it.balloons },
                ).map { it.id }
        } else {
            karts.sortedByDescending { it.progress }.map { it.id }
        }

    fun winner(): String? = if (finished) leaderboard().firstOrNull() else null

    fun applyRocketStart(
        playerId: String,
        tier: Int,
    ) {
        val kart = karts.firstOrNull { it.id == playerId } ?: return
        if (tier == KartRules.ROCKET_PERFECT) kart.boostLeft = maxOf(kart.boostLeft, 1.4f)
    }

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
        applyItemEffect(kart, playerId)
        kart.itemCharges = (kart.itemCharges - 1).coerceAtLeast(0)
        if (kart.itemCharges == 0) {
            kart.heldItem = kart.secondaryItem
            kart.itemCharges = initialCharges(kart.heldItem)
            kart.secondaryItem = KartItem.NONE
        }
        return true
    }

    private fun applyItemEffect(
        kart: Kart,
        playerId: String,
    ) {
        when (kart.heldItem) {
            KartItem.TURBO_CELL, KartItem.TRIPLE_TURBO, KartItem.OVERDRIVE_CORE ->
                kart.boostLeft = maxOf(kart.boostLeft, 1.6f)
            KartItem.SOLAR_PRISM -> kart.starLeft = maxOf(kart.starLeft, 6.5f)
            KartItem.ROCKET_POD -> kart.bulletLeft = maxOf(kart.bulletLeft, 4.5f)
            KartItem.SOOT_CLOUD -> kart.phantomLeft = maxOf(kart.phantomLeft, 5.0f)
            KartItem.KADO_TOKEN -> applyCoinPack(kart)
            KartItem.NONE -> Unit
            else -> applyOffensiveItem(kart, playerId)
        }
    }

    private fun applyCoinPack(kart: Kart) {
        val cap = if (gameMode == GameMode.COIN_RUNNERS) 99 else 10
        kart.coins = (kart.coins + 2).coerceAtMost(cap)
        if (gameMode == GameMode.COIN_RUNNERS) kart.battleScore = kart.coins
    }

    private fun applyOffensiveItem(
        kart: Kart,
        playerId: String,
    ) {
        kart.boostLeft = maxOf(kart.boostLeft, 0.35f)
        if (gameMode != GameMode.BALLOON_BATTLE) return
        kart.battleScore += 1
        karts.firstOrNull { it.id != playerId && it.balloons > 0 }?.let { rival ->
            rival.balloons = (rival.balloons - 1).coerceAtLeast(0)
        }
    }

    /** Advance the race or battle by [dtSeconds]. */
    fun tick(dtSeconds: Float) {
        if (!dtSeconds.isFinite()) return
        val dt = dtSeconds.coerceIn(0f, 1f)
        if (dt <= 0f) return
        if (gameMode.isBattle) {
            battleTimeLeftS = (battleTimeLeftS - dt).coerceAtLeast(0f)
        }
        val baseTop = TOP_SPEED * speedClass.speedMultiplier
        val leaderProgress = karts.maxOfOrNull { it.progress } ?: 0f
        for (kart in karts) {
            if (!gameMode.isBattle && lapOf(kart) >= laps) continue
            if (kart.boostLeft > 0f) kart.boostLeft = (kart.boostLeft - dt).coerceAtLeast(0f)
            if (kart.starLeft > 0f) kart.starLeft = (kart.starLeft - dt).coerceAtLeast(0f)
            if (kart.bulletLeft > 0f) kart.bulletLeft = (kart.bulletLeft - dt).coerceAtLeast(0f)
            if (kart.phantomLeft > 0f) kart.phantomLeft = (kart.phantomLeft - dt).coerceAtLeast(0f)
            val coinMult = 1f + 0.01f * kart.coins.coerceAtMost(10)
            val speed =
                if (kart.ai) {
                    val deficitLaps = (leaderProgress - kart.progress) / TRACK_LENGTH
                    val pace =
                        (
                            effectiveAiPace(kart.wobble, deficitLaps.coerceAtLeast(0f)) *
                                speedClass.aiPaceMultiplier * aiDifficulty.paceMultiplier
                        ).coerceAtMost(AI_PACE_MAX)
                    baseTop * pace * coinMult
                } else {
                    tickHumanSpeed(kart, baseTop * coinMult, dt)
                }
            kart.speed = speed
            kart.progress = (kart.progress + speed * dt).coerceAtLeast(0f)
            maybeCollectCoin(kart)
            maybeDealItem(kart)
        }
    }

    private fun tickHumanSpeed(
        kart: Kart,
        baseTop: Float,
        dt: Float,
    ): Float {
        val control = controls[kart.id] ?: KartControl.NEUTRAL
        val rawThrottle = finiteClamp(control.throttle, 0f, 1f)
        val brake = finiteClamp(control.brake, 0f, 1f)
        val throttle = if (autoAccelerate && rawThrottle <= 0.01f && brake <= 0.01f) 1f else rawThrottle
        val steering = finiteClamp(control.steering, -1f, 1f)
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
                    kart.driftCharge >= DRIFT_TIER3_S -> 3
                    kart.driftCharge >= DRIFT_TIER2_S -> 2
                    kart.driftCharge >= DRIFT_TIER1_S -> 1
                    else -> 0
                }
            return
        }
        when (kart.driftTier) {
            3 -> kart.boostLeft = maxOf(kart.boostLeft, ULTRA_BOOST_S)
            2 -> kart.boostLeft = maxOf(kart.boostLeft, SUPER_BOOST_S)
            1 -> kart.boostLeft = maxOf(kart.boostLeft, MINI_BOOST_S)
        }
        kart.driftCharge = 0f
        kart.driftTier = 0
    }

    private fun activeSpeedMultiplier(kart: Kart): Float =
        when {
            kart.bulletLeft > 0f -> 1.65f
            kart.boostLeft > 0f -> 1.35f
            kart.starLeft > 0f -> 1.30f
            else -> 1f
        }

    private fun maybeCollectCoin(kart: Kart) {
        val bucket = (kart.progress / COIN_INTERVAL).toInt()
        if (bucket > kart.lastCoinBucket) {
            kart.lastCoinBucket = bucket
            val cap = if (gameMode == GameMode.COIN_RUNNERS) 99 else 10
            kart.coins = (kart.coins + 1).coerceAtMost(cap)
            if (gameMode == GameMode.COIN_RUNNERS) kart.battleScore = kart.coins
        }
    }

    private fun maybeDealItem(kart: Kart) {
        if (kart.ai || itemRule == ItemRule.NO_ITEMS || gameMode == GameMode.TIME_TRIALS) return
        val bucket = (kart.progress / ITEM_BOX_INTERVAL).toInt()
        if (bucket > kart.lastBoxBucket) {
            kart.lastBoxBucket = bucket
            val pool =
                when (itemRule) {
                    ItemRule.SHELLS_ONLY ->
                        listOf(KartItem.BUMPER_DISC, KartItem.SEEKER_DRONE, KartItem.TRIPLE_DISCS, KartItem.SKY_STRIKER)
                    else ->
                        listOf(
                            KartItem.TURBO_CELL,
                            KartItem.TRIPLE_TURBO,
                            KartItem.BUMPER_DISC,
                            KartItem.SEEKER_DRONE,
                            KartItem.SKY_STRIKER,
                            KartItem.SLIME_POD,
                            KartItem.SPARK_MINE,
                            KartItem.SHOCK_RING,
                            KartItem.SOLAR_PRISM,
                            KartItem.KADO_TOKEN,
                        )
                }
            val item = pool[bucket % pool.size]
            if (kart.heldItem == KartItem.NONE) {
                kart.heldItem = item
                kart.itemCharges = initialCharges(item)
            } else if (kart.secondaryItem == KartItem.NONE) {
                kart.secondaryItem = item
            }
        }
    }

    private fun initialCharges(item: KartItem): Int =
        when (item) {
            KartItem.NONE -> 0
            KartItem.TRIPLE_TURBO, KartItem.TRIPLE_DISCS, KartItem.TRIPLE_SEEKERS, KartItem.TRIPLE_SLIME -> 3
            else -> 1
        }

    fun cupIndex(cup: Int): Int = cup.mod(CUPS.size)
}
