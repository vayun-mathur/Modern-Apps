package com.vayunmathur.games.hub.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.hub.R
import com.vayunmathur.games.hub.data.randomizeYuuConfig
import com.vayunmathur.games.hub.ui.components.YuuCategoryPanel
import com.vayunmathur.games.hub.ui.components.YuuStudioPreviewCard
import com.vayunmathur.games.hub.ui.yuu.YuuCategory
import com.vayunmathur.games.hub.ui.yuu.YuuDraft
import com.vayunmathur.games.hub.ui.yuu.YuuEditorActions
import com.vayunmathur.games.hub.ui.yuu.YuuEditorUiState
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconSave
import com.vayunmathur.library.ui.IconShuffle
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isCompactHeight
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.isMediumWidth

/**
 * Yuu Studio creator & editor: live interactive 360-degree 3D preview (with 2D vector
 * portrait fallback), 8 pose chips, starter presets, one-tap randomize, and 6 rich
 * category panels (Face, Hair, Eyes, Mouth, Accessories, Outfit). Adapts to two-pane
 * layout on wide tablets/desktops and compact-height landscape windows.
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
    val draft =
        rememberSaveable(state.editingId, state.initialConfig, saver = YuuDraft.Saver) {
            YuuDraft.from(state.initialConfig)
        }
    var name by rememberSaveable(state.editingId, state.initialName) {
        mutableStateOf(state.initialName)
    }
    var category by rememberSaveable { mutableStateOf(initialCategory) }
    var nameError by rememberSaveable { mutableStateOf(initialNameError) }
    val railInitialIndex = if (initialCategory.ordinal >= 4) initialCategory.ordinal - 2 else 0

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
                onValueChange = {
                    name = it
                    nameError = false
                },
                label = { Text(stringResource(R.string.name)) },
                singleLine = true,
                isError = nameError,
                supportingText =
                    if (nameError) {
                        { Text(stringResource(R.string.yuu_name_required)) }
                    } else {
                        null
                    },
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType = KeyboardType.PersonName,
                        imeAction = ImeAction.Done,
                    ),
                keyboardActions = KeyboardActions(onDone = { save() }),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        onNavigateBack = actions::onDismiss,
        actions = {
            IconButton(onClick = { draft.applyConfig(randomizeYuuConfig()) }) {
                IconShuffle(contentDescription = stringResource(R.string.yuu_randomize))
            }
            IconButton(onClick = save) { IconSave() }
        },
    ) { padding ->
        if (twoPane) {
            Row(
                modifier = modifier.fillMaxSize().padding(padding).padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                YuuStudioPreviewCard(
                    config = draft.toConfig(),
                    constrainedHeight = false,
                    onSelectPose = { draft.poseId = it },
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
                    YuuCategoryPanel(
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
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                YuuStudioPreviewCard(
                    config = draft.toConfig(),
                    constrainedHeight = true,
                    onSelectPose = { draft.poseId = it },
                    modifier = Modifier.fillMaxWidth(),
                )
                YuuCategoryRail(
                    category = category,
                    onSelect = { category = it },
                    initialFirstVisibleIndex = railInitialIndex,
                )
                YuuCategoryPanel(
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
private fun YuuCategoryRail(
    category: YuuCategory,
    onSelect: (YuuCategory) -> Unit,
    initialFirstVisibleIndex: Int = 0,
) {
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialFirstVisibleIndex)
    LazyRow(state = listState, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(YuuCategory.entries, key = { it.name }) { cat ->
            FilterChip(
                selected = category == cat,
                onClick = { onSelect(cat) },
                label = { Text(stringResource(cat.labelRes())) },
            )
        }
    }
}

private fun YuuCategory.labelRes(): Int =
    when (this) {
        YuuCategory.Face -> R.string.yuu_cat_face
        YuuCategory.Hair -> R.string.yuu_cat_hair
        YuuCategory.Eyes -> R.string.yuu_cat_eyes
        YuuCategory.Mouth -> R.string.yuu_cat_mouth
        YuuCategory.Accessories -> R.string.yuu_cat_accessories
        YuuCategory.Outfit -> R.string.yuu_cat_outfit
    }
