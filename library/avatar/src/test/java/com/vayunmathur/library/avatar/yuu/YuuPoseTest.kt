package com.vayunmathur.library.avatar.yuu

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class YuuPoseTest {
    @Test
    fun `gallery lists all eight expressive presets in order`() {
        assertEquals(
            listOf("idle", "wave", "cheer", "peace", "think", "shrug", "laugh", "hero"),
            YUU_POSES.map { it.id },
        )
        assertEquals(
            listOf("Idle", "Wave", "Cheer", "Peace", "Think", "Shrug", "Laugh", "Hero"),
            YUU_POSES.map { it.name },
        )
    }

    @Test
    fun `pose ids are unique and non blank`() {
        assertEquals(YUU_POSES.size, YUU_POSES.map { it.id }.toSet().size)
        assertTrue(YUU_POSES.all { it.id.isNotBlank() && it.name.isNotBlank() })
    }

    @Test
    fun `default pose is the idle preset`() {
        assertEquals("idle", YUU_POSE_DEFAULT)
        assertTrue(YUU_POSES.any { it.id == YUU_POSE_DEFAULT }, "default must be a real preset")
        assertEquals(YUU_POSES.first().id, YUU_POSE_DEFAULT)
    }

    @Test
    fun `legacy aliases and unknown pose ids normalize cleanly`() {
        assertEquals("cheer", normalizeYuuPoseId("cheering"))
        assertEquals("think", normalizeYuuPoseId("thinking"))
        assertEquals("hero", normalizeYuuPoseId("thumbs_up"))
        assertEquals("peace", normalizeYuuPoseId("peace"))
        assertEquals("idle", normalizeYuuPoseId(null))
        assertEquals("idle", normalizeYuuPoseId("unknown-pose"))
        assertEquals("Cheer", yuuPoseName("cheering"))
        assertEquals("Hero", yuuPoseName("hero"))
        assertEquals("Idle", yuuPoseName(null))
    }

    @Test
    fun `pose is a serializable data class`() {
        val pose = YuuPose("wave", "Wave")
        assertEquals(pose, YuuPose("wave", "Wave"))
        assertNotEquals(pose, YuuPose("idle", "Wave"))
        assertEquals(pose.copy(name = "Waving"), YuuPose("wave", "Waving"))
        val json = Json.encodeToString(YuuPose.serializer(), pose)
        assertEquals(pose, Json.decodeFromString(YuuPose.serializer(), json))
        assertTrue(json.contains("\"wave\""))
    }

    @Test
    fun `every gallery pose survives a json round trip`() {
        for (pose in YUU_POSES) {
            val decoded =
                Json.decodeFromString(
                    YuuPose.serializer(),
                    Json.encodeToString(YuuPose.serializer(), pose),
                )
            assertEquals(pose, decoded)
        }
    }
}
