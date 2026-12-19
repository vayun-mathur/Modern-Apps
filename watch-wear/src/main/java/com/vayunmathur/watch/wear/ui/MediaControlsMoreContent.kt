package com.vayunmathur.watch.wear.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.AutoCenteringParams
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ListHeader
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Text
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconFastForward
import com.vayunmathur.library.ui.IconFastRewind
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlOp
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlsState
import com.vayunmathur.library.wearlink.mediacontrols.MediaOpKind
import com.vayunmathur.library.wearlink.mediacontrols.MediaSessionSnapshot
import com.vayunmathur.watch.wear.R

private const val SEEK_STEP_MS = 10_000L
private val MORE_ACTION_BUTTON_SIZE = 44.dp
private val MORE_ACTION_ICON_SIZE = 22.dp
private val MORE_CLOSE_BUTTON_SIZE = 36.dp
private val MORE_CLOSE_ICON_SIZE = 18.dp
private val MORE_ROW_SPACING = 12.dp

/**
 * Secondary controls and multi-session switcher opened on demand from the
 * bottom overflow/players button on the single-screen Now Playing layout.
 */
@Composable
fun MediaControlsMoreContent(
    state: MediaControlsState,
    session: MediaSessionSnapshot,
    onOp: (MediaControlOp) -> Unit,
    onClose: () -> Unit,
) {
    val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)
    val fallbackTitle = stringResource(R.string.media_controls)
    val otherSessions = state.sessions.filter { it.id != session.id }
    val headerText =
        stringResource(
            if (otherSessions.isNotEmpty()) R.string.media_other_players else R.string.media_more,
        )
    val closeLabel = stringResource(R.string.media_close)

    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colors.background),
    ) {
        ScalingLazyColumn(
            state = listState,
            contentPadding = WATCH_WEAR_LIST_CONTENT_PADDING,
            autoCentering = AutoCenteringParams(itemIndex = 0),
            rotaryScrollableBehavior = null,
            modifier = Modifier.fillMaxSize(),
        ) {
            item {
                ListHeader {
                    Text(
                        headerText,
                        modifier = Modifier.semantics { heading() },
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (session.canSeek) {
                item {
                    SeekControlsRow(session = session, onOp = onOp)
                }
            }
            if (state.maxVolume > 0) {
                item {
                    val clampedVolume = state.volume.coerceIn(0, state.maxVolume)
                    Text(
                        stringResource(R.string.media_volume, clampedVolume, state.maxVolume),
                        style = MaterialTheme.typography.caption1,
                        color = MaterialTheme.colors.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            items(otherSessions, key = { it.id }) { other ->
                OtherPlayerChip(
                    other = other,
                    fallbackTitle = fallbackTitle,
                    onSelect = {
                        onOp(MediaControlOp(MediaOpKind.SELECT_SESSION, sessionId = other.id))
                        onClose()
                    },
                )
            }
            item {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Button(
                        onClick = onClose,
                        shape = CircleShape,
                        colors = ButtonDefaults.secondaryButtonColors(),
                        modifier =
                            Modifier
                                .size(MORE_CLOSE_BUTTON_SIZE)
                                .semantics { contentDescription = closeLabel },
                    ) {
                        IconClose(
                            modifier = Modifier.size(MORE_CLOSE_ICON_SIZE).clearAndSetSemantics {},
                            tint = MaterialTheme.colors.onSurface,
                        )
                    }
                }
            }
        }
        PositionIndicator(scalingLazyListState = listState)
    }
}

@Composable
private fun SeekControlsRow(
    session: MediaSessionSnapshot,
    onOp: (MediaControlOp) -> Unit,
) {
    val backLabel = stringResource(R.string.media_back10)
    val fwdLabel = stringResource(R.string.media_fwd10)
    Row(
        modifier = Modifier.fillMaxWidth().height(MORE_ACTION_BUTTON_SIZE),
        horizontalArrangement = Arrangement.spacedBy(MORE_ROW_SPACING, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Button(
            onClick = { onOp(MediaControlOp(MediaOpKind.SEEK_BY, sessionId = session.id, deltaMs = -SEEK_STEP_MS)) },
            shape = CircleShape,
            colors = ButtonDefaults.secondaryButtonColors(),
            modifier =
                Modifier
                    .size(MORE_ACTION_BUTTON_SIZE)
                    .semantics { contentDescription = backLabel },
        ) {
            IconFastRewind(
                modifier = Modifier.size(MORE_ACTION_ICON_SIZE).clearAndSetSemantics {},
                tint = MaterialTheme.colors.onSurface,
            )
        }
        Button(
            onClick = { onOp(MediaControlOp(MediaOpKind.SEEK_BY, sessionId = session.id, deltaMs = SEEK_STEP_MS)) },
            shape = CircleShape,
            colors = ButtonDefaults.secondaryButtonColors(),
            modifier =
                Modifier
                    .size(MORE_ACTION_BUTTON_SIZE)
                    .semantics { contentDescription = fwdLabel },
        ) {
            IconFastForward(
                modifier = Modifier.size(MORE_ACTION_ICON_SIZE).clearAndSetSemantics {},
                tint = MaterialTheme.colors.onSurface,
            )
        }
    }
}

@Composable
private fun OtherPlayerChip(
    other: MediaSessionSnapshot,
    fallbackTitle: String,
    onSelect: () -> Unit,
) {
    val otherTitle =
        other.title
            .ifBlank { other.appLabel }
            .ifBlank { fallbackTitle }
    val otherApp = other.appLabel.takeIf { it.isNotBlank() && other.title.isNotBlank() }
    Chip(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        onClick = onSelect,
        label = {
            Text(
                otherTitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        secondaryLabel =
            if (otherApp != null) {
                {
                    Text(
                        otherApp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                null
            },
    )
}
