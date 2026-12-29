package com.vayunmathur.games.kart.data

private const val MODE_ID_BALLOON = 3
private const val MODE_ID_COINS = 4
private const val AI_PACE_EASY = 0.88f
private const val AI_PACE_HARD = 1.09f
private const val ITEM_RULE_NONE_ID = 3
private const val TROPHY_RANK_GOLD = 3

/** Engine speed class controlling top speed, AI pace, mirroring, and 200cc brake-drifting. */
enum class SpeedClass(
    val id: Int,
    val cc: Int,
    val speedMultiplier: Float,
    val aiPaceMultiplier: Float,
    val isMirrored: Boolean = false,
) {
    CC_50(id = 0, cc = 50, speedMultiplier = 0.82f, aiPaceMultiplier = 0.86f),
    CC_100(id = 1, cc = 100, speedMultiplier = 1.00f, aiPaceMultiplier = 0.98f),
    CC_150(id = 2, cc = 150, speedMultiplier = 1.22f, aiPaceMultiplier = 1.06f),
    MIRROR_150(id = 3, cc = 150, speedMultiplier = 1.22f, aiPaceMultiplier = 1.06f, isMirrored = true),
    CC_200(id = 4, cc = 200, speedMultiplier = 1.48f, aiPaceMultiplier = 1.12f),
    ;

    /** Shared helpers for SpeedClass. */
    companion object {
        /** Decode a persisted or wire integer id, defaulting to [CC_100]. */
        fun fromId(id: Int): SpeedClass = entries.firstOrNull { it.id == id } ?: CC_100
    }
}

/** Playable game modes mirroring Rust `race_config::GameMode`. */
enum class GameMode(
    val id: Int,
) {
    GRAND_PRIX(0),
    VS_RACE(1),
    TIME_TRIALS(2),
    BALLOON_BATTLE(MODE_ID_BALLOON),
    COIN_RUNNERS(MODE_ID_COINS),
    ;

    /** True for timed arena battle modes. */
    val isBattle: Boolean get() = this == BALLOON_BATTLE || this == COIN_RUNNERS

    /** Shared helpers for GameMode. */
    companion object {
        fun fromId(id: Int): GameMode = entries.firstOrNull { it.id == id } ?: GRAND_PRIX
    }
}

/** AI difficulty tier for VS Race and Battle modes. */
enum class AiDifficulty(
    val id: Int,
    val paceMultiplier: Float,
) {
    EASY(0, AI_PACE_EASY),
    NORMAL(1, 1.00f),
    HARD(2, AI_PACE_HARD),
    ;

    /** Shared helpers for AiDifficulty. */
    companion object {
        fun fromId(id: Int): AiDifficulty = entries.firstOrNull { it.id == id } ?: NORMAL
    }
}

/** Item pool rule set for VS Race and Battle modes. */
enum class ItemRule(
    val id: Int,
) {
    NORMAL(0),
    FRANTIC(1),
    SHELLS_ONLY(2),
    NO_ITEMS(ITEM_RULE_NONE_ID),
    ;

    /** Shared helpers for ItemRule. */
    companion object {
        fun fromId(id: Int): ItemRule = entries.firstOrNull { it.id == id } ?: NORMAL
    }
}

/** All 18 original Kado-universe held race items mirroring Rust `items::HeldItem`. */
enum class KartItem(
    val wireName: String,
) {
    NONE("none"),
    TURBO_CELL("turbo_cell"),
    TRIPLE_TURBO("triple_turbo"),
    OVERDRIVE_CORE("overdrive_core"),
    BUMPER_DISC("bumper_disc"),
    TRIPLE_DISCS("triple_discs"),
    SEEKER_DRONE("seeker_drone"),
    TRIPLE_SEEKERS("triple_seekers"),
    SKY_STRIKER("sky_striker"),
    SLIME_POD("slime_pod"),
    TRIPLE_SLIME("triple_slime"),
    SPARK_MINE("spark_mine"),
    SHOCK_RING("shock_ring"),
    EMP_PULSE("emp_pulse"),
    ROCKET_POD("rocket_pod"),
    SOLAR_PRISM("solar_prism"),
    KADO_TOKEN("kado_token"),
    SOOT_CLOUD("soot_cloud"),
    ;

    /** Shared helpers for KartItem. */
    companion object {
        /** Decode the wire token emitted by `kart_engine`, defaulting to [NONE]. */
        fun fromWire(value: String?): KartItem = entries.firstOrNull { it.wireName == value } ?: NONE
    }
}

/** Grand Prix championship cup trophy rank. */
enum class CupTrophy(
    val rank: Int,
) {
    NONE(0),
    BRONZE(1),
    SILVER(2),
    GOLD(TROPHY_RANK_GOLD),
    ;

    /** Shared helpers for CupTrophy. */
    companion object {
        fun fromRank(rank: Int): CupTrophy = entries.firstOrNull { it.rank == rank } ?: NONE
    }
}

/** Best persisted Grand Prix trophy and 1-3 star rating for one `(cupId, speedClassId)`. */
data class CupRecord(
    val trophy: CupTrophy = CupTrophy.NONE,
    val stars: Int = 0,
)

/** Best persisted Time Trials record + ghost keyframes for one circuit. */
data class TimeTrialRecord(
    val bestTotalMs: Long = 0L,
    val bestLapMs: Long = 0L,
    val ghostData: String = "",
)

/**
 * One branching split path along a track for 2D minimap rendering, matching Rust `SplitBranch`.
 */
data class KartSplitBranch(
    val startFrac: Float,
    val endFrac: Float,
    val lateralOffset: Float,
)

/**
 * One playable 3D circuit, sequential point-to-point run, or Battle Arena matching `track_catalog*.rs` 1:1.
 *
 * [controlPoints] are the exact 2D `(x, z)` spline vertices so Lobby previews and
 * live Race minimaps draw the identical silhouette without requiring native code.
 */
data class KartTrack(
    val id: Int,
    val cupId: Int,
    val indexInCup: Int,
    val name: String,
    val accentArgb: Long,
    val isOval: Boolean = false,
    val isArena: Boolean = false,
    val isPointToPoint: Boolean = false,
    val controlPoints: List<Pair<Float, Float>> = emptyList(),
    val splitBranches: List<KartSplitBranch> = emptyList(),
)

/** A grand-prix cup containing four distinct 3D tracks. */
data class KartCup(
    val id: Int,
    val name: String,
    val trackCount: Int,
    val shortName: String = name.removeSuffix(" Cup"),
    val tracks: List<KartTrack> = emptyList(),
)

/**
 * Persisted player setup, assists, vehicle build, cup records, and lifetime counters.
 */
data class KartProgress(
    val currentCup: Int = 0,
    val racesWon: Int = 0,
    val bestLapMs: Long = 0L,
    val selectedTrack: Int = 0,
    val speedClass: SpeedClass = SpeedClass.CC_100,
    val gameMode: GameMode = GameMode.GRAND_PRIX,
    val selectedArena: Int = 0,
    val aiDifficulty: AiDifficulty = AiDifficulty.NORMAL,
    val itemRule: ItemRule = ItemRule.NORMAL,
    val vsRaceCount: Int = 4,
    val build: KartBuild = KartBuild(),
    val autoAccelerate: Boolean = false,
    val smartSteering: Boolean = false,
    val audioMuted: Boolean = false,
    /** Keyed by `"cupId:speedClassId"`. */
    val cupRecords: Map<String, CupRecord> = emptyMap(),
    /** Keyed by circuit `trackId`. */
    val timeTrials: Map<Int, TimeTrialRecord> = emptyMap(),
) {
    /** Look up persisted trophy + stars for `(cupId, speedClass)`. */
    fun cupRecord(
        cupId: Int,
        sc: SpeedClass,
    ): CupRecord = cupRecords["$cupId:${sc.id}"] ?: CupRecord()

    /** Look up persisted Time Trial record for [trackId]. */
    fun timeTrialRecord(trackId: Int): TimeTrialRecord = timeTrials[trackId] ?: TimeTrialRecord()
}
