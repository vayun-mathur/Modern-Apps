package com.vayunmathur.games.hub.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.hub.R
import com.vayunmathur.games.hub.data.entities.YUU_EYE_COLORS
import com.vayunmathur.games.hub.data.entities.YUU_HAIR_COLORS
import com.vayunmathur.games.hub.data.entities.YUU_MOUTH_COLORS
import com.vayunmathur.games.hub.data.entities.YUU_SKIN_TONES
import com.vayunmathur.games.hub.data.entities.YuuFaceConfig
import com.vayunmathur.games.hub.data.entities.decodeYuuConfig
import com.vayunmathur.games.hub.data.entities.encode
import com.vayunmathur.games.hub.ui.components.YuuPlaceholder
import com.vayunmathur.games.hub.ui.components.YuuPoseGallery
import com.vayunmathur.games.hub.ui.yuu.EDITOR_SURFACE_ID
import com.vayunmathur.games.hub.ui.yuu.YuuCategory
import com.vayunmathur.games.hub.ui.yuu.YuuEditorActions
import com.vayunmathur.games.hub.ui.yuu.YuuEditorUiState
import com.vayunmathur.games.hub.ui.yuu.YuuSurfaceIds
import com.vayunmathur.library.avatar.components.YuuAvatar3D
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconSave
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Slider
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isCompactHeight
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.isMediumWidth

/**
 * Wii-style Yuu creator with a fixed, non-scrolling layout: preview zone (with sliders
 * overlaid for the active category's numeric tweaks), category rail, then the option-picker
 * zone which is the ONLY scrollable area. Switches to a side-by-side two-pane layout on wide
 * tablets/desktops and short landscape windows. Draft state survives rotation and process death.
 */
@Composable
fun YuuEditorScreen(
    state: YuuEditorUiState,
    actions: YuuEditorActions,
    modifier: Modifier = Modifier,
    initialCategory: YuuCategory = YuuCategory.Face,
    initialNameError: Boolean = false,
    initialOptionsScrollPx: Int = 0,
) {
    val draft = rememberSaveable(state.editingId, state.initialConfig, saver = YuuDraft.Saver) {
        YuuDraft.from(state.initialConfig)
    }
    var name by rememberSaveable(state.editingId, state.initialName) {
        mutableStateOf(state.initialName)
    }
    var category by rememberSaveable { mutableStateOf(initialCategory) }
    var nameError by rememberSaveable { mutableStateOf(initialNameError) }
    val railInitialIndex = if (initialCategory.ordinal >= 5) initialCategory.ordinal - 2 else 0

    val expanded = isExpandedWidth()
    val twoPane = expanded || (isMediumWidth() && isCompactHeight())
    val variantColumns = if (expanded) 5 else 4

    val save = {
        if (name.isBlank()) {
            nameError = true
        } else {
            actions.onSave(name.trim(), draft.toConfig())
        }
    }

    AppScaffold(
        title = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it; nameError = false },
                label = { Text(stringResource(R.string.name)) },
                singleLine = true,
                isError = nameError,
                supportingText = if (nameError) {
                    { Text(stringResource(R.string.yuu_name_required)) }
                } else null,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.PersonName,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { save() }),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        onNavigateBack = actions::onDismiss,
        actions = {
            IconButton(onClick = save) { IconSave() }
        },
    ) { padding ->
        if (twoPane) {
            Row(
                modifier = modifier.fillMaxSize().padding(padding).padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                YuuPreviewCard(
                    draft = draft,
                    name = name,
                    category = category,
                    constrainedHeight = false,
                    modifier = Modifier.weight(0.45f).fillMaxHeight(),
                )
                Column(
                    modifier = Modifier.weight(0.55f).fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    YuuCategoryRail(
                        category = category,
                        onSelect = { category = it },
                        initialFirstVisibleIndex = railInitialIndex,
                    )
                    YuuOptionsZone(
                        category = category,
                        draft = draft,
                        columns = variantColumns,
                        initialScrollPx = initialOptionsScrollPx,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                    )
                }
            }
        } else {
            Column(
                modifier = modifier.fillMaxSize().padding(padding).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                YuuPreviewCard(
                    draft = draft,
                    name = name,
                    category = category,
                    constrainedHeight = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                YuuCategoryRail(
                    category = category,
                    onSelect = { category = it },
                    initialFirstVisibleIndex = railInitialIndex,
                )
                YuuOptionsZone(
                    category = category,
                    draft = draft,
                    columns = variantColumns,
                    initialScrollPx = initialOptionsScrollPx,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )
            }
        }
    }
}

@Composable
private fun YuuPreviewCard(
    draft: YuuDraft,
    name: String,
    category: YuuCategory,
    constrainedHeight: Boolean,
    modifier: Modifier = Modifier,
) {
    Card(modifier = modifier) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val previewBoxModifier = if (constrainedHeight) {
                Modifier.fillMaxWidth().heightIn(max = 180.dp)
            } else {
                Modifier.fillMaxWidth().weight(1f, fill = true)
            }
            Box(
                modifier = previewBoxModifier,
                contentAlignment = Alignment.Center,
            ) {
                YuuAvatar3D(
                    configJson = draft.toConfig().encode(),
                    poseId = draft.poseId,
                    surfaceId = EDITOR_SURFACE_ID,
                    modifier = Modifier.fillMaxWidth(0.6f).aspectRatio(PREVIEW_ASPECT).padding(6.dp),
                    fallback = {
                        YuuPlaceholder(
                            name = name.ifBlank { "…" },
                            modifier = Modifier.fillMaxSize(),
                        )
                    },
                    enableDragRotate = true,
                )
                PreviewSteppers(
                    category = category,
                    draft = draft,
                    modifier = Modifier.fillMaxWidth().aspectRatio(PREVIEW_ASPECT),
                )
            }
            SectionLabel(stringResource(R.string.yuu_pose))
            YuuPoseGallery(
                selectedPoseId = draft.poseId,
                onSelect = { draft.poseId = it },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun YuuCategoryRail(
    category: YuuCategory,
    onSelect: (YuuCategory) -> Unit,
    initialFirstVisibleIndex: Int = 0,
) {
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialFirstVisibleIndex)
    LazyRow(state = listState, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(YuuCategory.entries) { cat ->
            FilterChip(
                selected = category == cat,
                onClick = { onSelect(cat) },
                label = { Text(stringResource(cat.labelRes())) },
            )
        }
    }
}

@Composable
private fun YuuOptionsZone(
    category: YuuCategory,
    draft: YuuDraft,
    columns: Int,
    initialScrollPx: Int = 0,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.verticalScroll(rememberScrollState(initialScrollPx)),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        when (category) {
            YuuCategory.Face -> FacePanel(draft, columns)
            YuuCategory.Body -> BodyPanel(draft)
            YuuCategory.Hair -> HairPanel(draft, columns)
            YuuCategory.Eyes -> EyesPanel(draft, columns)
            YuuCategory.Brows -> BrowsPanel(draft, columns)
            YuuCategory.Nose -> NosePanel(draft, columns)
            YuuCategory.Mouth -> MouthPanel(draft, columns)
            YuuCategory.Extras -> ExtrasPanel(draft, columns)
        }
    }
}

/** Preview aspect (w/h): avatar and stepper overlay share it — keep in sync. */
private const val PREVIEW_ASPECT = 2.0f

private fun YuuCategory.labelRes(): Int = when (this) {
    YuuCategory.Face -> R.string.yuu_cat_face
    YuuCategory.Body -> R.string.yuu_cat_body
    YuuCategory.Hair -> R.string.yuu_cat_hair
    YuuCategory.Eyes -> R.string.yuu_cat_eyes
    YuuCategory.Brows -> R.string.yuu_cat_brows
    YuuCategory.Nose -> R.string.yuu_cat_nose
    YuuCategory.Mouth -> R.string.yuu_cat_mouth
    YuuCategory.Extras -> R.string.yuu_cat_extras
}

/** Mutable draft mirroring [YuuFaceConfig]; Compose observes each field. */
private class YuuDraft private constructor(
    faceShape: Int,
    skinTone: Long,
    earSize: Float,
    bodyHeight: Float,
    bodyWeight: Float,
    hairStyle: Int,
    hairColor: Long,
    eyeStyle: Int,
    eyeColor: Long,
    eyeSize: Float,
    eyeSpacing: Float,
    eyeHeight: Float,
    eyeRotation: Float,
    browStyle: Int,
    browColor: Long,
    browHeight: Float,
    browRotation: Float,
    noseStyle: Int,
    noseHeight: Float,
    mouthStyle: Int,
    mouthColor: Long,
    mouthSize: Float,
    mouthHeight: Float,
    glassesStyle: Int,
    beardStyle: Int,
    moleStyle: Int,
    wrinkleStyle: Int,
    blushStyle: Int,
    poseId: String?,
) {
    var faceShape by mutableIntStateOf(faceShape)
    var skinTone by mutableLongStateOf(skinTone)
    var earSize by mutableFloatStateOf(earSize)
    var bodyHeight by mutableFloatStateOf(bodyHeight)
    var bodyWeight by mutableFloatStateOf(bodyWeight)
    var hairStyle by mutableIntStateOf(hairStyle)
    var hairColor by mutableLongStateOf(hairColor)
    var eyeStyle by mutableIntStateOf(eyeStyle)
    var eyeColor by mutableLongStateOf(eyeColor)
    var eyeSize by mutableFloatStateOf(eyeSize)
    var eyeSpacing by mutableFloatStateOf(eyeSpacing)
    var eyeHeight by mutableFloatStateOf(eyeHeight)
    var eyeRotation by mutableFloatStateOf(eyeRotation)
    var browStyle by mutableIntStateOf(browStyle)
    var browColor by mutableLongStateOf(browColor)
    var browHeight by mutableFloatStateOf(browHeight)
    var browRotation by mutableFloatStateOf(browRotation)
    var noseStyle by mutableIntStateOf(noseStyle)
    var noseHeight by mutableFloatStateOf(noseHeight)
    var mouthStyle by mutableIntStateOf(mouthStyle)
    var mouthColor by mutableLongStateOf(mouthColor)
    var mouthSize by mutableFloatStateOf(mouthSize)
    var mouthHeight by mutableFloatStateOf(mouthHeight)
    var glassesStyle by mutableIntStateOf(glassesStyle)
    var beardStyle by mutableIntStateOf(beardStyle)
    var moleStyle by mutableIntStateOf(moleStyle)
    var wrinkleStyle by mutableIntStateOf(wrinkleStyle)
    var blushStyle by mutableIntStateOf(blushStyle)
    var poseId by mutableStateOf(poseId)

    fun toConfig() = YuuFaceConfig(
        faceShape = faceShape, skinTone = skinTone, earSize = earSize,
        bodyHeight = bodyHeight, bodyWeight = bodyWeight,
        hairStyle = hairStyle, hairColor = hairColor,
        eyeStyle = eyeStyle, eyeColor = eyeColor, eyeSize = eyeSize,
        eyeSpacing = eyeSpacing, eyeHeight = eyeHeight, eyeRotation = eyeRotation,
        browStyle = browStyle, browColor = browColor, browHeight = browHeight,
        browRotation = browRotation,
        noseStyle = noseStyle, noseHeight = noseHeight,
        mouthStyle = mouthStyle, mouthColor = mouthColor,
        mouthSize = mouthSize, mouthHeight = mouthHeight,
        glassesStyle = glassesStyle, beardStyle = beardStyle,
        moleStyle = moleStyle, wrinkleStyle = wrinkleStyle, blushStyle = blushStyle,
        poseId = poseId,
    )

    companion object {
        val Saver: Saver<YuuDraft, String> = Saver(
            save = { it.toConfig().encode() },
            restore = { from(it.decodeYuuConfig()) },
        )

        fun from(c: YuuFaceConfig) = YuuDraft(
            c.faceShape, c.skinTone, c.earSize, c.bodyHeight, c.bodyWeight,
            c.hairStyle, c.hairColor,
            c.eyeStyle, c.eyeColor, c.eyeSize, c.eyeSpacing, c.eyeHeight, c.eyeRotation,
            c.browStyle, c.browColor, c.browHeight, c.browRotation,
            c.noseStyle, c.noseHeight, c.mouthStyle,
            c.mouthColor, c.mouthSize, c.mouthHeight, c.glassesStyle, c.beardStyle, c.moleStyle,
            c.wrinkleStyle, c.blushStyle, c.poseId,
        )
    }
}

@Composable
private fun PreviewSteppers(
    category: YuuCategory,
    draft: YuuDraft,
    modifier: Modifier = Modifier,
) {
    val rows: List<TweakSpec> = when (category) {
        YuuCategory.Face -> listOf(
            TweakSpec(R.string.yuu_ear_size, { draft.earSize }, { draft.earSize = it }),
        )
        YuuCategory.Body, YuuCategory.Hair, YuuCategory.Extras -> emptyList()
        YuuCategory.Eyes -> listOf(
            TweakSpec(R.string.yuu_eye_size, { draft.eyeSize }, { draft.eyeSize = it }),
            TweakSpec(R.string.yuu_eye_spacing, { draft.eyeSpacing }, { draft.eyeSpacing = it }),
            TweakSpec(R.string.yuu_eye_height, { draft.eyeHeight }, { draft.eyeHeight = it }),
            TweakSpec(R.string.yuu_eye_rotation, { draft.eyeRotation }, { draft.eyeRotation = it }),
        )
        YuuCategory.Brows -> listOf(
            TweakSpec(R.string.yuu_brow_height, { draft.browHeight }, { draft.browHeight = it }),
            TweakSpec(R.string.yuu_brow_rotation, { draft.browRotation }, { draft.browRotation = it }),
        )
        YuuCategory.Nose -> listOf(
            TweakSpec(R.string.yuu_nose_height, { draft.noseHeight }, { draft.noseHeight = it }),
        )
        YuuCategory.Mouth -> listOf(
            TweakSpec(R.string.yuu_mouth_size, { draft.mouthSize }, { draft.mouthSize = it }),
            TweakSpec(R.string.yuu_mouth_height, { draft.mouthHeight }, { draft.mouthHeight = it }),
        )
    }
    if (rows.isEmpty()) return
    Column(
        modifier = modifier.padding(4.dp),
        verticalArrangement = Arrangement.Bottom,
    ) {
        rows.forEach { spec ->
            TweakSliderRow(spec.labelRes, spec.get(), spec.set)
        }
    }
}

@Composable
private fun TweakSliderRow(
    labelRes: Int,
    value: Float,
    onValueChange: (Float) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(labelRes),
            style = MaterialTheme.typography.labelSmall,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(72.dp),
        )
        Slider(
            value = value,
            onValueChange = { onValueChange(it.coerceIn(0f, 1f)) },
            valueRange = 0f..1f,
            modifier = Modifier.weight(1f),
        )
    }
}

private class TweakSpec(
    val labelRes: Int,
    val get: () -> Float,
    val set: (Float) -> Unit,
)

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
private fun VariantGrid(
    count: Int,
    selected: Int,
    columns: Int,
    render: @Composable (Int, Boolean) -> Unit,
) {
    val rows = (count + columns - 1) / columns
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(rows) { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (col in 0 until columns) {
                    val i = row * columns + col
                    if (i < count) {
                        Box(Modifier.weight(1f)) { render(i, i == selected) }
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun VariantCell(
    isSelected: Boolean,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    Card(
        onClick = onClick,
        border = if (isSelected) {
            BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
        } else null,
        modifier = Modifier
            .aspectRatio(1f)
            .semantics { selected = isSelected },
    ) {
        Box(modifier = Modifier.fillMaxSize().padding(6.dp), contentAlignment = Alignment.Center) {
            content()
        }
    }
}

@Composable
private fun VariantCell3D(
    cellId: Int,
    sectionLabel: String,
    index: Int,
    config: YuuFaceConfig,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val spokenLabel = stringResource(R.string.yuu_variant_option, sectionLabel, index + 1)
    Card(
        onClick = onClick,
        border = if (isSelected) {
            BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
        } else null,
        modifier = Modifier
            .aspectRatio(1f)
            .semantics {
                selected = isSelected
                contentDescription = spokenLabel
            },
    ) {
        Box(modifier = Modifier.fillMaxSize().padding(6.dp), contentAlignment = Alignment.Center) {
            if (YuuSurfaceIds.isLive(cellId)) {
                YuuAvatar3D(
                    configJson = config.encode(),
                    poseId = config.poseId,
                    surfaceId = cellId,
                    modifier = Modifier.fillMaxSize(),
                    fallback = {
                        YuuPlaceholder(
                            name = "…",
                            modifier = Modifier.fillMaxSize(),
                        )
                    },
                )
            } else {
                YuuPlaceholder(
                    name = "…",
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

@Composable
private fun ColorSwatches(
    sectionLabel: String,
    colors: List<Long>,
    selectedColor: Long,
    onSelect: (Long) -> Unit,
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        itemsIndexed(colors) { index, argb ->
            val active = argb == selectedColor
            val spokenLabel = stringResource(R.string.yuu_color_option, sectionLabel, index + 1)
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(onClick = { onSelect(argb) })
                    .semantics(mergeDescendants = true) {
                        role = Role.RadioButton
                        selected = active
                        contentDescription = spokenLabel
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(Color(argb))
                        .then(
                            if (active) {
                                Modifier.background(
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.25f),
                                    CircleShape,
                                )
                            } else Modifier,
                        ),
                )
            }
        }
    }
}

@Composable
private fun FacePanel(d: YuuDraft, columns: Int) {
    val shapeLabel = stringResource(R.string.yuu_face_shape)
    val toneLabel = stringResource(R.string.yuu_skin_tone)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(shapeLabel)
        VariantGrid(count = YuuFaceConfig.FACE_SHAPES, selected = d.faceShape, columns = columns) { i, sel ->
            VariantCell3D(
                cellId = YuuSurfaceIds.forVariant(0, i),
                sectionLabel = shapeLabel,
                index = i,
                config = d.toConfig().copy(faceShape = i),
                isSelected = sel,
                onClick = { d.faceShape = i },
            )
        }
        SectionLabel(toneLabel)
        ColorSwatches(toneLabel, YUU_SKIN_TONES, d.skinTone) { d.skinTone = it }
    }
}

@Composable
private fun BodyPanel(d: YuuDraft) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TweakSliderRow(R.string.yuu_body_height, d.bodyHeight) { d.bodyHeight = it }
        TweakSliderRow(R.string.yuu_body_weight, d.bodyWeight) { d.bodyWeight = it }
    }
}

@Composable
private fun HairPanel(d: YuuDraft, columns: Int) {
    val styleLabel = stringResource(R.string.yuu_hair_style)
    val colorLabel = stringResource(R.string.yuu_hair_color)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(styleLabel)
        VariantGrid(count = YuuFaceConfig.HAIR_STYLES, selected = d.hairStyle, columns = columns) { i, sel ->
            VariantCell3D(
                cellId = YuuSurfaceIds.forVariant(1, i),
                sectionLabel = styleLabel,
                index = i,
                config = d.toConfig().copy(hairStyle = i),
                isSelected = sel,
                onClick = { d.hairStyle = i },
            )
        }
        SectionLabel(colorLabel)
        ColorSwatches(colorLabel, YUU_HAIR_COLORS, d.hairColor) { d.hairColor = it }
    }
}

@Composable
private fun EyesPanel(d: YuuDraft, columns: Int) {
    val styleLabel = stringResource(R.string.yuu_eye_style)
    val colorLabel = stringResource(R.string.yuu_eye_color)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(styleLabel)
        VariantGrid(count = YuuFaceConfig.EYE_STYLES, selected = d.eyeStyle, columns = columns) { i, sel ->
            VariantCell3D(
                cellId = YuuSurfaceIds.forVariant(2, i),
                sectionLabel = styleLabel,
                index = i,
                config = d.toConfig().copy(eyeStyle = i),
                isSelected = sel,
                onClick = { d.eyeStyle = i },
            )
        }
        SectionLabel(colorLabel)
        ColorSwatches(colorLabel, YUU_EYE_COLORS, d.eyeColor) { d.eyeColor = it }
    }
}

@Composable
private fun BrowsPanel(d: YuuDraft, columns: Int) {
    val styleLabel = stringResource(R.string.yuu_brow_style)
    val colorLabel = stringResource(R.string.yuu_brow_color)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(styleLabel)
        VariantGrid(count = YuuFaceConfig.BROW_STYLES, selected = d.browStyle, columns = columns) { i, sel ->
            VariantCell3D(
                cellId = YuuSurfaceIds.forVariant(3, i),
                sectionLabel = styleLabel,
                index = i,
                config = d.toConfig().copy(browStyle = i),
                isSelected = sel,
                onClick = { d.browStyle = i },
            )
        }
        SectionLabel(colorLabel)
        ColorSwatches(colorLabel, YUU_HAIR_COLORS, d.browColor) { d.browColor = it }
    }
}

@Composable
private fun NosePanel(d: YuuDraft, columns: Int) {
    val styleLabel = stringResource(R.string.yuu_nose_style)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(styleLabel)
        VariantGrid(count = YuuFaceConfig.NOSE_STYLES, selected = d.noseStyle, columns = columns) { i, sel ->
            VariantCell3D(
                cellId = YuuSurfaceIds.forVariant(4, i),
                sectionLabel = styleLabel,
                index = i,
                config = d.toConfig().copy(noseStyle = i),
                isSelected = sel,
                onClick = { d.noseStyle = i },
            )
        }
    }
}

@Composable
private fun MouthPanel(d: YuuDraft, columns: Int) {
    val styleLabel = stringResource(R.string.yuu_mouth_style)
    val colorLabel = stringResource(R.string.yuu_mouth_color)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(styleLabel)
        VariantGrid(count = YuuFaceConfig.MOUTH_STYLES, selected = d.mouthStyle, columns = columns) { i, sel ->
            VariantCell3D(
                cellId = YuuSurfaceIds.forVariant(5, i),
                sectionLabel = styleLabel,
                index = i,
                config = d.toConfig().copy(mouthStyle = i),
                isSelected = sel,
                onClick = { d.mouthStyle = i },
            )
        }
        SectionLabel(colorLabel)
        ColorSwatches(colorLabel, YUU_MOUTH_COLORS, d.mouthColor) { d.mouthColor = it }
    }
}

@Composable
private fun ExtrasPanel(d: YuuDraft, columns: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OptionalVariantSection(
            label = stringResource(R.string.yuu_glasses),
            count = YuuFaceConfig.GLASSES_STYLES,
            selected = d.glassesStyle,
            columns = columns,
            panelBase = 6,
            configFor = { d.toConfig().copy(glassesStyle = it) },
            onSelect = { d.glassesStyle = it },
        )
        OptionalVariantSection(
            label = stringResource(R.string.yuu_beard),
            count = YuuFaceConfig.BEARD_STYLES,
            selected = d.beardStyle,
            columns = columns,
            panelBase = 7,
            configFor = { d.toConfig().copy(beardStyle = it) },
            onSelect = { d.beardStyle = it },
        )
        OptionalVariantSection(
            label = stringResource(R.string.yuu_mole),
            count = YuuFaceConfig.MOLE_STYLES,
            selected = d.moleStyle,
            columns = columns,
            panelBase = 8,
            configFor = { d.toConfig().copy(moleStyle = it) },
            onSelect = { d.moleStyle = it },
        )
        OptionalVariantSection(
            label = stringResource(R.string.yuu_wrinkles),
            count = YuuFaceConfig.WRINKLE_STYLES,
            selected = d.wrinkleStyle,
            columns = columns,
            panelBase = 9,
            configFor = { d.toConfig().copy(wrinkleStyle = it) },
            onSelect = { d.wrinkleStyle = it },
        )
        OptionalVariantSection(
            label = stringResource(R.string.yuu_blush),
            count = YuuFaceConfig.BLUSH_STYLES,
            selected = d.blushStyle,
            columns = columns,
            panelBase = 10,
            configFor = { d.toConfig().copy(blushStyle = it) },
            onSelect = { d.blushStyle = it },
        )
    }
}

@Composable
private fun OptionalVariantSection(
    label: String,
    count: Int,
    selected: Int,
    columns: Int,
    panelBase: Int,
    configFor: (Int) -> YuuFaceConfig,
    onSelect: (Int) -> Unit,
) {
    SectionLabel(label)
    VariantGrid(count = count + 1, selected = selected, columns = columns) { i, sel ->
        if (i == 0) {
            VariantCell(isSelected = sel, onClick = { onSelect(i) }) {
                Text(stringResource(R.string.none))
            }
        } else {
            VariantCell3D(
                cellId = YuuSurfaceIds.forVariant(panelBase, i),
                sectionLabel = label,
                index = i - 1,
                config = configFor(i),
                isSelected = sel,
                onClick = { onSelect(i) },
            )
        }
    }
}
