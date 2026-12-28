package com.vayunmathur.auto.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.auto.R
import com.vayunmathur.auto.platform.ActiveCallInfo
import com.vayunmathur.library.ui.IconCall
import com.vayunmathur.library.ui.IconCallEnd
import com.vayunmathur.library.ui.IconDialpad
import com.vayunmathur.library.ui.IconMic
import com.vayunmathur.library.ui.IconMicOff
import com.vayunmathur.library.ui.IconPause
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text

/**
 * Full-screen Coolwalk In-Call action bar: side-by-side Green Answer + Red Decline
 * pills on incoming calls, or labeled circular Mute / Keypad / Hold actions paired
 * with a wide red End Call pill during active calls.
 */
@Composable
fun CarInCallActionsBar(
    call: ActiveCallInfo,
    actionSize: Dp,
    keypadOpen: Boolean,
    onToggleKeypad: () -> Unit,
    callbacks: CarInCallCallbacks,
    modifier: Modifier = Modifier,
) {
    val palette = LocalCarPalette.current
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalAlignment = Alignment.Top,
    ) {
        if (call.isIncoming) {
            InCallWidePillButton(
                label = stringResource(R.string.car_call_answer),
                containerColor = palette.callAnswer,
                contentColor = palette.onCallAction,
                height = actionSize,
                onClick = callbacks.onAnswer,
            ) { IconCall(modifier = Modifier.size(28.dp), tint = palette.onCallAction) }
            InCallWidePillButton(
                label = stringResource(R.string.car_call_decline),
                containerColor = palette.callEnd,
                contentColor = palette.onCallAction,
                height = actionSize,
                onClick = callbacks.onEnd,
            ) { IconCallEnd(modifier = Modifier.size(28.dp), tint = palette.onCallAction) }
        } else {
            val muteBg = if (call.muted) palette.accent else palette.cardSurfaceElevated
            val muteFg = if (call.muted) palette.onAccent else palette.primaryText
            InCallLabeledCircle(
                label = stringResource(if (call.muted) R.string.car_call_unmute else R.string.car_call_mute),
                containerColor = muteBg,
                size = actionSize,
                onClick = callbacks.onMuteToggle,
            ) {
                if (call.muted) {
                    IconMicOff(modifier = Modifier.size(28.dp), tint = muteFg)
                } else {
                    IconMic(modifier = Modifier.size(28.dp), tint = muteFg)
                }
            }
            val keypadBg = if (keypadOpen) palette.accent else palette.cardSurfaceElevated
            val keypadFg = if (keypadOpen) palette.onAccent else palette.primaryText
            InCallLabeledCircle(
                label = stringResource(R.string.car_call_keypad),
                containerColor = keypadBg,
                size = actionSize,
                onClick = onToggleKeypad,
            ) { IconDialpad(modifier = Modifier.size(28.dp), tint = keypadFg) }
            val holdBg = if (call.held) palette.accent else palette.cardSurfaceElevated
            val holdFg = if (call.held) palette.onAccent else palette.primaryText
            InCallLabeledCircle(
                label = stringResource(if (call.held) R.string.car_call_resume else R.string.car_call_hold),
                containerColor = holdBg,
                size = actionSize,
                onClick = callbacks.onHoldToggle,
            ) {
                if (call.held) {
                    IconPlay(modifier = Modifier.size(28.dp), tint = holdFg)
                } else {
                    IconPause(modifier = Modifier.size(28.dp), tint = holdFg)
                }
            }
            InCallWidePillButton(
                label = stringResource(R.string.car_call_end),
                containerColor = palette.callEnd,
                contentColor = palette.onCallAction,
                height = actionSize,
                onClick = callbacks.onEnd,
            ) { IconCallEnd(modifier = Modifier.size(28.dp), tint = palette.onCallAction) }
        }
    }
}

@Composable
private fun InCallLabeledCircle(
    label: String,
    containerColor: Color,
    size: Dp,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    val palette = LocalCarPalette.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = containerColor,
            modifier =
                Modifier.size(size).semantics {
                    contentDescription = label
                    role = Role.Button
                },
        ) {
            Box(modifier = Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) { icon() }
        }
        Text(
            text = label,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = palette.secondaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun InCallWidePillButton(
    label: String,
    containerColor: Color,
    contentColor: Color,
    height: Dp,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(percent = 50),
        color = containerColor,
        modifier =
            Modifier.widthIn(min = 144.dp).height(height).semantics {
                contentDescription = label
                role = Role.Button
            },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 24.dp).clearAndSetSemantics {},
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            icon()
            Text(
                text = label,
                fontSize = 19.sp,
                fontWeight = FontWeight.SemiBold,
                color = contentColor,
                maxLines = 1,
            )
        }
    }
}
