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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.stringResource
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
import com.vayunmathur.library.wearlink.watchfaces.PushFace
import com.vayunmathur.library.wearlink.watchfaces.WatchFacesState
import com.vayunmathur.watch.R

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
) {
    val uniqueFaces = remember(state.faces) { state.faces.distinctBy { it.component } }
    val uniquePushFaces = remember(pushFaces) { pushFaces.distinctBy { it.slug } }

    AppScaffold(
        title = stringResource(R.string.watch_faces),
        onNavigateBack = onNavigateBack,
    ) { padding ->
        LazyColumn(
            modifier =
                Modifier
                    .padding(padding)
                    .fillMaxSize(),
            contentPadding = PaddingValues(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.lg),
        ) {
            if (!isConnected) {
                item(key = "disconnected") {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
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
                item(key = "empty") {
                    Text(
                        text = stringResource(R.string.faces_none),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                items(items = uniqueFaces, key = { "face:${it.component}" }) { face ->
                    val image = remember(face.simpleClassName) { previewBitmap(face.simpleClassName) }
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
            item(key = "open_picker") {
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
                item(key = "add_header") {
                    Text(
                        text = stringResource(R.string.face_add_header),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                items(items = uniquePushFaces, key = { "push:${it.slug}" }) { face ->
                    val image = remember(face.previewClassName) { previewBitmap(face.previewClassName) }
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
private fun FaceRowCard(
    label: String,
    preview: ImageBitmap?,
    isCurrent: Boolean,
    actionLabel: String,
    enabled: Boolean,
    onAction: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(Spacing.lg),
            horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (preview != null) {
                Image(
                    bitmap = preview,
                    contentDescription = label,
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
