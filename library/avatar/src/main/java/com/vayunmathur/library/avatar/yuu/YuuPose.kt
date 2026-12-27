package com.vayunmathur.library.avatar.yuu

import kotlinx.serialization.Serializable

/**
 * A named preset 3D pose: per-joint rotations over the rest skeleton.
 * Mirrors the Rust `YuuPose` in `src/main/rust/src/pose.rs` — the engine
 * owns the authoritative preset list; this is the Kotlin gallery view of it.
 */
@Serializable
data class YuuPose(
    val id: String,
    val name: String,
)

/** The 8-pose preset gallery, in gallery order. Must match Rust `preset_poses`. */
val YUU_POSES =
    listOf(
        YuuPose("idle", "Idle"),
        YuuPose("wave", "Wave"),
        YuuPose("cheer", "Cheer"),
        YuuPose("peace", "Peace"),
        YuuPose("think", "Think"),
        YuuPose("shrug", "Shrug"),
        YuuPose("laugh", "Laugh"),
        YuuPose("hero", "Hero"),
    )

/** Fallback when a stored pose id is unknown. */
const val YUU_POSE_DEFAULT = "idle"

/** Maps legacy v1 pose ids onto the canonical 8-pose ids; unknown ids fall back to [YUU_POSE_DEFAULT]. */
fun normalizeYuuPoseId(poseId: String?): String =
    when (poseId) {
        null, "" -> YUU_POSE_DEFAULT
        "cheering" -> "cheer"
        "thinking" -> "think"
        "thumbs_up" -> "hero"
        else -> YUU_POSES.firstOrNull { it.id == poseId }?.id ?: YUU_POSE_DEFAULT
    }

/** Display name for [poseId] (resolving legacy aliases and falling back to Idle). */
fun yuuPoseName(poseId: String?): String {
    val canonical = normalizeYuuPoseId(poseId)
    return YUU_POSES.firstOrNull { it.id == canonical }?.name ?: YUU_POSES.first().name
}
