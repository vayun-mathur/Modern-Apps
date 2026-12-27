package com.vayunmathur.games.hub.data

import com.vayunmathur.games.hub.data.entities.YUU_ACCENT_COLORS
import com.vayunmathur.games.hub.data.entities.YUU_ACCESSORY_COLORS
import com.vayunmathur.games.hub.data.entities.YUU_EYE_COLORS
import com.vayunmathur.games.hub.data.entities.YUU_HAIR_COLORS
import com.vayunmathur.games.hub.data.entities.YUU_MOUTH_COLORS
import com.vayunmathur.games.hub.data.entities.YUU_OUTFIT_COLORS
import com.vayunmathur.games.hub.data.entities.YUU_SKIN_TONES
import com.vayunmathur.games.hub.data.entities.YuuFaceConfig
import com.vayunmathur.library.avatar.yuu.YUU_POSES
import kotlin.random.Random

/** One named starter template shown in Yuu Studio's quick-start preset strip. */
data class YuuStarterPreset(
    val id: String,
    val name: String,
    val config: YuuFaceConfig,
)

/** Curated starter templates showcasing distinct hair, headwear, glasses, outfits, and poses. */
val YUU_STARTER_PRESETS: List<YuuStarterPreset> =
    listOf(
        YuuStarterPreset(
            id = "explorer",
            name = "Explorer",
            config =
                YuuFaceConfig(
                    faceShape = 0,
                    skinTone = YUU_SKIN_TONES[3],
                    hairStyle = 1,
                    hairColor = YUU_HAIR_COLORS[1],
                    eyeStyle = 0,
                    eyeColor = YUU_EYE_COLORS[2],
                    browStyle = 0,
                    mouthStyle = 0,
                    hatStyle = 1,
                    hatColor = YUU_OUTFIT_COLORS[2],
                    outfitStyle = 1,
                    shirtColor = YUU_OUTFIT_COLORS[2],
                    accentColor = YUU_ACCENT_COLORS[2],
                    blushStyle = 1,
                    poseId = "wave",
                ),
        ),
        YuuStarterPreset(
            id = "racer",
            name = "Racer",
            config =
                YuuFaceConfig(
                    faceShape = 2,
                    skinTone = YUU_SKIN_TONES[1],
                    hairStyle = 2,
                    hairColor = YUU_HAIR_COLORS[0],
                    eyeStyle = 3,
                    eyeColor = YUU_EYE_COLORS[0],
                    browStyle = 4,
                    mouthStyle = 4,
                    glassesStyle = 3,
                    glassesColor = YUU_ACCESSORY_COLORS[0],
                    outfitStyle = 2,
                    shirtColor = YUU_OUTFIT_COLORS[1],
                    accentColor = YUU_ACCENT_COLORS[0],
                    poseId = "hero",
                ),
        ),
        YuuStarterPreset(
            id = "cozy",
            name = "Cozy",
            config =
                YuuFaceConfig(
                    faceShape = 1,
                    skinTone = YUU_SKIN_TONES[4],
                    hairStyle = 3,
                    hairColor = YUU_HAIR_COLORS[2],
                    eyeStyle = 2,
                    eyeColor = YUU_EYE_COLORS[1],
                    mouthStyle = 0,
                    glassesStyle = 1,
                    glassesColor = YUU_ACCESSORY_COLORS[1],
                    hatStyle = 2,
                    hatColor = YUU_OUTFIT_COLORS[3],
                    outfitStyle = 1,
                    shirtColor = YUU_OUTFIT_COLORS[8],
                    accentColor = YUU_ACCENT_COLORS[0],
                    blushStyle = 2,
                    poseId = "peace",
                ),
        ),
        YuuStarterPreset(
            id = "royal",
            name = "Royal",
            config =
                YuuFaceConfig(
                    faceShape = 4,
                    skinTone = YUU_SKIN_TONES[6],
                    hairStyle = 5,
                    hairColor = YUU_HAIR_COLORS[0],
                    eyeStyle = 5,
                    eyeColor = YUU_EYE_COLORS[3],
                    browStyle = 2,
                    mouthStyle = 1,
                    hatStyle = 3,
                    hatColor = YUU_OUTFIT_COLORS[4],
                    outfitStyle = 2,
                    shirtColor = YUU_OUTFIT_COLORS[4],
                    accentColor = YUU_ACCENT_COLORS[2],
                    poseId = "cheer",
                ),
        ),
        YuuStarterPreset(
            id = "dj",
            name = "DJ",
            config =
                YuuFaceConfig(
                    faceShape = 5,
                    skinTone = YUU_SKIN_TONES[5],
                    hairStyle = 6,
                    hairColor = YUU_HAIR_COLORS[7],
                    eyeStyle = 4,
                    eyeColor = YUU_EYE_COLORS[2],
                    mouthStyle = 3,
                    glassesStyle = 2,
                    glassesColor = YUU_ACCESSORY_COLORS[4],
                    hatStyle = 4,
                    hatColor = YUU_OUTFIT_COLORS[5],
                    outfitStyle = 0,
                    shirtColor = YUU_OUTFIT_COLORS[7],
                    accentColor = YUU_ACCENT_COLORS[4],
                    poseId = "laugh",
                ),
        ),
        YuuStarterPreset(
            id = "athlete",
            name = "Athlete",
            config =
                YuuFaceConfig(
                    faceShape = 3,
                    skinTone = YUU_SKIN_TONES[2],
                    hairStyle = 0,
                    hairColor = YUU_HAIR_COLORS[3],
                    eyeStyle = 1,
                    eyeColor = YUU_EYE_COLORS[3],
                    browStyle = 1,
                    mouthStyle = 1,
                    beardStyle = 4,
                    hatStyle = 5,
                    hatColor = YUU_OUTFIT_COLORS[0],
                    outfitStyle = 3,
                    shirtColor = YUU_OUTFIT_COLORS[0],
                    accentColor = YUU_ACCENT_COLORS[0],
                    poseId = "hero",
                ),
        ),
    )

/** Generates a harmonious randomized [YuuFaceConfig] using [random] (seedable for tests). */
fun randomizeYuuConfig(random: Random = Random.Default): YuuFaceConfig {
    val hairColor = YUU_HAIR_COLORS[random.nextInt(YUU_HAIR_COLORS.size)]
    val shirtColor = YUU_OUTFIT_COLORS[random.nextInt(YUU_OUTFIT_COLORS.size)]
    val accentColor = YUU_ACCENT_COLORS[random.nextInt(YUU_ACCENT_COLORS.size)]
    return YuuFaceConfig(
        faceShape = random.nextInt(YuuFaceConfig.FACE_SHAPES),
        skinTone = YUU_SKIN_TONES[random.nextInt(YUU_SKIN_TONES.size)],
        earSize = random.nextBalanced(),
        bodyHeight = random.nextBalanced(),
        bodyWeight = random.nextBalanced(),
        hairStyle = random.nextInt(YuuFaceConfig.HAIR_STYLES),
        hairColor = hairColor,
        eyeStyle = random.nextInt(6),
        eyeColor = YUU_EYE_COLORS[random.nextInt(YUU_EYE_COLORS.size)],
        eyeSize = random.nextBalanced(),
        eyeSpacing = random.nextBalanced(),
        eyeHeight = random.nextBalanced(),
        eyeRotation = random.nextBalanced(),
        browStyle = random.nextInt(5),
        browColor = hairColor,
        browHeight = random.nextBalanced(),
        browRotation = random.nextBalanced(),
        noseStyle = random.nextInt(5),
        noseHeight = random.nextBalanced(),
        mouthStyle = random.nextInt(5),
        mouthColor = YUU_MOUTH_COLORS[random.nextInt(YUU_MOUTH_COLORS.size)],
        mouthSize = random.nextBalanced(),
        mouthHeight = random.nextBalanced(),
        glassesStyle = if (random.nextFloat() < 0.35f) 1 + random.nextInt(5) else 0,
        glassesColor = YUU_ACCESSORY_COLORS[random.nextInt(YUU_ACCESSORY_COLORS.size)],
        beardStyle = if (random.nextFloat() < 0.25f) 1 + random.nextInt(4) else 0,
        hatStyle = if (random.nextFloat() < 0.45f) 1 + random.nextInt(YuuFaceConfig.HAT_STYLES) else 0,
        hatColor = YUU_OUTFIT_COLORS[random.nextInt(YUU_OUTFIT_COLORS.size)],
        outfitStyle = random.nextInt(YuuFaceConfig.OUTFIT_STYLES),
        shirtColor = shirtColor,
        accentColor = accentColor,
        moleStyle = if (random.nextFloat() < 0.15f) 1 + random.nextInt(YuuFaceConfig.MOLE_STYLES) else 0,
        wrinkleStyle = 0,
        blushStyle = if (random.nextFloat() < 0.35f) 1 + random.nextInt(YuuFaceConfig.BLUSH_STYLES) else 0,
        poseId = YUU_POSES[random.nextInt(YUU_POSES.size)].id,
    )
}

private fun Random.nextBalanced(): Float = 0.3f + nextFloat() * 0.4f
