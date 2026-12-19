package com.vayunmathur.watch.wear.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.LocalContentColor
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.library.ui.IconLibraryMusic
import com.vayunmathur.library.ui.IconMoreVert
import com.vayunmathur.library.ui.IconVolumeDown
import com.vayunmathur.library.ui.IconVolumeOff
import com.vayunmathur.library.ui.IconVolumeUp
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlOp
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlsState
import com.vayunmathur.library.wearlink.mediacontrols.MediaOpKind
import com.vayunmathur.library.wearlink.mediacontrols.MediaSessionSnapshot
import com.vayunmathur.watch.wear.R
import com.vayunmathur.watch.wear.domain.NowPlayingLayoutMetrics

private const val FOOTER_CAPTION_WIDTH_FRACTION = 0.62f
private val BOTTOM_ICON_SIZE = 20.dp

/**
 * Bottom band of the single-screen Now Playing layout: two or three compact
 * pill buttons (volume down, optional players/more overflow, volume up) plus
 * a single-line elapsed/duration or volume caption.
 */
@Composable
fun MediaControlsBottomRow(
    state: MediaControlsState,
    session: MediaSessionSnapshot,
    metrics: NowPlayingLayoutMetrics,
    onOp: (MediaControlOp) -> Unit,
    onOpenMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasOtherPlayers = state.sessions.any { it.id != session.id }
    val hasExtraSeek = session.canSeek && (session.canSkipPrevious || session.canSkipNext)
    val showCenterOverflow = hasOtherPlayers || hasExtraSeek
    val volDownLabel = stringResource(R.string.media_vol_down)
    val volUpLabel = stringResource(R.string.media_vol_up)
    val centerLabel = stringResource(if (hasOtherPlayers) R.string.media_other_players else R.string.media_more)
    val horizontalInset =
        if (showCenterOverflow) metrics.bottomThreeButtonInsetDp.dp else metrics.bottomTwoButtonInsetDp.dp
    val isMuted = state.maxVolume > 0 && state.volume <= 0

    Column(
        modifier = modifier.padding(top = metrics.bottomTopPaddingDp.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Top,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = horizontalInset),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BottomControlPill(
                label = volDownLabel,
                metrics = metrics,
                onClick = { onOp(MediaControlOp(MediaOpKind.ADJUST_VOLUME, volumeDelta = -1)) },
            ) {
                val tint = LocalContentColor.current
                val iconMod = Modifier.size(BOTTOM_ICON_SIZE).clearAndSetSemantics {}
                if (isMuted) IconVolumeOff(iconMod, tint) else IconVolumeDown(iconMod, tint)
            }
            if (showCenterOverflow) {
                BottomControlPill(
                    label = centerLabel,
                    metrics = metrics,
                    onClick = onOpenMore,
                ) {
                    val tint = LocalContentColor.current
                    val iconMod = Modifier.size(BOTTOM_ICON_SIZE).clearAndSetSemantics {}
                    if (hasOtherPlayers) IconLibraryMusic(iconMod, tint) else IconMoreVert(iconMod, tint)
                }
            }
            BottomControlPill(
                label = volUpLabel,
                metrics = metrics,
                onClick = { onOp(MediaControlOp(MediaOpKind.ADJUST_VOLUME, volumeDelta = 1)) },
            ) {
                IconVolumeUp(
                    modifier = Modifier.size(BOTTOM_ICON_SIZE).clearAndSetSemantics {},
                    tint = LocalContentColor.current,
                )
            }
        }
        Spacer(Modifier.height(2.dp))
        NowPlayingFooterCaption(state = state, session = session)
    }
}

@Composable
private fun BottomControlPill(
    label: String,
    metrics: NowPlayingLayoutMetrics,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    Button(
        onClick = onClick,
        shape = CircleShape,
        colors = ButtonDefaults.secondaryButtonColors(),
        modifier =
            Modifier
                .width(metrics.bottomButtonWidthDp.dp)
                .height(metrics.bottomButtonHeightDp.dp)
                .semantics { contentDescription = label },
    ) {
        icon()
    }
}

@Composable
private fun NowPlayingFooterCaption(
    state: MediaControlsState,
    session: MediaSessionSnapshot,
) {
    if (session.durationMs > 0L) {
        val posText = formatMediaTime(session.positionMs)
        val durText = formatMediaTime(session.durationMs)
        val spokenProgress = stringResource(R.string.media_progress_cd, posText, durText)
        Text(
            stringResource(R.string.media_progress, posText, durText),
            style = MaterialTheme.typography.caption2,
            color = MaterialTheme.colors.onSurfaceVariant,
            modifier =
                Modifier
                    .fillMaxWidth(FOOTER_CAPTION_WIDTH_FRACTION)
                    .semantics { contentDescription = spokenProgress },
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    } else if (state.maxVolume > 0) {
        val clampedVolume = state.volume.coerceIn(0, state.maxVolume)
        Text(
            stringResource(R.string.media_volume, clampedVolume, state.maxVolume),
            style = MaterialTheme.typography.caption2,
            color = MaterialTheme.colors.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth(FOOTER_CAPTION_WIDTH_FRACTION),
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
