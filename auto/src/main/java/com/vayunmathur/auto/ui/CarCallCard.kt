package com.vayunmathur.auto.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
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
import androidx.compose.ui.unit.dp
import com.vayunmathur.auto.R
import com.vayunmathur.auto.platform.ActiveCallInfo
import com.vayunmathur.auto.platform.CarAppRoles
import com.vayunmathur.library.ui.IconCall
import com.vayunmathur.library.ui.IconCallEnd
import com.vayunmathur.library.ui.IconMic
import com.vayunmathur.library.ui.IconMicOff
import com.vayunmathur.library.ui.IconPause
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberClock
import kotlin.time.Duration.Companion.seconds

/** Actions invoked from the Coolwalk dashboard's compact call card. */
@Immutable
data class CarCallCardCallbacks(
    val onOpenInCall: () -> Unit,
    val onAnswer: () -> Unit,
    val onEnd: () -> Unit,
    val onMuteToggle: () -> Unit,
    val onHoldToggle: () -> Unit,
)

/**
 * Coolwalk dashboard secondary call card: shows caller identity, incoming or
 * live elapsed status, and circular call controls. Tapping the card opens the
 * full-screen [CarInCallScreen].
 */
@Composable
fun CarCallCard(
    call: ActiveCallInfo,
    callbacks: CarCallCardCallbacks,
    modifier: Modifier = Modifier,
    nowMillis: Long? = null,
) {
    val palette = LocalCarPalette.current
    val caller = call.number?.takeIf { it.isNotBlank() } ?: stringResource(R.string.car_call_unknown)
    val clockNow = rememberClock(1.seconds)
    val statusText =
        when {
            call.isIncoming -> stringResource(R.string.car_call_incoming)
            call.held -> stringResource(R.string.car_call_on_hold)
            else -> CarAppRoles.formatCallDuration(call.acceptedMs, nowMillis ?: clockNow())
        }
    Surface(
        onClick = callbacks.onOpenInCall,
        modifier = modifier.fillMaxWidth(),
        shape = CarCardShape,
        color = palette.cardSurface,
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = CircleShape,
                    color = palette.callAnswer,
                    modifier = Modifier.size(36.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        IconCall(
                            modifier = Modifier.size(20.dp),
                            tint = palette.onCallAction,
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = caller,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (call.isIncoming) palette.callAnswer else palette.secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            CallCardButtonRow(call = call, callbacks = callbacks)
        }
    }
}

@Composable
private fun CallCardButtonRow(
    call: ActiveCallInfo,
    callbacks: CarCallCardCallbacks,
) {
    val palette = LocalCarPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (call.isIncoming) {
            CallRoundAction(
                description = stringResource(R.string.car_call_answer),
                containerColor = palette.callAnswer,
                onClick = callbacks.onAnswer,
            ) {
                IconCall(modifier = Modifier.size(22.dp), tint = palette.onCallAction)
            }
            CallRoundAction(
                description = stringResource(R.string.car_call_decline),
                containerColor = palette.callEnd,
                onClick = callbacks.onEnd,
            ) {
                IconCallEnd(modifier = Modifier.size(22.dp), tint = palette.onCallAction)
            }
        } else {
            val muteBg = if (call.muted) palette.accent else palette.cardSurfaceElevated
            val muteFg = if (call.muted) palette.onAccent else palette.primaryText
            CallRoundAction(
                description = stringResource(if (call.muted) R.string.car_call_unmute else R.string.car_call_mute),
                containerColor = muteBg,
                onClick = callbacks.onMuteToggle,
            ) {
                if (call.muted) {
                    IconMicOff(modifier = Modifier.size(20.dp), tint = muteFg)
                } else {
                    IconMic(modifier = Modifier.size(20.dp), tint = muteFg)
                }
            }
            val holdBg = if (call.held) palette.accent else palette.cardSurfaceElevated
            val holdFg = if (call.held) palette.onAccent else palette.primaryText
            CallRoundAction(
                description = stringResource(if (call.held) R.string.car_call_resume else R.string.car_call_hold),
                containerColor = holdBg,
                onClick = callbacks.onHoldToggle,
            ) {
                if (call.held) {
                    IconPlay(modifier = Modifier.size(20.dp), tint = holdFg)
                } else {
                    IconPause(modifier = Modifier.size(20.dp), tint = holdFg)
                }
            }
            CallRoundAction(
                description = stringResource(R.string.car_call_end),
                containerColor = palette.callEnd,
                onClick = callbacks.onEnd,
            ) {
                IconCallEnd(modifier = Modifier.size(22.dp), tint = palette.onCallAction)
            }
        }
    }
}

@Composable
private fun CallRoundAction(
    description: String,
    containerColor: Color,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = containerColor,
        modifier =
            Modifier
                .size(48.dp)
                .semantics {
                    contentDescription = description
                    role = Role.Button
                },
    ) {
        Box(modifier = Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
            icon()
        }
    }
}
