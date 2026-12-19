package com.vayunmathur.watch.wear.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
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
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.ListHeader
import androidx.wear.compose.material.LocalContentColor
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import androidx.wear.compose.material.scrollAway
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconMusicNote
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlOp
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlsState
import com.vayunmathur.library.wearlink.mediacontrols.MediaOpKind
import com.vayunmathur.library.wearlink.mediacontrols.MediaSessionSnapshot
import com.vayunmathur.watch.wear.R

private const val OTHER_PLAYERS_TAG = "MediaControlsMoreContent"
private val OTHER_PLAYERS_LIST_PADDING = PaddingValues(top = 28.dp, bottom = 36.dp, start = 10.dp, end = 10.dp)
private val PLAYER_CHIP_SPACING = 6.dp
private val PLAYER_CHIP_HORIZONTAL_PADDING = 4.dp
private val CLOSE_BUTTON_TOP_PADDING = 4.dp
private val CLOSE_BUTTON_SIZE = 48.dp
private val CLOSE_ICON_SIZE = 22.dp

/**
 * Round-optimized Wear OS player switcher opened from the bottom Other players
 * button on the Now Playing screen. Displays all active media sessions with
 * app name, track/artist subtitle, playing/selected indicator, rotary list
 * scrolling, and a bottom close action.
 */
@Composable
fun MediaControlsMoreContent(
    state: MediaControlsState,
    session: MediaSessionSnapshot,
    onOp: (MediaControlOp) -> Unit,
    onClose: () -> Unit,
    showTimeText: Boolean = false,
) {
    val centerItemIndex = if (state.sessions.isNotEmpty()) 1 else 0
    val listState = rememberScalingLazyListState(initialCenterItemIndex = centerItemIndex)
    val focusRequester = remember { FocusRequester() }
    val fallbackTitle = stringResource(R.string.media_controls)
    val headerText = stringResource(R.string.media_other_players)
    val closeLabel = stringResource(R.string.media_close)

    LaunchedEffect(Unit) {
        try {
            focusRequester.requestFocus()
        } catch (e: IllegalStateException) {
            Log.dev(OTHER_PLAYERS_TAG, "Other players list focus requester not yet attached", e)
        }
    }

    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colors.background),
    ) {
        ScalingLazyColumn(
            state = listState,
            contentPadding = OTHER_PLAYERS_LIST_PADDING,
            verticalArrangement = Arrangement.spacedBy(PLAYER_CHIP_SPACING),
            autoCentering = AutoCenteringParams(itemIndex = centerItemIndex),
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
                        headerText,
                        modifier = Modifier.semantics { heading() },
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            items(state.sessions, key = { it.id }) { player ->
                val isSelected = player.id == session.id
                PlayerSessionChip(
                    player = player,
                    isSelected = isSelected,
                    fallbackTitle = fallbackTitle,
                    onSelect = {
                        if (!isSelected) {
                            onOp(MediaControlOp(MediaOpKind.SELECT_SESSION, sessionId = player.id))
                        }
                        onClose()
                    },
                )
            }
            item {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(top = CLOSE_BUTTON_TOP_PADDING),
                    contentAlignment = Alignment.Center,
                ) {
                    Button(
                        onClick = onClose,
                        shape = CircleShape,
                        colors = ButtonDefaults.secondaryButtonColors(),
                        modifier =
                            Modifier
                                .size(CLOSE_BUTTON_SIZE)
                                .semantics { contentDescription = closeLabel },
                    ) {
                        IconClose(
                            modifier = Modifier.size(CLOSE_ICON_SIZE).clearAndSetSemantics {},
                            tint = LocalContentColor.current,
                        )
                    }
                }
            }
        }
        PositionIndicator(scalingLazyListState = listState)
        if (showTimeText) {
            TimeText(
                modifier = Modifier.scrollAway(scrollState = listState, itemIndex = centerItemIndex),
            )
        }
    }
}

@Composable
private fun PlayerSessionChip(
    player: MediaSessionSnapshot,
    isSelected: Boolean,
    fallbackTitle: String,
    onSelect: () -> Unit,
) {
    val primaryLabel =
        player.appLabel
            .ifBlank { player.title }
            .ifBlank { fallbackTitle }
    val subtitle =
        listOfNotNull(
            player.title.takeIf { it.isNotBlank() && it != primaryLabel },
            player.artist.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
    Chip(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = PLAYER_CHIP_HORIZONTAL_PADDING)
                .semantics { selected = isSelected },
        colors = if (isSelected) ChipDefaults.primaryChipColors() else ChipDefaults.secondaryChipColors(),
        onClick = onSelect,
        icon = {
            val tint = LocalContentColor.current
            val iconMod = Modifier.size(ChipDefaults.IconSize).clearAndSetSemantics {}
            when {
                player.isPlaying -> IconPlay(iconMod, tint)
                isSelected -> IconCheck(iconMod, tint)
                else -> IconMusicNote(iconMod, tint)
            }
        },
        label = {
            Text(
                primaryLabel,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        secondaryLabel =
            if (subtitle.isNotEmpty()) {
                {
                    Text(
                        subtitle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                null
            },
    )
}
