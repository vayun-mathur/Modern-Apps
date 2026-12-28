package com.vayunmathur.games.kart.domain

import com.vayunmathur.games.kart.data.ALL_DRIVERS
import com.vayunmathur.games.kart.data.ARENAS
import com.vayunmathur.games.kart.data.CHASSIS
import com.vayunmathur.games.kart.data.CUPS
import com.vayunmathur.games.kart.data.CupTrophy
import com.vayunmathur.games.kart.data.DRIVERS
import com.vayunmathur.games.kart.data.GLIDERS
import com.vayunmathur.games.kart.data.GameMode
import com.vayunmathur.games.kart.data.ItemRule
import com.vayunmathur.games.kart.data.KartBuild
import com.vayunmathur.games.kart.data.KartItem
import com.vayunmathur.games.kart.data.SpeedClass
import com.vayunmathur.games.kart.data.TIRES
import com.vayunmathur.games.kart.data.TRACKS
import com.vayunmathur.games.kart.data.YUU_DRIVER_ID
import com.vayunmathur.games.kart.platform.KartAudio
import com.vayunmathur.games.kart.platform.parseNativeStandings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KartMk8dFeaturesTest {
    @Test
    fun grandPrixPointsAndCupTrophiesAndStars() {
        assertEquals(listOf(15, 12, 10, 9, 8, 7, 6, 5), KartRules.GRAND_PRIX_POINTS)
        val order = listOf("you", "ai-0", "ai-1", "ai-2", "ai-3", "ai-4", "ai-5", "ai-6")
        val pts = KartRules.scoreRaceOrder(order)
        assertEquals(15, pts["you"])
        assertEquals(5, pts["ai-6"])

        val gold3 = KartRules.evaluateCupAward(playerRank = 1, playerPoints = 60, raceCount = 4)
        assertEquals(CupTrophy.GOLD, gold3.trophy)
        assertEquals(3, gold3.stars)

        val gold2 = KartRules.evaluateCupAward(playerRank = 1, playerPoints = 54, raceCount = 4)
        assertEquals(CupTrophy.GOLD, gold2.trophy)
        assertEquals(2, gold2.stars)

        val silver = KartRules.evaluateCupAward(playerRank = 2, playerPoints = 48, raceCount = 4)
        assertEquals(CupTrophy.SILVER, silver.trophy)

        val bronze = KartRules.evaluateCupAward(playerRank = 3, playerPoints = 40, raceCount = 4)
        assertEquals(CupTrophy.BRONZE, bronze.trophy)
    }

    @Test
    fun rocketStartTimingAndKartBuilderStats() {
        assertEquals(
            KartRules.ROCKET_PERFECT,
            KartRules.evaluateRocketStart(gasDuringThree = false, gasDuringTwo = true),
        )
        assertEquals(KartRules.ROCKET_STALL, KartRules.evaluateRocketStart(gasDuringThree = true, gasDuringTwo = true))
        assertEquals(KartRules.ROCKET_NONE, KartRules.evaluateRocketStart(gasDuringThree = false, gasDuringTwo = false))

        assertEquals(4, CUPS.size)
        assertEquals(16, TRACKS.size)
        assertEquals(2, ARENAS.size)
        assertEquals(15, DRIVERS.size)
        assertEquals(16, ALL_DRIVERS.size)
        assertEquals(15, YUU_DRIVER_ID)
        assertEquals(
            listOf(
                "Kado",
                "Mida",
                "Korva",
                "Pando",
                "Vadi",
                "Madrin",
                "Rudo",
                "Tavi",
                "Gorda",
                "Tiku",
                "Odan",
                "Zavi",
                "Niru",
                "Dagan",
                "Zadro",
                "My Yuu",
            ),
            ALL_DRIVERS.map { it.name },
        )
        assertEquals(16, ALL_DRIVERS.map { it.name }.toSet().size)
        assertTrue(ALL_DRIVERS.all { it.species.isNotBlank() && it.bio.isNotBlank() && it.monogram.isNotBlank() })
        assertEquals(4, CHASSIS.size)
        assertEquals(4, TIRES.size)
        assertEquals(3, GLIDERS.size)

        val light = KartBuild(driverId = 1, chassisId = 1, tireId = 3, gliderId = 1).stats()
        val heavy = KartBuild(driverId = 13, chassisId = 3, tireId = 2, gliderId = 0).stats()
        assertTrue(heavy.speed > light.speed, "heavy aero slick build is faster")
        assertTrue(light.acceleration > heavy.acceleration, "light mini roller accelerates faster")
        assertTrue(light.handling > heavy.handling, "light bike handles sharper")
    }

    @Test
    fun mirroredMinimapAndArenaOutlinesAndPlaceholderModes() {
        assertTrue(TRACKS.count { it.isPointToPoint } >= 6, "at least 6 sequential Point-to-Point tracks")
        assertTrue(TRACKS.count { it.splitBranches.isNotEmpty() } >= 8, "at least 8 tracks with split paths")
        for (course in TRACKS + ARENAS) {
            val normal = KartMinimapMath.geometry(course, mirrored = false)
            val mirror = KartMinimapMath.geometry(course, mirrored = true)
            assertTrue(normal.primary.size >= 48)
            assertEquals(normal.primary.size, mirror.primary.size)
            assertEquals(!course.isPointToPoint, normal.isClosed)
            assertEquals(course.splitBranches.size, normal.splits.size)
            assertEquals(normal.splits.size, mirror.splits.size)
            assertTrue((normal.primary[0].first + mirror.primary[0].first - 1f) in -0.02f..0.02f)
            for (split in normal.splits) {
                assertTrue(split.size >= 10)
                assertTrue(split.all { (mx, mz) -> mx in 0.02f..0.98f && mz in 0.02f..0.98f })
            }
        }

        // Time Trials starts with Triple Mushroom and 0 AI.
        val tt = PlaceholderRace(playerIds = listOf("you"), aiCount = 7, gameMode = GameMode.TIME_TRIALS)
        assertEquals(listOf("you"), tt.leaderboard())
        assertEquals(KartItem.TRIPLE_MUSHROOM, tt.heldItem("you"))
        assertEquals(3, tt.itemCharges("you"))

        // Balloon Battle starts with 3 balloons & 8 racers; Coin Runners finishes on timer.
        val bb =
            PlaceholderRace(
                playerIds = listOf("you"),
                aiCount = 7,
                gameMode = GameMode.BALLOON_BATTLE,
                speedClass = SpeedClass.CC_200,
                itemRule = ItemRule.FRANTIC,
            )
        assertEquals(8, bb.leaderboard().size)
        assertEquals(3, bb.balloons("you"))
    }

    @Test
    fun proceduralAudioSynthesizersAndEnrichedStandingsParser() {
        val tone = KartAudio.synthTone(440f, 880f, durationMs = 100, gain = 0.25f)
        val chord = KartAudio.synthChord(floatArrayOf(440f, 554.37f, 659.25f), durationMs = 120, gain = 0.25f)
        val whoosh = KartAudio.synthWhoosh(200f, 900f, durationMs = 150, gain = 0.25f)
        val seq = KartAudio.synthSequence(listOf(523.25f to 50, 659.25f to 50), gain = 0.2f)
        assertTrue(tone.isNotEmpty() && tone.any { it != 0.toShort() })
        assertTrue(chord.isNotEmpty() && chord.any { it != 0.toShort() })
        assertTrue(whoosh.isNotEmpty() && whoosh.any { it != 0.toShort() })
        assertTrue(seq.size > tone.size / 2)

        val parsed =
            parseNativeStandings(
                """[{"player":"you","lap":2,"progress":0.75,"place":1,"speed":205,"item":"sonic_horn","secondary_item":"blue_shell","charges":1,"drift_charge":0.99,"drift_tier":3,"boost":true,"star":false,"wrong_way":false,"coins":9,"balloons":3,"battle_score":5,"battle_ms":42000,"gliding":true,"mag":true,"draft":true,"bullet":false,"phantom":true,"shrunk":false,"mirrored":true,"look_back":true,"sfx":7,"mx":0.42,"mz":0.61}]""",
            )
        assertEquals(1, parsed.size)
        val row = parsed[0]
        assertEquals(KartItem.SONIC_HORN, row.item)
        assertEquals(KartItem.BLUE_SHELL, row.secondaryItem)
        assertEquals(3, row.driftTier)
        assertEquals(9, row.coins)
        assertEquals(7, row.sfxEvents)
        assertTrue(row.gliding && row.inMagZone && row.drafting && row.phantom && row.mirrored && row.lookBack)
    }
}
