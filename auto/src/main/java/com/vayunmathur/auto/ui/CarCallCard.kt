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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.auto.R
import com.vayunmathur.auto.platform.ActiveCallInfo
import com.vayunmathur.auto.platform.CarAppRoles
import com.vayunmathur.auto.platform.CarPhoneDirectory
import com.vayunmathur.library.ui.IconCall
import com.vayunmathur.library.ui.IconCallEnd
import com.vayunmathur.library.ui.IconMic
import com.vayunmathur.library.ui.IconMicOff
import com.vayunmathur.library.ui.IconPause
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
 * Coolwalk dashboard secondary call card: shows resolved caller name, colored
 * monogram initials avatar, live status/duration pill, and crisp `52dp` call controls.
 * Tapping the card opens the full-screen [CarInCallScreen].
 */
@Composable
fun CarCallCard(
    call: ActiveCallInfo,
    callbacks: CarCallCardCallbacks,
    modifier: Modifier = Modifier,
    nowMillis: Long? = null,
) {
    val palette = LocalCarPalette.current
    val context = LocalContext.current
    val lookedUpName by produceState<String?>(initialValue = null, call.callerName, call.number) {
        if (!call.callerName.isNullOrBlank() || call.number.isNullOrBlank()) {
            value = null
            return@produceState
        }
        value = withContext(Dispatchers.IO) { CarPhoneDirectory.lookupCallerName(context, call.number) }
    }
    val caller =
        call.callerName?.takeIf { it.isNotBlank() }
            ?: lookedUpName
            ?: call.number?.takeIf { it.isNotBlank() }
            ?: stringResource(R.string.car_call_unknown)
    val clockNow = rememberClock(1.seconds)
    val statusText =
        when {
            call.isIncoming -> stringResource(R.string.car_call_incoming)
            call.held -> stringResource(R.string.car_call_on_hold)
            else -> CarAppRoles.formatCallDuration(call.acceptedMs, nowMillis ?: clockNow())
        }
    val pillBg =
        when {
            call.isIncoming -> palette.callAnswer.copy(alpha = if (palette.dark) 0.28f else 0.16f)
            call.held -> palette.accent.copy(alpha = if (palette.dark) 0.24f else 0.14f)
            else -> palette.cardSurfaceElevated
        }
    val pillFg =
        when {
            call.isIncoming -> if (palette.dark) Color(0xFF81C995) else palette.callAnswer
            call.held -> palette.accent
            else -> palette.primaryText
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
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CarContactAvatar(
                    displayName = caller,
                    size = 44.dp,
                    ringColor = if (call.isIncoming) palette.callAnswer else null,
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = caller,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Surface(shape = RoundedCornerShape(percent = 50), color = pillBg) {
                        Text(
                            text = statusText,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = pillFg,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
                        )
                    }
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
            ) { IconCall(modifier = Modifier.size(24.dp), tint = palette.onCallAction) }
            CallRoundAction(
                description = stringResource(R.string.car_call_decline),
                containerColor = palette.callEnd,
                onClick = callbacks.onEnd,
            ) { IconCallEnd(modifier = Modifier.size(24.dp), tint = palette.onCallAction) }
        } else {
            val muteBg = if (call.muted) palette.accent else palette.cardSurfaceElevated
            val muteFg = if (call.muted) palette.onAccent else palette.primaryText
            CallRoundAction(
                description = stringResource(if (call.muted) R.string.car_call_unmute else R.string.car_call_mute),
                containerColor = muteBg,
                onClick = callbacks.onMuteToggle,
            ) {
                if (call.muted) {
                    IconMicOff(modifier = Modifier.size(22.dp), tint = muteFg)
                } else {
                    IconMic(modifier = Modifier.size(22.dp), tint = muteFg)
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
                    IconPlay(modifier = Modifier.size(22.dp), tint = holdFg)
                } else {
                    IconPause(modifier = Modifier.size(22.dp), tint = holdFg)
                }
            }
            CallRoundAction(
                description = stringResource(R.string.car_call_end),
                containerColor = palette.callEnd,
                onClick = callbacks.onEnd,
            ) { IconCallEnd(modifier = Modifier.size(24.dp), tint = palette.onCallAction) }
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
            Modifier.size(52.dp).semantics {
                contentDescription = description
                role = Role.Button
            },
    ) {
        Box(modifier = Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) { icon() }
    }
}
