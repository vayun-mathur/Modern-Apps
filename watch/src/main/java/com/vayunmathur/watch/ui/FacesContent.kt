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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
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
    AppScaffold(
        title = stringResource(R.string.watch_faces),
        onNavigateBack = onNavigateBack,
    ) { padding ->
        LazyColumn(
            modifier =
                Modifier
                    .padding(padding)
                    .fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(key = "intro") {
                Text(stringResource(R.string.faces_intro))
            }
            if (!isConnected) {
                item(key = "disconnected") {
                    Text(stringResource(R.string.faces_watch_disconnected))
                }
            }
            if (state.faces.isEmpty()) {
                item(key = "empty") {
                    Text(stringResource(R.string.faces_none))
                }
            } else {
                val uniqueFaces = state.faces.distinctBy { it.component }
                items(items = uniqueFaces, key = { "face:${it.component}" }) { face ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            val image = remember(face.simpleClassName) { previewBitmap(face.simpleClassName) }
                            if (image != null) {
                                Image(
                                    bitmap = image,
                                    contentDescription = face.label,
                                    modifier = Modifier.size(72.dp),
                                )
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(face.label)
                                if (face.component == state.selectedComponent) {
                                    Text(stringResource(R.string.face_current))
                                }
                                Button(
                                    onClick = { onSelectFace(face.component) },
                                    enabled = isConnected,
                                ) {
                                    Text(stringResource(R.string.face_use))
                                }
                            }
                        }
                    }
                }
            }
            item(key = "open_picker") {
                Button(
                    onClick = onOpenPicker,
                    enabled = isConnected,
                ) {
                    Text(stringResource(R.string.face_open_picker))
                }
            }
            if (pushFaces.isNotEmpty()) {
                item(key = "add_header") {
                    Text(stringResource(R.string.face_add_header))
                }
                val uniquePushFaces = pushFaces.distinctBy { it.slug }
                items(items = uniquePushFaces, key = { "push:${it.slug}" }) { face ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            val image = remember(face.previewClassName) { previewBitmap(face.previewClassName) }
                            if (image != null) {
                                Image(
                                    bitmap = image,
                                    contentDescription = face.label,
                                    modifier = Modifier.size(72.dp),
                                )
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(face.label)
                                Button(
                                    onClick = { onPushFace(face) },
                                    enabled = isConnected,
                                ) {
                                    Text(stringResource(R.string.face_add_to_watch))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
