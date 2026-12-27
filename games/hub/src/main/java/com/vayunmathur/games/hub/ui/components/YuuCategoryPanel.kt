package com.vayunmathur.games.hub.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.hub.R
import com.vayunmathur.games.hub.data.YUU_STARTER_PRESETS
import com.vayunmathur.games.hub.data.entities.YUU_ACCENT_COLORS
import com.vayunmathur.games.hub.data.entities.YUU_ACCESSORY_COLORS
import com.vayunmathur.games.hub.data.entities.YUU_EYE_COLORS
import com.vayunmathur.games.hub.data.entities.YUU_HAIR_COLORS
import com.vayunmathur.games.hub.data.entities.YUU_MOUTH_COLORS
import com.vayunmathur.games.hub.data.entities.YUU_OUTFIT_COLORS
import com.vayunmathur.games.hub.data.entities.YUU_SKIN_TONES
import com.vayunmathur.games.hub.data.entities.YuuFaceConfig
import com.vayunmathur.games.hub.ui.yuu.YuuCategory
import com.vayunmathur.games.hub.ui.yuu.YuuDraft
import com.vayunmathur.library.ui.AssistChip
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text

/** Scrollable customization options zone for the active [YuuCategory] in Yuu Studio. */
@Composable
fun YuuCategoryPanel(
    category: YuuCategory,
    draft: YuuDraft,
    columns: Int,
    modifier: Modifier = Modifier,
    initialScrollPx: Int = 0,
) {
    Column(
        modifier = modifier.verticalScroll(rememberScrollState(initialScrollPx)),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        when (category) {
            YuuCategory.Face -> FaceCategoryContent(draft, columns)
            YuuCategory.Hair -> HairCategoryContent(draft, columns)
            YuuCategory.Eyes -> EyesCategoryContent(draft, columns)
            YuuCategory.Mouth -> MouthCategoryContent(draft, columns)
            YuuCategory.Accessories -> AccessoriesCategoryContent(draft, columns)
            YuuCategory.Outfit -> OutfitCategoryContent(draft, columns)
        }
    }
}

@Composable
private fun PanelHeading(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
private fun FaceCategoryContent(
    d: YuuDraft,
    columns: Int,
) {
    val shapeLabel = stringResource(R.string.yuu_face_shape)
    val toneLabel = stringResource(R.string.yuu_skin_tone)
    val base = d.toConfig()
    PanelHeading(shapeLabel)
    YuuVariantGrid(
        sectionLabel = shapeLabel,
        count = YuuFaceConfig.FACE_SHAPES,
        selectedIndex = d.faceShape,
        columns = columns,
        configFor = { base.copy(faceShape = it) },
        onSelect = { d.faceShape = it },
    )
    PanelHeading(toneLabel)
    YuuColorSwatches(toneLabel, YUU_SKIN_TONES, d.skinTone) { d.skinTone = it }
    PanelHeading(stringResource(R.string.yuu_starter_presets))
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(YUU_STARTER_PRESETS, key = { it.id }) { preset ->
            AssistChip(
                onClick = { d.applyConfig(preset.config) },
                label = { Text(preset.name) },
            )
        }
    }
    YuuTweakSlider(R.string.yuu_ear_size, d.earSize) { d.earSize = it }

    val blushLabel = stringResource(R.string.yuu_blush)
    PanelHeading(blushLabel)
    YuuVariantGrid(
        sectionLabel = blushLabel,
        count = YuuFaceConfig.BLUSH_STYLES,
        selectedIndex = d.blushStyle,
        columns = columns,
        configFor = { base.copy(blushStyle = it) },
        onSelect = { d.blushStyle = it },
        includeNone = true,
    )
    val moleLabel = stringResource(R.string.yuu_mole)
    PanelHeading(moleLabel)
    YuuVariantGrid(
        sectionLabel = moleLabel,
        count = YuuFaceConfig.MOLE_STYLES,
        selectedIndex = d.moleStyle,
        columns = columns,
        configFor = { base.copy(moleStyle = it) },
        onSelect = { d.moleStyle = it },
        includeNone = true,
    )
    val wrinkleLabel = stringResource(R.string.yuu_wrinkles)
    PanelHeading(wrinkleLabel)
    YuuVariantGrid(
        sectionLabel = wrinkleLabel,
        count = YuuFaceConfig.WRINKLE_STYLES,
        selectedIndex = d.wrinkleStyle,
        columns = columns,
        configFor = { base.copy(wrinkleStyle = it) },
        onSelect = { d.wrinkleStyle = it },
        includeNone = true,
    )
}

@Composable
private fun HairCategoryContent(
    d: YuuDraft,
    columns: Int,
) {
    val styleLabel = stringResource(R.string.yuu_hair_style)
    val colorLabel = stringResource(R.string.yuu_hair_color)
    val base = d.toConfig()
    PanelHeading(styleLabel)
    YuuVariantGrid(
        sectionLabel = styleLabel,
        count = YuuFaceConfig.HAIR_STYLES,
        selectedIndex = d.hairStyle,
        columns = columns,
        configFor = { base.copy(hairStyle = it) },
        onSelect = { d.hairStyle = it },
    )
    PanelHeading(colorLabel)
    YuuColorSwatches(colorLabel, YUU_HAIR_COLORS, d.hairColor) { d.hairColor = it }
}

@Composable
private fun EyesCategoryContent(
    d: YuuDraft,
    columns: Int,
) {
    val eyeLabel = stringResource(R.string.yuu_eye_style)
    val eyeColorLabel = stringResource(R.string.yuu_eye_color)
    val browLabel = stringResource(R.string.yuu_brow_style)
    val browColorLabel = stringResource(R.string.yuu_brow_color)
    val base = d.toConfig()
    PanelHeading(eyeLabel)
    YuuVariantGrid(
        sectionLabel = eyeLabel,
        count = YuuFaceConfig.EYE_STYLES,
        selectedIndex = d.eyeStyle,
        columns = columns,
        configFor = { base.copy(eyeStyle = it) },
        onSelect = { d.eyeStyle = it },
    )
    PanelHeading(eyeColorLabel)
    YuuColorSwatches(eyeColorLabel, YUU_EYE_COLORS, d.eyeColor) { d.eyeColor = it }
    YuuTweakSlider(R.string.yuu_eye_size, d.eyeSize) { d.eyeSize = it }
    YuuTweakSlider(R.string.yuu_eye_spacing, d.eyeSpacing) { d.eyeSpacing = it }
    YuuTweakSlider(R.string.yuu_eye_height, d.eyeHeight) { d.eyeHeight = it }
    YuuTweakSlider(R.string.yuu_eye_rotation, d.eyeRotation) { d.eyeRotation = it }

    PanelHeading(browLabel)
    YuuVariantGrid(
        sectionLabel = browLabel,
        count = YuuFaceConfig.BROW_STYLES,
        selectedIndex = d.browStyle,
        columns = columns,
        configFor = { base.copy(browStyle = it) },
        onSelect = { d.browStyle = it },
    )
    PanelHeading(browColorLabel)
    YuuColorSwatches(browColorLabel, YUU_HAIR_COLORS, d.browColor) { d.browColor = it }
    YuuTweakSlider(R.string.yuu_brow_height, d.browHeight) { d.browHeight = it }
    YuuTweakSlider(R.string.yuu_brow_rotation, d.browRotation) { d.browRotation = it }
}

@Composable
private fun MouthCategoryContent(
    d: YuuDraft,
    columns: Int,
) {
    val mouthLabel = stringResource(R.string.yuu_mouth_style)
    val mouthColorLabel = stringResource(R.string.yuu_mouth_color)
    val noseLabel = stringResource(R.string.yuu_nose_style)
    val base = d.toConfig()
    PanelHeading(mouthLabel)
    YuuVariantGrid(
        sectionLabel = mouthLabel,
        count = YuuFaceConfig.MOUTH_STYLES,
        selectedIndex = d.mouthStyle,
        columns = columns,
        configFor = { base.copy(mouthStyle = it) },
        onSelect = { d.mouthStyle = it },
    )
    PanelHeading(mouthColorLabel)
    YuuColorSwatches(mouthColorLabel, YUU_MOUTH_COLORS, d.mouthColor) { d.mouthColor = it }
    YuuTweakSlider(R.string.yuu_mouth_size, d.mouthSize) { d.mouthSize = it }
    YuuTweakSlider(R.string.yuu_mouth_height, d.mouthHeight) { d.mouthHeight = it }

    PanelHeading(noseLabel)
    YuuVariantGrid(
        sectionLabel = noseLabel,
        count = YuuFaceConfig.NOSE_STYLES,
        selectedIndex = d.noseStyle,
        columns = columns,
        configFor = { base.copy(noseStyle = it) },
        onSelect = { d.noseStyle = it },
    )
    YuuTweakSlider(R.string.yuu_nose_height, d.noseHeight) { d.noseHeight = it }
}

@Composable
private fun AccessoriesCategoryContent(
    d: YuuDraft,
    columns: Int,
) {
    val glassesLabel = stringResource(R.string.yuu_glasses)
    val frameColorLabel = stringResource(R.string.yuu_glasses_color)
    val hatLabel = stringResource(R.string.yuu_hat)
    val hatColorLabel = stringResource(R.string.yuu_hat_color)
    val beardLabel = stringResource(R.string.yuu_beard)
    val base = d.toConfig()

    PanelHeading(glassesLabel)
    YuuVariantGrid(
        sectionLabel = glassesLabel,
        count = YuuFaceConfig.GLASSES_STYLES,
        selectedIndex = d.glassesStyle,
        columns = columns,
        configFor = { base.copy(glassesStyle = it) },
        onSelect = { d.glassesStyle = it },
        includeNone = true,
    )
    PanelHeading(frameColorLabel)
    YuuColorSwatches(frameColorLabel, YUU_ACCESSORY_COLORS, d.glassesColor) { d.glassesColor = it }

    PanelHeading(hatLabel)
    YuuVariantGrid(
        sectionLabel = hatLabel,
        count = YuuFaceConfig.HAT_STYLES,
        selectedIndex = d.hatStyle,
        columns = columns,
        configFor = { base.copy(hatStyle = it) },
        onSelect = { d.hatStyle = it },
        includeNone = true,
    )
    PanelHeading(hatColorLabel)
    YuuColorSwatches(hatColorLabel, YUU_OUTFIT_COLORS, d.hatColor) { d.hatColor = it }

    PanelHeading(beardLabel)
    YuuVariantGrid(
        sectionLabel = beardLabel,
        count = YuuFaceConfig.BEARD_STYLES,
        selectedIndex = d.beardStyle,
        columns = columns,
        configFor = { base.copy(beardStyle = it) },
        onSelect = { d.beardStyle = it },
        includeNone = true,
    )
}

@Composable
private fun OutfitCategoryContent(
    d: YuuDraft,
    columns: Int,
) {
    val outfitLabel = stringResource(R.string.yuu_outfit_style)
    val shirtColorLabel = stringResource(R.string.yuu_shirt_color)
    val accentColorLabel = stringResource(R.string.yuu_accent_color)
    val base = d.toConfig()

    PanelHeading(outfitLabel)
    YuuVariantGrid(
        sectionLabel = outfitLabel,
        count = YuuFaceConfig.OUTFIT_STYLES,
        selectedIndex = d.outfitStyle,
        columns = columns,
        configFor = { base.copy(outfitStyle = it) },
        onSelect = { d.outfitStyle = it },
    )
    PanelHeading(shirtColorLabel)
    YuuColorSwatches(shirtColorLabel, YUU_OUTFIT_COLORS, d.shirtColor) { d.shirtColor = it }
    PanelHeading(accentColorLabel)
    YuuColorSwatches(accentColorLabel, YUU_ACCENT_COLORS, d.accentColor) { d.accentColor = it }
    YuuTweakSlider(R.string.yuu_body_height, d.bodyHeight) { d.bodyHeight = it }
    YuuTweakSlider(R.string.yuu_body_weight, d.bodyWeight) { d.bodyWeight = it }
}
