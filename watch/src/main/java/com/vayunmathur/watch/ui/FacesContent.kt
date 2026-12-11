package com.vayunmathur.watch.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.adaptiveGridCells
import com.vayunmathur.library.wearlink.watchfaces.PushFace
import com.vayunmathur.library.wearlink.watchfaces.WatchFacesState
import com.vayunmathur.watch.R

private val FACE_GRID_MIN_CELL_WIDTH = 280.dp

/**
 * Pure rendering of the watch-published face catalogue (screenshot
 * fixture surface). Our faces show their bundled preview art; tapping
 * a face asks the watch to open its system picker at that face — the
 * switch is confirmed on the watch, never set from here.
 */
@Composable
fun FacesContent(
    state: WatchFacesState,
    previewBitmap: (String) -> ImageBitmap?,
    onSelectFace: (String) -> Unit,
    onOpenPicker: () -> Unit,
    pushFaces: List<PushFace> = emptyList(),
    onPushFace: (PushFace) -> Unit = {},
    isConnected: Boolean = true,
    onNavigateBack: (() -> Unit)? = null,
    loadPreviewBitmap: (suspend (String) -> ImageBitmap?)? = null,
) {
    val uniqueFaces = remember(state.faces) { state.faces.distinctBy { it.component } }
    val uniquePushFaces = remember(pushFaces) { pushFaces.distinctBy { it.slug } }

    AppScaffold(
        title = stringResource(R.string.watch_faces),
        onNavigateBack = onNavigateBack,
    ) { padding ->
        LazyVerticalGrid(
            columns = adaptiveGridCells(minCellSize = FACE_GRID_MIN_CELL_WIDTH),
            modifier =
                Modifier
                    .padding(padding)
                    .fillMaxSize(),
            contentPadding = PaddingValues(Spacing.lg),
            horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.lg),
        ) {
            if (!isConnected) {
                item(key = "disconnected", span = { GridItemSpan(maxLineSpan) }) {
                    Card(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .semantics(mergeDescendants = true) {
                                    liveRegion = LiveRegionMode.Assertive
                                },
                        colors =
                            CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                            ),
                    ) {
                        Text(
                            text = stringResource(R.string.faces_watch_disconnected),
                            modifier = Modifier.padding(Spacing.lg),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (uniqueFaces.isEmpty()) {
                item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        text = stringResource(R.string.faces_none),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                items(items = uniqueFaces, key = { "face:${it.component}" }) { face ->
                    val image =
                        rememberFacePreview(
                            className = face.simpleClassName,
                            previewBitmap = previewBitmap,
                            loadPreviewBitmap = loadPreviewBitmap,
                        )
                    FaceRowCard(
                        label = face.label,
                        preview = image,
                        isCurrent = face.component == state.selectedComponent,
                        actionLabel = stringResource(R.string.face_use),
                        enabled = isConnected,
                        onAction = { onSelectFace(face.component) },
                    )
                }
            }
            item(key = "open_picker", span = { GridItemSpan(maxLineSpan) }) {
                OutlinedButton(
                    onClick = onOpenPicker,
                    enabled = isConnected,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.face_open_picker),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (uniquePushFaces.isNotEmpty()) {
                item(key = "add_header", span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        text = stringResource(R.string.face_add_header),
                        modifier = Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                items(items = uniquePushFaces, key = { "push:${it.slug}" }) { face ->
                    val image =
                        rememberFacePreview(
                            className = face.previewClassName,
                            previewBitmap = previewBitmap,
                            loadPreviewBitmap = loadPreviewBitmap,
                        )
                    FaceRowCard(
                        label = face.label,
                        preview = image,
                        isCurrent = false,
                        actionLabel = stringResource(R.string.face_add_to_watch),
                        enabled = isConnected,
                        onAction = { onPushFace(face) },
                    )
                }
            }
        }
    }
}

@Composable
private fun rememberFacePreview(
    className: String,
    previewBitmap: (String) -> ImageBitmap?,
    loadPreviewBitmap: (suspend (String) -> ImageBitmap?)?,
): ImageBitmap? {
    val cached = remember(className) { previewBitmap(className) }
    if (cached != null || loadPreviewBitmap == null) return cached
    val loaded by
        produceState<ImageBitmap?>(initialValue = null, key1 = className) {
            value = loadPreviewBitmap(className)
        }
    return loaded
}

@Composable
private fun FaceRowCard(
    label: String,
    preview: ImageBitmap?,
    isCurrent: Boolean,
    actionLabel: String,
    enabled: Boolean,
    onAction: () -> Unit,
) {
    val previewDescription = stringResource(R.string.face_preview_content_description, label)
    val actionDescription = stringResource(R.string.face_action_content_description, actionLabel, label)
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(Spacing.lg),
            horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (preview != null) {
                Image(
                    bitmap = preview,
                    contentDescription = previewDescription,
                    modifier = Modifier.size(72.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isCurrent) {
                    Text(
                        text = stringResource(R.string.face_current),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Button(
                    onClick = onAction,
                    enabled = enabled,
                    modifier = Modifier.semantics { contentDescription = actionDescription },
                ) {
                    Text(
                        text = actionLabel,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
