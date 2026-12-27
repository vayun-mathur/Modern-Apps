package com.vayunmathur.games.hub.data.entities

import com.vayunmathur.library.avatar.yuu.normalizeYuuPoseId
import kotlinx.serialization.Serializable

/**
 * Portable appearance description for a Yuu avatar, stored as JSON in [YuuEntity.configJson].
 *
 * Indices are positional (0..count-1 for always-present parts; 0 = none for optional
 * accessories/extras), colors are ARGB longs from the fixed palettes below, and tweaks are
 * normalized 0..1 floats. All newly added fields carry defaults so previously saved rows
 * deserialize cleanly without any Room migration.
 */
@Serializable
data class YuuFaceConfig(
    val faceShape: Int = 0,
    val skinTone: Long = YUU_SKIN_TONES[DEFAULT_SKIN_TONE_INDEX],
    val earSize: Float = 0.5f,
    val bodyHeight: Float = 0.5f,
    val bodyWeight: Float = 0.5f,
    val hairStyle: Int = 0,
    val hairColor: Long = YUU_HAIR_COLORS[0],
    val eyeStyle: Int = 0,
    val eyeColor: Long = YUU_EYE_COLORS[0],
    val eyeSize: Float = 0.5f,
    val eyeSpacing: Float = 0.5f,
    val eyeHeight: Float = 0.5f,
    val eyeRotation: Float = 0.5f,
    val browStyle: Int = 0,
    val browColor: Long = YUU_HAIR_COLORS[0],
    val browHeight: Float = 0.5f,
    val browRotation: Float = 0.5f,
    val noseStyle: Int = 0,
    val noseHeight: Float = 0.5f,
    val mouthStyle: Int = 0,
    val mouthColor: Long = YUU_MOUTH_COLORS[0],
    val mouthSize: Float = 0.5f,
    val mouthHeight: Float = 0.5f,
    val glassesStyle: Int = 0,
    val glassesColor: Long = YUU_ACCESSORY_COLORS[0],
    val beardStyle: Int = 0,
    val hatStyle: Int = 0,
    val hatColor: Long = YUU_OUTFIT_COLORS[0],
    val outfitStyle: Int = 0,
    val shirtColor: Long = YUU_OUTFIT_COLORS[0],
    val accentColor: Long = YUU_ACCENT_COLORS[0],
    val moleStyle: Int = 0,
    val wrinkleStyle: Int = 0,
    val blushStyle: Int = 0,
    val poseId: String? = null,
) {
    /** Clamps all style indices, floats, and pose id into valid ranges. */
    fun sanitized(): YuuFaceConfig =
        copy(
            faceShape = faceShape.coerceIn(0, FACE_SHAPES - 1),
            earSize = earSize.coerceFinite(0.5f),
            bodyHeight = bodyHeight.coerceFinite(0.5f),
            bodyWeight = bodyWeight.coerceFinite(0.5f),
            hairStyle = hairStyle.coerceIn(0, HAIR_STYLES - 1),
            eyeStyle = eyeStyle.coerceIn(0, EYE_STYLES - 1),
            eyeSize = eyeSize.coerceFinite(0.5f),
            eyeSpacing = eyeSpacing.coerceFinite(0.5f),
            eyeHeight = eyeHeight.coerceFinite(0.5f),
            eyeRotation = eyeRotation.coerceFinite(0.5f),
            browStyle = browStyle.coerceIn(0, BROW_STYLES - 1),
            browHeight = browHeight.coerceFinite(0.5f),
            browRotation = browRotation.coerceFinite(0.5f),
            noseStyle = noseStyle.coerceIn(0, NOSE_STYLES - 1),
            noseHeight = noseHeight.coerceFinite(0.5f),
            mouthStyle = mouthStyle.coerceIn(0, MOUTH_STYLES - 1),
            mouthSize = mouthSize.coerceFinite(0.5f),
            mouthHeight = mouthHeight.coerceFinite(0.5f),
            glassesStyle = glassesStyle.coerceIn(0, GLASSES_STYLES),
            beardStyle = beardStyle.coerceIn(0, BEARD_STYLES),
            hatStyle = hatStyle.coerceIn(0, HAT_STYLES),
            outfitStyle = outfitStyle.coerceIn(0, OUTFIT_STYLES - 1),
            moleStyle = moleStyle.coerceIn(0, MOLE_STYLES),
            wrinkleStyle = wrinkleStyle.coerceIn(0, WRINKLE_STYLES),
            blushStyle = blushStyle.coerceIn(0, BLUSH_STYLES),
            poseId = poseId?.let { normalizeYuuPoseId(it) },
        )

    /** Shared constants and helpers for YuuFaceConfig. */
    companion object {
        const val DEFAULT_SKIN_TONE_INDEX = 3
        const val FACE_SHAPES = 8
        const val HAIR_STYLES = 12
        const val EYE_STYLES = 12
        const val BROW_STYLES = 8
        const val NOSE_STYLES = 8
        const val MOUTH_STYLES = 12
        const val GLASSES_STYLES = 6
        const val BEARD_STYLES = 5
        const val HAT_STYLES = 5
        const val OUTFIT_STYLES = 4
        const val MOLE_STYLES = 4
        const val WRINKLE_STYLES = 4
        const val BLUSH_STYLES = 3

        /** 0 means "none" for optional accessories/extras; core parts start at real variants. */
        const val NONE = 0

        val DEFAULT = YuuFaceConfig()
    }
}

private fun Float.coerceFinite(default: Float): Float = if (isFinite()) coerceIn(0f, 1f) else default

/** Fixed skin tones (ARGB). */
val YUU_SKIN_TONES =
    listOf(
        0xFFFFE3D3L,
        0xFFFFD7B8L,
        0xFFF5C99BL,
        0xFFE8B48AL,
        0xFFD69E73L,
        0xFFB07B4FL,
        0xFF7D5233L,
        0xFF4E2F1DL,
    )

/** Fixed hair / brow colors (ARGB). */
val YUU_HAIR_COLORS =
    listOf(
        0xFF2B2B2BL,
        0xFF5A3A22L,
        0xFF8A5A2BL,
        0xFFD9A441L,
        0xFFB34A2BL,
        0xFF7A7A7AL,
        0xFFE8E8E8L,
        0xFF4A6FA5L,
    )

/** Fixed eye iris colors (ARGB). */
val YUU_EYE_COLORS =
    listOf(
        0xFF2B2B2BL,
        0xFF5A3A22L,
        0xFF4A6FA5L,
        0xFF3E8E5AL,
        0xFF7A7A7AL,
    )

/** Fixed mouth / lip colors (ARGB). */
val YUU_MOUTH_COLORS =
    listOf(
        0xFFB34A4AL,
        0xFFD97B7BL,
        0xFF8E3B3BL,
        0xFF5A2B2BL,
    )

/** Primary outfit & hat colors (ARGB). */
val YUU_OUTFIT_COLORS =
    listOf(
        0xFF387AD6L,
        0xFFD9443EL,
        0xFF2F9B66L,
        0xFFE69B2EL,
        0xFF7B52C7L,
        0xFF258D99L,
        0xFFC73E78L,
        0xFF374352L,
        0xFFE06D53L,
        0xFF4D6B3CL,
    )

/** Secondary collar / trim / hat accent colors (ARGB). */
val YUU_ACCENT_COLORS =
    listOf(
        0xFFF0F2F7L,
        0xFF262B33L,
        0xFFF5C43DL,
        0xFF7CC4FAL,
        0xFF7BE0B0L,
        0xFFFF928BL,
        0xFFC8A6FFL,
        0xFFB8C2CCL,
    )

/** Glasses frame colors (ARGB). */
val YUU_ACCESSORY_COLORS =
    listOf(
        0xFF262A30L,
        0xFF6B4226L,
        0xFFD4A63AL,
        0xFFAAB4C0L,
        0xFF2B4C7EL,
        0xFFA62C2BL,
    )
