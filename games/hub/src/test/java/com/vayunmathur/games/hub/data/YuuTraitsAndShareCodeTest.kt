package com.vayunmathur.games.hub.data

import com.vayunmathur.games.hub.data.entities.YUU_ACCENT_COLORS
import com.vayunmathur.games.hub.data.entities.YUU_ACCESSORY_COLORS
import com.vayunmathur.games.hub.data.entities.YUU_OUTFIT_COLORS
import com.vayunmathur.games.hub.data.entities.YuuFaceConfig
import com.vayunmathur.games.hub.data.entities.decodeYuuConfig
import com.vayunmathur.games.hub.data.entities.encode
import com.vayunmathur.library.avatar.yuu.YUU_POSES
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class YuuTraitsAndShareCodeTest {
    @Test
    fun legacyV1JsonDeserializesWithSensibleDefaults() {
        val v1Json =
            """{"faceShape":3,"hairStyle":5,"eyeStyle":2,""" +
                """"glassesStyle":1,"beardStyle":2,"poseId":"cheering"}"""
        val decoded = v1Json.decodeYuuConfig()
        assertEquals(3, decoded.faceShape)
        assertEquals(5, decoded.hairStyle)
        assertEquals(2, decoded.eyeStyle)
        assertEquals(1, decoded.glassesStyle)
        assertEquals(2, decoded.beardStyle)
        assertEquals(0, decoded.hatStyle)
        assertEquals(0, decoded.outfitStyle)
        assertEquals(YUU_OUTFIT_COLORS[0], decoded.shirtColor)
        assertEquals(YUU_ACCENT_COLORS[0], decoded.accentColor)
        assertEquals(YUU_ACCESSORY_COLORS[0], decoded.glassesColor)
        assertEquals("cheer", decoded.sanitized().poseId)
    }

    @Test
    fun expandedConfigRoundTripsThroughJsonAndSanitizesOutOfBoundsValues() {
        val rich =
            YuuFaceConfig(
                faceShape = 4,
                hairStyle = 6,
                eyeStyle = 5,
                mouthStyle = 3,
                glassesStyle = 3,
                glassesColor = YUU_ACCESSORY_COLORS[2],
                beardStyle = 3,
                hatStyle = 3,
                hatColor = YUU_OUTFIT_COLORS[4],
                outfitStyle = 2,
                shirtColor = YUU_OUTFIT_COLORS[1],
                accentColor = YUU_ACCENT_COLORS[2],
                poseId = "hero",
            )
        assertEquals(rich, rich.encode().decodeYuuConfig())

        val wild =
            YuuFaceConfig(
                faceShape = 99,
                hairStyle = -5,
                earSize = Float.NaN,
                bodyHeight = 4.5f,
                bodyWeight = -2.0f,
                hatStyle = 42,
                outfitStyle = -3,
                poseId = "thumbs_up",
            ).sanitized()
        assertEquals(YuuFaceConfig.FACE_SHAPES - 1, wild.faceShape)
        assertEquals(0, wild.hairStyle)
        assertEquals(0.5f, wild.earSize)
        assertEquals(1.0f, wild.bodyHeight)
        assertEquals(0.0f, wild.bodyWeight)
        assertEquals(YuuFaceConfig.HAT_STYLES, wild.hatStyle)
        assertEquals(0, wild.outfitStyle)
        assertEquals("hero", wild.poseId)
    }

    @Test
    fun shareCodeRoundTripsAllPresetsAndHandlesWhitespace() {
        for (preset in YUU_STARTER_PRESETS) {
            val code = YuuShareCode.encode(preset.name, preset.config)
            assertTrue(code.startsWith(YuuShareCode.PREFIX), "code for ${preset.name} must carry version prefix")
            val decoded = YuuShareCode.decode("  $code \n ")
            assertNotNull(decoded, "code for ${preset.name} must decode")
            assertEquals(preset.name, decoded.name)
            assertEquals(preset.config.sanitized(), decoded.config)
        }
    }

    @Test
    fun shareCodeRejectsMalformedOversizedAndBlankInputs() {
        val badInputs =
            listOf(
                "",
                "   ",
                "YUU1:",
                "YUU2:e30",
                "not-a-code",
                "YUU1:!!!invalid-base64!!!",
                "YUU1:e30", // valid JSON `{}` missing required fields
                "YUU1:" + "A".repeat(2100),
            )
        for (bad in badInputs) {
            assertNull(YuuShareCode.decode(bad), "malformed input $bad must return null")
        }
    }

    @Test
    fun starterPresetsAndSeededRandomizerStaySyncedWithEightPoses() {
        val canonicalPoseIds = YUU_POSES.map { it.id }.toSet()
        assertEquals(8, canonicalPoseIds.size)
        assertEquals(
            setOf("idle", "wave", "cheer", "peace", "think", "shrug", "laugh", "hero"),
            canonicalPoseIds,
        )
        assertTrue(YUU_STARTER_PRESETS.size >= 6)
        for (preset in YUU_STARTER_PRESETS) {
            assertTrue(preset.config.poseId in canonicalPoseIds, "preset ${preset.id} pose must be canonical")
        }
        val a = randomizeYuuConfig(Random(42))
        val b = randomizeYuuConfig(Random(42))
        val c = randomizeYuuConfig(Random(99))
        assertEquals(a, b, "seeded randomizer must be deterministic")
        assertNotEquals(a, c)
        assertTrue(a.poseId in canonicalPoseIds)
    }
}
