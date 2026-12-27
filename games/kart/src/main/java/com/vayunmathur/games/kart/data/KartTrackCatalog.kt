package com.vayunmathur.games.kart.data

/** All 16 playable 3D circuits across 4 cups (Mushroom, Flower, Star, Crown). */
val TRACKS: List<KartTrack> =
    listOf(
        // Mushroom Cup (0..3)
        KartTrack(id = 0, cupId = 0, indexInCup = 0, name = "Sunset Oval", accentArgb = 0xFFE53935L, isOval = true),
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
        // Crown Cup (12..15)
        KartTrack(
            id = 12,
            cupId = 3,
            indexInCup = 0,
            name = "Crystal Cavern",
            accentArgb = 0xFF29B6F6L,
            controlPoints =
                listOf(
                    102f to -96f,
                    -14f to -108f,
                    -126f to -88f,
                    -178f to -14f,
                    -132f to 46f,
                    -162f to 108f,
                    -74f to 132f,
                    18f to 92f,
                    102f to 122f,
                    174f to 66f,
                    164f to -48f,
                ),
        ),
        KartTrack(
            id = 13,
            cupId = 3,
            indexInCup = 1,
            name = "Solar Spire",
            accentArgb = 0xFFFFB300L,
            controlPoints =
                listOf(
                    108f to -98f,
                    -8f to -112f,
                    -122f to -92f,
                    -182f to -22f,
                    -148f to 58f,
                    -74f to 98f,
                    8f to 52f,
                    82f to 114f,
                    164f to 82f,
                    180f to 4f,
                    154f to -70f,
                ),
        ),
        KartTrack(
            id = 14,
            cupId = 3,
            indexInCup = 2,
            name = "Frostbite Gorge",
            accentArgb = 0xFF81D4FAL,
            controlPoints =
                listOf(
                    100f to -96f,
                    -14f to -108f,
                    -128f to -90f,
                    -180f to -24f,
                    -130f to 34f,
                    -166f to 102f,
                    -78f to 134f,
                    14f to 90f,
                    96f to 124f,
                    174f to 68f,
                    164f to -46f,
                ),
        ),
        KartTrack(
            id = 15,
            cupId = 3,
            indexInCup = 3,
            name = "Prism Rainbow",
            accentArgb = 0xFFE040FBL,
            controlPoints =
                listOf(
                    112f to -100f,
                    -10f to -118f,
                    -132f to -98f,
                    -188f to -28f,
                    -134f to 32f,
                    -174f to 106f,
                    -86f to 142f,
                    10f to 92f,
                    96f to 134f,
                    182f to 76f,
                    150f to 6f,
                    182f to -72f,
                ),
        ),
    )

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
            tracks =
                TRACKS.filter {
                    it.cupId ==
                        0
                },
        ),
        KartCup(
            id = 1,
            name = "Flower Cup",
            trackCount = 4,
            shortName = "Flower",
            tracks =
                TRACKS.filter {
                    it.cupId ==
                        1
                },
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
