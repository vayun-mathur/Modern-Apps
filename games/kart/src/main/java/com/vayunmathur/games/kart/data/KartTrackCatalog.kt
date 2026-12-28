package com.vayunmathur.games.kart.data

/** All 16 playable 3D tracks across 4 cups (Mushroom, Flower, Star, Crown). */
val TRACKS: List<KartTrack> = EARLY_TRACKS + LATE_TRACKS

/** Dedicated 3D Battle Arenas (ids 16..17). */
val ARENAS: List<KartTrack> =
    listOf(
        KartTrack(
            id = 16,
            cupId = -1,
            indexInCup = 0,
            name = "Neon Courtyard",
            accentArgb = 0xFF00E5FFL,
            isArena = true,
        ),
        KartTrack(
            id = 17,
            cupId = -1,
            indexInCup = 1,
            name = "Sky Stadium",
            accentArgb = 0xFFFFCA28L,
            isArena = true,
        ),
    )

/** The four grand-prix cups, each backed by four distinct 3D tracks. */
val CUPS: List<KartCup> =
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
        KartCup(
            id = 3,
            name = "Crown Cup",
            trackCount = 4,
            shortName = "Crown",
            tracks = TRACKS.filter { it.cupId == 3 },
        ),
    )
