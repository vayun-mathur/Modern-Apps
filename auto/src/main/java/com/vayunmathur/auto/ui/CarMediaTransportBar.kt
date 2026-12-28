package com.vayunmathur.auto.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.auto.R
import com.vayunmathur.auto.platform.CarMediaActionIcon
import com.vayunmathur.auto.platform.CarMediaCustomAction
import com.vayunmathur.auto.platform.NowPlayingInfo
import com.vayunmathur.library.ui.IconFastForward
import com.vayunmathur.library.ui.IconFastRewind
import com.vayunmathur.library.ui.IconFavorite
import com.vayunmathur.library.ui.IconFavoriteBorder
import com.vayunmathur.library.ui.IconMoreVert
import com.vayunmathur.library.ui.IconPause
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.IconRepeat
import com.vayunmathur.library.ui.IconRepeatOne
import com.vayunmathur.library.ui.IconShuffle
import com.vayunmathur.library.ui.IconSkipNext
import com.vayunmathur.library.ui.IconSkipPrevious
import com.vayunmathur.library.ui.IconThumbDown
import com.vayunmathur.library.ui.IconThumbUp
import com.vayunmathur.library.ui.Surface

/**
 * Full-screen Coolwalk Now Playing transport row: dynamic album-accent Play/Pause
 * pill (`136dp × 64dp`), `56dp` Previous & Next buttons, and up to 3 session
 * custom action buttons (Like, Shuffle, Repeat, Thumbs Up/Down, Rewind/Forward).
 */
@Composable
fun CarMediaTransportBar(
    info: NowPlayingInfo?,
    accentColor: Color,
    onAccentColor: Color,
    callbacks: CarMediaAppCallbacks,
    modifier: Modifier = Modifier,
) {
    val isPlaying = info?.playing == true
    val prevEnabled = info?.hasPrevious == true
    val nextEnabled = info?.hasNext == true
    val playDesc = stringResource(if (isPlaying) R.string.car_media_pause else R.string.car_media_play)
    val customActions = info?.customActions.orEmpty().take(MAX_VISIBLE_CUSTOM_ACTIONS)

    Row(
        modifier = modifier.fillMaxWidth().padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TransportCircleButton(
            description = stringResource(R.string.car_media_previous),
            enabled = prevEnabled,
            containerColor = Color(0x2BFFFFFF),
            onClick = callbacks.onPrevious,
        ) {
            IconSkipPrevious(
                modifier = Modifier.size(32.dp),
                tint = if (prevEnabled) Color.White else Color.White.copy(alpha = 0.36f),
            )
        }
        Surface(
            onClick = callbacks.onPlayPause,
            shape = RoundedCornerShape(percent = 50),
            color = accentColor,
            modifier =
                Modifier.size(width = 136.dp, height = 64.dp).semantics {
                    contentDescription = playDesc
                    role = Role.Button
                },
        ) {
            Box(Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                if (isPlaying) {
                    IconPause(modifier = Modifier.size(36.dp), tint = onAccentColor)
                } else {
                    IconPlay(modifier = Modifier.size(36.dp), tint = onAccentColor)
                }
            }
        }
        TransportCircleButton(
            description = stringResource(R.string.car_media_next),
            enabled = nextEnabled,
            containerColor = Color(0x2BFFFFFF),
            onClick = callbacks.onNext,
        ) {
            IconSkipNext(
                modifier = Modifier.size(32.dp),
                tint = if (nextEnabled) Color.White else Color.White.copy(alpha = 0.36f),
            )
        }
        if (customActions.isNotEmpty()) {
            Spacer(Modifier.weight(1f))
            for (action in customActions) {
                CustomActionButton(
                    action = action,
                    accentColor = accentColor,
                    onAccentColor = onAccentColor,
                    onClick = { callbacks.onCustomAction(action.id) },
                )
            }
        }
    }
}

@Composable
private fun CustomActionButton(
    action: CarMediaCustomAction,
    accentColor: Color,
    onAccentColor: Color,
    onClick: () -> Unit,
) {
    val bg = if (action.active) accentColor else Color(0x2BFFFFFF)
    val fg = if (action.active) onAccentColor else Color.White
    TransportCircleButton(
        description = action.label,
        enabled = true,
        containerColor = bg,
        onClick = onClick,
    ) {
        val mod = Modifier.size(26.dp)
        when (action.iconHint) {
            CarMediaActionIcon.HEART -> IconFavoriteBorder(modifier = mod, tint = fg, contentDescription = null)
            CarMediaActionIcon.HEART_FILLED -> IconFavorite(modifier = mod, tint = fg, contentDescription = null)
            CarMediaActionIcon.SHUFFLE -> IconShuffle(modifier = mod, tint = fg)
            CarMediaActionIcon.REPEAT -> IconRepeat(modifier = mod, tint = fg)
            CarMediaActionIcon.REPEAT_ONE -> IconRepeatOne(modifier = mod, tint = fg)
            CarMediaActionIcon.THUMB_UP -> IconThumbUp(modifier = mod, tint = fg)
            CarMediaActionIcon.THUMB_DOWN -> IconThumbDown(modifier = mod, tint = fg)
            CarMediaActionIcon.REWIND -> IconFastRewind(modifier = mod, tint = fg)
            CarMediaActionIcon.FAST_FORWARD -> IconFastForward(modifier = mod, tint = fg)
            CarMediaActionIcon.GENERIC -> IconMoreVert(modifier = mod, tint = fg)
        }
    }
}

@Composable
private fun TransportCircleButton(
    description: String,
    enabled: Boolean,
    containerColor: Color,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = if (enabled) containerColor else Color(0x14FFFFFF),
        modifier =
            Modifier.size(56.dp).semantics {
                contentDescription = description
                role = Role.Button
            },
    ) {
        Box(Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) { icon() }
    }
}

private const val MAX_VISIBLE_CUSTOM_ACTIONS = 3
