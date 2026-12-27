package com.vayunmathur.games.kart.data

private const val STAT_OFFSET = 3f
private const val STAT_RANGE = 11f
private const val STAT_MIN = 0.15f

/** Driver weight tier matching Rust `build_parts::WeightClass`. */
enum class WeightClass {
    LIGHT,
    MEDIUM,
    HEAVY,
}

/** One clean-room original driver (8 total across Light/Medium/Heavy). */
data class KartDriver(
    val id: Int,
    val name: String,
    val weightClass: WeightClass,
    val accentArgb: Long,
    val speed: Int,
    val accel: Int,
    val weight: Int,
    val handling: Int,
    val traction: Int,
)

/** One selectable vehicle part (Chassis, Tire Set, or Glider). */
data class KartPart(
    val id: Int,
    val name: String,
    val speed: Int,
    val accel: Int,
    val weight: Int,
    val handling: Int,
    val traction: Int,
)

/** Reserved driver id for a player's custom 3D Yuu avatar from Games Hub. */
const val YUU_DRIVER_ID = 8

/** Balanced middleweight stats for custom 3D Yuu avatar drivers (matches Rust `build_parts::YUU_DRIVER`). */
val YUU_DRIVER =
    KartDriver(
        id = YUU_DRIVER_ID,
        name = "My Yuu",
        weightClass = WeightClass.MEDIUM,
        accentArgb = 0xFF387AD6L,
        speed = 3,
        accel = 4,
        weight = 3,
        handling = 4,
        traction = 3,
    )

/** Selected driver + chassis + tires + glider persisted in `KartDataStore`. */
data class KartBuild(
    val driverId: Int = 2,
    val chassisId: Int = 0,
    val tireId: Int = 0,
    val gliderId: Int = 0,
) {
    /** True when the player selected their custom 3D Yuu avatar as driver. */
    val isYuu: Boolean get() = driverId == YUU_DRIVER_ID

    val driver: KartDriver get() = if (isYuu) YUU_DRIVER else DRIVERS[driverId.mod(DRIVERS.size)]
    val chassis: KartPart get() = CHASSIS[chassisId.mod(CHASSIS.size)]
    val tires: KartPart get() = TIRES[tireId.mod(TIRES.size)]
    val glider: KartPart get() = GLIDERS[gliderId.mod(GLIDERS.size)]

    /** Normalized 0..1 physics stats mirroring Rust `KartBuild::stats`. */
    fun stats(): KartBuildStats {
        val d = driver
        val c = chassis
        val t = tires
        val g = glider

        fun norm(raw: Int): Float = ((raw - STAT_OFFSET) / STAT_RANGE).coerceIn(STAT_MIN, 1f)
        return KartBuildStats(
            speed = norm(d.speed + c.speed + t.speed + g.speed),
            acceleration = norm(d.accel + c.accel + t.accel + g.accel),
            weight = norm(d.weight + c.weight + t.weight + g.weight),
            handling = norm(d.handling + c.handling + t.handling + g.handling),
            traction = norm(d.traction + c.traction + t.traction + g.traction),
        )
    }
}

/** 5 real physics stats rendered as live stat bars in the Kart Builder. */
data class KartBuildStats(
    val speed: Float,
    val acceleration: Float,
    val weight: Float,
    val handling: Float,
    val traction: Float,
)

/** All 8 original drivers matching Rust `build_parts::DRIVERS` 1:1. */
val DRIVERS: List<KartDriver> =
    listOf(
        KartDriver(
            0,
            "Pip",
            WeightClass.LIGHT,
            0xFF26C6DAL,
            speed = 2,
            accel = 5,
            weight = 1,
            handling = 5,
            traction = 4,
        ),
        KartDriver(
            1,
            "Zara",
            WeightClass.LIGHT,
            0xFFFF7043L,
            speed = 2,
            accel = 4,
            weight = 2,
            handling = 4,
            traction = 5,
        ),
        KartDriver(
            2,
            "Kai",
            WeightClass.MEDIUM,
            0xFFE53935L,
            speed = 3,
            accel = 3,
            weight = 3,
            handling = 3,
            traction = 3,
        ),
        KartDriver(
            3,
            "Nova",
            WeightClass.MEDIUM,
            0xFF2979FFL,
            speed = 4,
            accel = 3,
            weight = 3,
            handling = 3,
            traction = 2,
        ),
        KartDriver(
            4,
            "Sora",
            WeightClass.MEDIUM,
            0xFF43A047L,
            speed = 3,
            accel = 4,
            weight = 2,
            handling = 4,
            traction = 3,
        ),
        KartDriver(
            5,
            "Riku",
            WeightClass.MEDIUM,
            0xFFAB47BCL,
            speed = 3,
            accel = 3,
            weight = 3,
            handling = 4,
            traction = 3,
        ),
        KartDriver(
            6,
            "Titan",
            WeightClass.HEAVY,
            0xFFFB8C00L,
            speed = 5,
            accel = 2,
            weight = 5,
            handling = 2,
            traction = 2,
        ),
        KartDriver(
            7,
            "Atlas",
            WeightClass.HEAVY,
            0xFF90A4AEL,
            speed = 5,
            accel = 1,
            weight = 5,
            handling = 2,
            traction = 3,
        ),
    )

/** All 4 chassis bodies matching Rust `build_parts::CHASSIS` 1:1. */
val CHASSIS: List<KartPart> =
    listOf(
        KartPart(0, "Classic Kart", speed = 2, accel = 3, weight = 2, handling = 3, traction = 3),
        KartPart(1, "Turbo Bike", speed = 3, accel = 3, weight = 1, handling = 4, traction = 2),
        KartPart(2, "Dune Buggy", speed = 2, accel = 2, weight = 3, handling = 2, traction = 4),
        KartPart(3, "Aero Racer", speed = 4, accel = 2, weight = 3, handling = 2, traction = 2),
    )

/** All 4 tire sets matching Rust `build_parts::TIRES` 1:1. */
val TIRES: List<KartPart> =
    listOf(
        KartPart(0, "Standard", speed = 2, accel = 2, weight = 2, handling = 2, traction = 2),
        KartPart(1, "Monster", speed = 2, accel = 1, weight = 3, handling = 1, traction = 3),
        KartPart(2, "Slick", speed = 3, accel = 1, weight = 2, handling = 2, traction = 1),
        KartPart(3, "Mini Roller", speed = 1, accel = 3, weight = 1, handling = 3, traction = 2),
    )

/** All 3 gliders matching Rust `build_parts::GLIDERS` 1:1. */
val GLIDERS: List<KartPart> =
    listOf(
        KartPart(0, "Aero Wing", speed = 2, accel = 1, weight = 1, handling = 1, traction = 1),
        KartPart(1, "Parafoil", speed = 1, accel = 2, weight = 1, handling = 2, traction = 1),
        KartPart(2, "Star Kite", speed = 1, accel = 1, weight = 2, handling = 1, traction = 2),
    )
