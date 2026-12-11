package com.vayunmathur.watch.wear.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.AutoCenteringParams
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.foundation.rotary.RotaryScrollableDefaults
import androidx.wear.compose.foundation.rotary.rotaryScrollable
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ListHeader
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Text
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearFilledButton
import com.vayunmathur.library.wearlink.watchfaces.WatchFacesState
import com.vayunmathur.watch.wear.R

private const val FACES_CONTENT_TAG = "WatchFacesContent"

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
    hasLoaded: Boolean = true,
    pickerUnavailable: Boolean = false,
) {
    val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        try {
            focusRequester.requestFocus()
        } catch (e: IllegalStateException) {
            Log.dev(FACES_CONTENT_TAG, "Faces list focus requester not yet attached", e)
        }
    }
    Box(modifier = Modifier.fillMaxSize()) {
        ScalingLazyColumn(
            state = listState,
            contentPadding = WATCH_WEAR_LIST_CONTENT_PADDING,
            autoCentering = AutoCenteringParams(itemIndex = 0),
            rotaryScrollableBehavior = null,
            modifier =
                Modifier
                    .fillMaxSize()
                    .rotaryScrollable(
                        behavior = RotaryScrollableDefaults.behavior(scrollableState = listState),
                        focusRequester = focusRequester,
                    ),
        ) {
            item {
                ListHeader {
                    Text(
                        stringResource(R.string.watch_faces),
                        modifier = Modifier.semantics { heading() },
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (pickerUnavailable) {
                item {
                    Text(
                        stringResource(R.string.face_picker_unavailable),
                        style = MaterialTheme.typography.caption1,
                        color = MaterialTheme.colors.error,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp)
                                .semantics { liveRegion = LiveRegionMode.Polite },
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (state.faces.isEmpty()) {
                if (hasLoaded) {
                    item {
                        Text(
                            stringResource(R.string.faces_none),
                            style = MaterialTheme.typography.caption1,
                            color = MaterialTheme.colors.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            } else {
                items(state.faces, key = { it.component }) { face ->
                    val isCurrent = face.component == state.selectedComponent
                    Chip(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp)
                                .semantics { selected = isCurrent },
                        onClick = { onSelectFace(face.component) },
                        label = {
                            Text(
                                face.label,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        secondaryLabel =
                            if (isCurrent) {
                                {
                                    Text(
                                        stringResource(R.string.face_current),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            } else {
                                null
                            },
                    )
                }
            }
            item {
                WearFilledButton(
                    label = stringResource(R.string.face_open_picker),
                    onClick = onOpenPicker,
                )
            }
        }
        PositionIndicator(scalingLazyListState = listState)
    }
}
