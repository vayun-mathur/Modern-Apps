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
 * Bottom band of the single-screen Now Playing layout: two compact volume pill
 * buttons (`-` / `+`) with an optional center player-switcher button when more
 * than one media player is active, plus a single-line elapsed/duration or
 * volume caption.
 */
@Composable
fun MediaControlsBottomRow(
    state: MediaControlsState,
    session: MediaSessionSnapshot,
    metrics: NowPlayingLayoutMetrics,
    onOp: (MediaControlOp) -> Unit,
    onOpenOtherPlayers: () -> Unit,
    modifier: Modifier = Modifier,
    displayedVolume: Int = state.volume,
) {
    val hasOtherPlayers = state.sessions.size > 1
    val volDownLabel = stringResource(R.string.media_vol_down)
    val volUpLabel = stringResource(R.string.media_vol_up)
    val otherPlayersLabel = stringResource(R.string.media_other_players)
    val horizontalInset =
        if (hasOtherPlayers) metrics.bottomThreeButtonInsetDp.dp else metrics.bottomTwoButtonInsetDp.dp
    val isMuted = state.maxVolume > 0 && displayedVolume <= 0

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
            if (hasOtherPlayers) {
                BottomControlPill(
                    label = otherPlayersLabel,
                    metrics = metrics,
                    onClick = onOpenOtherPlayers,
                ) {
                    IconLibraryMusic(
                        modifier = Modifier.size(BOTTOM_ICON_SIZE).clearAndSetSemantics {},
                        tint = LocalContentColor.current,
                    )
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
        NowPlayingFooterCaption(
            displayedVolume = displayedVolume,
            maxVolume = state.maxVolume,
            session = session,
        )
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
    displayedVolume: Int,
    maxVolume: Int,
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
    } else if (maxVolume > 0) {
        val clampedVolume = displayedVolume.coerceIn(0, maxVolume)
        Text(
            stringResource(R.string.media_volume, clampedVolume, maxVolume),
            style = MaterialTheme.typography.caption2,
            color = MaterialTheme.colors.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth(FOOTER_CAPTION_WIDTH_FRACTION),
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
