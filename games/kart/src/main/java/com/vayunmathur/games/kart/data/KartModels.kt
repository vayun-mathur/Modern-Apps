package com.vayunmathur.games.kart.data

/** Engine speed class controlling top speed and AI pace. */
enum class SpeedClass(
    val id: Int,
    val cc: Int,
    val speedMultiplier: Float,
    val aiPaceMultiplier: Float,
) {
    CC_50(id = 0, cc = 50, speedMultiplier = 0.82f, aiPaceMultiplier = 0.88f),
    CC_100(id = 1, cc = 100, speedMultiplier = 1.00f, aiPaceMultiplier = 1.00f),
    CC_150(id = 2, cc = 150, speedMultiplier = 1.22f, aiPaceMultiplier = 1.07f),
    ;

    /** Shared helpers for SpeedClass. */
    companion object {
        /** Decode a persisted or wire integer id, defaulting to [CC_100]. */
        fun fromId(id: Int): SpeedClass = entries.firstOrNull { it.id == id } ?: CC_100
    }
}

/** Held race item mirroring Rust `items::HeldItem`. */
enum class KartItem(
    val wireName: String,
) {
    NONE("none"),
    MUSHROOM("mushroom"),
    GREEN_SHELL("green_shell"),
    RED_SHELL("red_shell"),
    BANANA("banana"),
    STAR("star"),
    ;

    /** Shared helpers for KartItem. */
    companion object {
        /** Decode the wire token emitted by `kart_engine`, defaulting to [NONE]. */
        fun fromWire(value: String?): KartItem = entries.firstOrNull { it.wireName == value } ?: NONE
    }
}

/**
 * One playable 3D circuit matching `track_catalog.rs` / `track_catalog_star.rs` 1:1.
 *
 * [controlPoints] are the exact 2D `(x, z)` spline control vertices so the Lobby
 * track preview and live Race minimap draw the identical circuit shape without
 * requiring the native library to be loaded.
 */
data class KartTrack(
    val id: Int,
    val cupId: Int,
    val indexInCup: Int,
    val name: String,
    val accentArgb: Long,
    val isOval: Boolean = false,
    val controlPoints: List<Pair<Float, Float>> = emptyList(),
)

/** A grand-prix cup containing four distinct 3D tracks. */
data class KartCup(
    val id: Int,
    val name: String,
    val trackCount: Int,
    val shortName: String = name.removeSuffix(" Cup"),
    val tracks: List<KartTrack> = emptyList(),
)

/** All twelve playable circuits across the three cups. */
val TRACKS: List<KartTrack> =
    listOf(
        // Mushroom Cup (0..3)
        KartTrack(
            id = 0,
            cupId = 0,
            indexInCup = 0,
            name = "Sunset Oval",
            accentArgb = 0xFFE53935L,
            isOval = true,
        ),
        KartTrack(
            id = 1,
            cupId = 0,
            indexInCup = 1,
            name = "Meadow Circuit",
            accentArgb = 0xFF43A047L,
            controlPoints =
                listOf(
                    80f to -75f,
                    0f to -80f,
                    -95f to -70f,
                    -145f to -20f,
                    -130f to 55f,
                    -60f to 80f,
                    -10f to 42f,
                    45f to 85f,
                    125f to 72f,
                    148f to 5f,
                    130f to -60f,
                ),
        ),
        KartTrack(
            id = 2,
            cupId = 0,
            indexInCup = 2,
            name = "Palm Coast",
            accentArgb = 0xFF00ACC1L,
            controlPoints =
                listOf(
                    90f to -85f,
                    0f to -90f,
                    -105f to -85f,
                    -155f to -35f,
                    -140f to 35f,
                    -80f to 50f,
                    -45f to 105f,
                    35f to 118f,
                    115f to 85f,
                    155f to 20f,
                    140f to -55f,
                ),
        ),
        KartTrack(
            id = 3,
            cupId = 0,
            indexInCup = 3,
            name = "Canyon Switchback",
            accentArgb = 0xFFFB8C00L,
            controlPoints =
                listOf(
                    85f to -88f,
                    -10f to -95f,
                    -110f to -80f,
                    -160f to -25f,
                    -115f to 22f,
                    -155f to 82f,
                    -80f to 118f,
                    10f to 90f,
                    80f to 110f,
                    155f to 65f,
                    150f to -25f,
                ),
        ),
        // Flower Cup (4..7)
        KartTrack(
            id = 4,
            cupId = 1,
            indexInCup = 0,
            name = "Alpine Pass",
            accentArgb = 0xFF1E88E5L,
            controlPoints =
                listOf(
                    85f to -90f,
                    -15f to -98f,
                    -115f to -82f,
                    -165f to -18f,
                    -138f to 58f,
                    -68f to 88f,
                    0f to 48f,
                    68f to 98f,
                    148f to 72f,
                    162f to -5f,
                    135f to -72f,
                ),
        ),
        KartTrack(
            id = 5,
            cupId = 1,
            indexInCup = 1,
            name = "Sakura Gardens",
            accentArgb = 0xFFEC407AL,
            controlPoints =
                listOf(
                    82f to -86f,
                    -12f to -96f,
                    -104f to -82f,
                    -148f to -24f,
                    -102f to 24f,
                    -140f to 86f,
                    -64f to 118f,
                    24f to 82f,
                    102f to 108f,
                    158f to 48f,
                    142f to -45f,
                ),
        ),
        KartTrack(
            id = 6,
            cupId = 1,
            indexInCup = 2,
            name = "Harbor Docks",
            accentArgb = 0xFF546E7AL,
            controlPoints =
                listOf(
                    105f to -82f,
                    0f to -82f,
                    -110f to -82f,
                    -152f to -42f,
                    -152f to 48f,
                    -105f to 88f,
                    -35f to 52f,
                    35f to 96f,
                    128f to 92f,
                    160f to 38f,
                    155f to -44f,
                ),
        ),
        KartTrack(
            id = 7,
            cupId = 1,
            indexInCup = 3,
            name = "Emerald Valley",
            accentArgb = 0xFF2E7D32L,
            controlPoints =
                listOf(
                    92f to -90f,
                    0f to -102f,
                    -105f to -88f,
                    -162f to -35f,
                    -135f to 35f,
                    -75f to 65f,
                    -20f to 118f,
                    68f to 112f,
                    115f to 58f,
                    162f to 18f,
                    152f to -62f,
                ),
        ),
        // Star Cup (8..11)
        KartTrack(
            id = 8,
            cupId = 2,
            indexInCup = 0,
            name = "Magma Ridge",
            accentArgb = 0xFFFF5722L,
            controlPoints =
                listOf(
                    95f to -95f,
                    -10f to -108f,
                    -118f to -90f,
                    -172f to -25f,
                    -125f to 32f,
                    -162f to 95f,
                    -80f to 128f,
                    10f to 86f,
                    92f to 118f,
                    168f to 62f,
                    158f to -36f,
                ),
        ),
        KartTrack(
            id = 9,
            cupId = 2,
            indexInCup = 1,
            name = "Neon Speedway",
            accentArgb = 0xFF00E5FFL,
            controlPoints =
                listOf(
                    115f to -88f,
                    0f to -96f,
                    -125f to -86f,
                    -178f to -18f,
                    -152f to 68f,
                    -70f to 102f,
                    15f to 66f,
                    95f to 106f,
                    176f to 58f,
                    178f to -35f,
                ),
        ),
        KartTrack(
            id = 10,
            cupId = 2,
            indexInCup = 2,
            name = "Cloud Citadel",
            accentArgb = 0xFFFFCA28L,
            controlPoints =
                listOf(
                    98f to -96f,
                    -12f to -110f,
                    -122f to -88f,
                    -175f to -16f,
                    -140f to 62f,
                    -68f to 96f,
                    0f to 48f,
                    74f to 108f,
                    156f to 82f,
                    176f to 4f,
                    148f to -72f,
                ),
        ),
        KartTrack(
            id = 11,
            cupId = 2,
            indexInCup = 3,
            name = "Starlight Grand Prix",
            accentArgb = 0xFFAB47BCL,
            controlPoints =
                listOf(
                    105f to -98f,
                    -10f to -112f,
                    -125f to -95f,
                    -180f to -28f,
                    -128f to 28f,
                    -168f to 98f,
                    -84f to 134f,
                    6f to 88f,
                    86f to 126f,
                    172f to 74f,
                    142f to 4f,
                    174f to -68f,
                ),
        ),
    )

/** The three grand-prix cups, each backed by four distinct 3D tracks. */
val CUPS =
    listOf(
        KartCup(
            id = 0,
            name = "Mushroom Cup",
            trackCount = 4,
            shortName = "Mushroom",
            tracks = TRACKS.filter { it.cupId == 0 },
        ),
        KartCup(
            id = 1,
            name = "Flower Cup",
            trackCount = 4,
            shortName = "Flower",
            tracks = TRACKS.filter { it.cupId == 1 },
        ),
        KartCup(
            id = 2,
            name = "Star Cup",
            trackCount = 4,
            shortName = "Star",
            tracks = TRACKS.filter { it.cupId == 2 },
        ),
    )

/**
 * Where the player stands and which race configuration is selected.
 *
 * [currentCup] selects the cup, [selectedTrack] selects the track index (`0..3`)
 * within that cup, and [speedClass] selects 50cc / 100cc / 150cc.
 */
data class KartProgress(
    val currentCup: Int = 0,
    val racesWon: Int = 0,
    val bestLapMs: Long = 0L,
    val selectedTrack: Int = 0,
    val speedClass: SpeedClass = SpeedClass.CC_100,
)
