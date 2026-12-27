package com.vayunmathur.games.hub.ui.yuu

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import com.vayunmathur.games.hub.data.entities.YuuFaceConfig
import com.vayunmathur.games.hub.data.entities.decodeYuuConfig
import com.vayunmathur.games.hub.data.entities.encode

/** Mutable observable draft mirroring [YuuFaceConfig] for Yuu Studio editing. */
class YuuDraft private constructor(
    initial: YuuFaceConfig,
) {
    var faceShape by mutableIntStateOf(initial.faceShape)
    var skinTone by mutableLongStateOf(initial.skinTone)
    var earSize by mutableFloatStateOf(initial.earSize)
    var bodyHeight by mutableFloatStateOf(initial.bodyHeight)
    var bodyWeight by mutableFloatStateOf(initial.bodyWeight)
    var hairStyle by mutableIntStateOf(initial.hairStyle)
    var hairColor by mutableLongStateOf(initial.hairColor)
    var eyeStyle by mutableIntStateOf(initial.eyeStyle)
    var eyeColor by mutableLongStateOf(initial.eyeColor)
    var eyeSize by mutableFloatStateOf(initial.eyeSize)
    var eyeSpacing by mutableFloatStateOf(initial.eyeSpacing)
    var eyeHeight by mutableFloatStateOf(initial.eyeHeight)
    var eyeRotation by mutableFloatStateOf(initial.eyeRotation)
    var browStyle by mutableIntStateOf(initial.browStyle)
    var browColor by mutableLongStateOf(initial.browColor)
    var browHeight by mutableFloatStateOf(initial.browHeight)
    var browRotation by mutableFloatStateOf(initial.browRotation)
    var noseStyle by mutableIntStateOf(initial.noseStyle)
    var noseHeight by mutableFloatStateOf(initial.noseHeight)
    var mouthStyle by mutableIntStateOf(initial.mouthStyle)
    var mouthColor by mutableLongStateOf(initial.mouthColor)
    var mouthSize by mutableFloatStateOf(initial.mouthSize)
    var mouthHeight by mutableFloatStateOf(initial.mouthHeight)
    var glassesStyle by mutableIntStateOf(initial.glassesStyle)
    var glassesColor by mutableLongStateOf(initial.glassesColor)
    var beardStyle by mutableIntStateOf(initial.beardStyle)
    var hatStyle by mutableIntStateOf(initial.hatStyle)
    var hatColor by mutableLongStateOf(initial.hatColor)
    var outfitStyle by mutableIntStateOf(initial.outfitStyle)
    var shirtColor by mutableLongStateOf(initial.shirtColor)
    var accentColor by mutableLongStateOf(initial.accentColor)
    var moleStyle by mutableIntStateOf(initial.moleStyle)
    var wrinkleStyle by mutableIntStateOf(initial.wrinkleStyle)
    var blushStyle by mutableIntStateOf(initial.blushStyle)
    var poseId by mutableStateOf(initial.poseId)

    /** Replaces all draft fields from [config] (used by Starter Presets and Randomize). */
    fun applyConfig(config: YuuFaceConfig) {
        faceShape = config.faceShape
        skinTone = config.skinTone
        earSize = config.earSize
        bodyHeight = config.bodyHeight
        bodyWeight = config.bodyWeight
        hairStyle = config.hairStyle
        hairColor = config.hairColor
        eyeStyle = config.eyeStyle
        eyeColor = config.eyeColor
        eyeSize = config.eyeSize
        eyeSpacing = config.eyeSpacing
        eyeHeight = config.eyeHeight
        eyeRotation = config.eyeRotation
        browStyle = config.browStyle
        browColor = config.browColor
        browHeight = config.browHeight
        browRotation = config.browRotation
        noseStyle = config.noseStyle
        noseHeight = config.noseHeight
        mouthStyle = config.mouthStyle
        mouthColor = config.mouthColor
        mouthSize = config.mouthSize
        mouthHeight = config.mouthHeight
        glassesStyle = config.glassesStyle
        glassesColor = config.glassesColor
        beardStyle = config.beardStyle
        hatStyle = config.hatStyle
        hatColor = config.hatColor
        outfitStyle = config.outfitStyle
        shirtColor = config.shirtColor
        accentColor = config.accentColor
        moleStyle = config.moleStyle
        wrinkleStyle = config.wrinkleStyle
        blushStyle = config.blushStyle
        poseId = config.poseId
    }

    /** Captures an immutable [YuuFaceConfig] snapshot from the current draft values. */
    fun toConfig() =
        YuuFaceConfig(
            faceShape = faceShape,
            skinTone = skinTone,
            earSize = earSize,
            bodyHeight = bodyHeight,
            bodyWeight = bodyWeight,
            hairStyle = hairStyle,
            hairColor = hairColor,
            eyeStyle = eyeStyle,
            eyeColor = eyeColor,
            eyeSize = eyeSize,
            eyeSpacing = eyeSpacing,
            eyeHeight = eyeHeight,
            eyeRotation = eyeRotation,
            browStyle = browStyle,
            browColor = browColor,
            browHeight = browHeight,
            browRotation = browRotation,
            noseStyle = noseStyle,
            noseHeight = noseHeight,
            mouthStyle = mouthStyle,
            mouthColor = mouthColor,
            mouthSize = mouthSize,
            mouthHeight = mouthHeight,
            glassesStyle = glassesStyle,
            glassesColor = glassesColor,
            beardStyle = beardStyle,
            hatStyle = hatStyle,
            hatColor = hatColor,
            outfitStyle = outfitStyle,
            shirtColor = shirtColor,
            accentColor = accentColor,
            moleStyle = moleStyle,
            wrinkleStyle = wrinkleStyle,
            blushStyle = blushStyle,
            poseId = poseId,
        )

    /** Shared saver & factory for [YuuDraft]. */
    companion object {
        val Saver: Saver<YuuDraft, String> =
            Saver(
                save = { it.toConfig().encode() },
                restore = { from(it.decodeYuuConfig()) },
            )

        fun from(config: YuuFaceConfig): YuuDraft = YuuDraft(config)
    }
}
