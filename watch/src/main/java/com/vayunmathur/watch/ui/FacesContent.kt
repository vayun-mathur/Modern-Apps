package com.vayunmathur.watch.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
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
    previewBitmap: (String) -> Bitmap?,
    onSelectFace: (String) -> Unit,
    onOpenPicker: () -> Unit,
    pushFaces: List<PushFace> = emptyList(),
    onPushFace: (PushFace) -> Unit = {},
) {
    AppScaffold(title = stringResource(R.string.watch_faces)) { padding ->
        Column(
            modifier =
                Modifier
                    .padding(padding)
                    .fillMaxWidth()
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.faces_intro))
            if (state.faces.isEmpty()) {
                Text(stringResource(R.string.faces_none))
            } else {
                state.faces.forEach { face ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            val bitmap = remember(face.simpleClassName) { previewBitmap(face.simpleClassName) }
                            if (bitmap != null) {
                                Image(
                                    bitmap = bitmap.asImageBitmap(),
                                    contentDescription = face.label,
                                    modifier = Modifier.size(72.dp),
                                )
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(face.label)
                                if (face.component == state.selectedComponent) {
                                    Text(stringResource(R.string.face_current))
                                }
                                Button(onClick = { onSelectFace(face.component) }) {
                                    Text(stringResource(R.string.face_use))
                                }
                            }
                        }
                    }
                }
            }
            Button(onClick = onOpenPicker) { Text(stringResource(R.string.face_open_picker)) }
            if (pushFaces.isNotEmpty()) {
                Text(stringResource(R.string.face_add_header))
                pushFaces.forEach { face ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            val bitmap = remember(face.previewClassName) { previewBitmap(face.previewClassName) }
                            if (bitmap != null) {
                                Image(
                                    bitmap = bitmap.asImageBitmap(),
                                    contentDescription = face.label,
                                    modifier = Modifier.size(72.dp),
                                )
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(face.label)
                                Button(onClick = { onPushFace(face) }) {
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
