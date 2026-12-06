package com.vayunmathur.watch.wear.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ListHeader
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import com.vayunmathur.library.wearlink.watchfaces.WatchFacesState
import com.vayunmathur.watch.wear.R

/**
 * Pure rendering of the face catalogue on the watch (screenshot
 * fixture surface). Tapping a face opens the system picker at that
 * face for the user to confirm; this list itself never sets a face.
 */
@Composable
fun WatchFacesContent(
    state: WatchFacesState,
    onSelectFace: (String) -> Unit,
    onOpenPicker: () -> Unit,
) {
    Scaffold {
        ScalingLazyColumn(
            state = rememberScalingLazyListState(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            item {
                ListHeader {
                    Text(stringResource(R.string.watch_faces), textAlign = TextAlign.Center)
                }
            }
            if (state.faces.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.faces_none),
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
            } else {
                state.faces.forEach { face ->
                    item {
                        Chip(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { onSelectFace(face.component) },
                            label = {
                                Text(
                                    if (face.component == state.selectedComponent) {
                                        stringResource(R.string.face_current, face.label)
                                    } else {
                                        face.label
                                    },
                                )
                            },
                        )
                    }
                }
            }
            item {
                Chip(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onOpenPicker,
                    label = { Text(stringResource(R.string.face_open_picker)) },
                )
            }
        }
    }
}
