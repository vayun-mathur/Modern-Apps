package com.vayunmathur.auto.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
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
import com.vayunmathur.auto.domain.CarUiFormatters
import com.vayunmathur.auto.platform.ActiveCallInfo
import com.vayunmathur.auto.platform.CarAppRoles
import com.vayunmathur.auto.platform.CarPhoneDirectory
import com.vayunmathur.library.ui.IconBack
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.seconds

/** Actions emitted by the full-screen Coolwalk In-Call view (`Route.InCall`). */
@Immutable
data class CarInCallCallbacks(
    val onBack: () -> Unit,
    val onAnswer: () -> Unit,
    val onEnd: () -> Unit,
    val onMuteToggle: () -> Unit,
    val onHoldToggle: () -> Unit,
    val onSendDtmf: (Char) -> Unit = {},
)

/**
 * Full-screen Coolwalk in-call view (`Route.InCall`): subtle radial glow behind
 * a large contact monogram avatar, resolved caller name + formatted phone subtitle,
 * live status pill, labeled circular Mute / Keypad / Hold actions with an inline
 * DTMF keypad overlay, and prominent wide End / Answer / Decline pills.
 */
@Composable
fun CarInCallScreen(
    call: ActiveCallInfo?,
    callbacks: CarInCallCallbacks,
    modifier: Modifier = Modifier,
    nowMillis: Long? = null,
    initialKeypadOpen: Boolean = false,
) {
    val palette = LocalCarPalette.current
    val context = LocalContext.current
    val lookedUpName by produceState<String?>(initialValue = null, call?.callerName, call?.number) {
        if (call == null || !call.callerName.isNullOrBlank() || call.number.isNullOrBlank()) {
            value = null
            return@produceState
        }
        value = withContext(Dispatchers.IO) { CarPhoneDirectory.lookupCallerName(context, call.number) }
    }
    val resolvedName = call?.callerName?.takeIf { it.isNotBlank() } ?: lookedUpName
    val formattedNumber = call?.number?.takeIf { it.isNotBlank() }?.let { CarUiFormatters.formatDialedNumber(it) }
    val callerTitle = resolvedName ?: formattedNumber ?: stringResource(R.string.car_call_unknown)
    val callerSubtitle =
        if (resolvedName != null &&
            formattedNumber != null &&
            formattedNumber != resolvedName
        ) {
            formattedNumber
        } else {
            null
        }
    val clockNow = rememberClock(1.seconds)
    val statusText =
        when {
            call == null -> stringResource(R.string.car_call_unknown)
            call.isIncoming -> stringResource(R.string.car_call_incoming)
            call.held -> stringResource(R.string.car_call_on_hold)
            else -> CarAppRoles.formatCallDuration(call.acceptedMs, nowMillis ?: clockNow())
        }
    val backDescription = stringResource(R.string.car_in_call_back)
    var keypadOpen by remember(call?.number, initialKeypadOpen) { mutableStateOf(initialKeypadOpen) }
    var dtmfDigits by remember(call?.number) { mutableStateOf("") }
    val glowColor =
        when {
            call?.isIncoming == true -> palette.callAnswer
            call?.held == true -> palette.accent
            else -> contactAvatarColor(callerTitle)
        }

    Surface(
        modifier = modifier.fillMaxSize(),
        shape = LocalCarCardShape.current,
        color = palette.cardSurface,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val compact = maxHeight < COMPACT_IN_CALL_HEIGHT
            val avatarSize = if (compact) 84.dp else 112.dp
            val actionSize = if (compact) 62.dp else 72.dp

            Box(
                Modifier.fillMaxSize().background(
                    Brush.radialGradient(
                        colors = listOf(glowColor.copy(alpha = if (palette.dark) 0.28f else 0.14f), Color.Transparent),
                        radius = 480f,
                    ),
                ),
            )
            Surface(
                onClick = callbacks.onBack,
                shape = CircleShape,
                color = palette.cardSurfaceElevated,
                modifier =
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(16.dp)
                        .size(52.dp)
                        .semantics {
                            contentDescription = backDescription
                            role = Role.Button
                        },
            ) {
                Box(modifier = Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                    IconBack(modifier = Modifier.size(26.dp), tint = palette.primaryText)
                }
            }

            if (keypadOpen && call != null && !call.isIncoming) {
                Box(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CarInCallKeypadOverlay(
                        dtmfDigits = dtmfDigits,
                        onDigit = { digit ->
                            dtmfDigits = CarUiFormatters.appendDtmfDigit(dtmfDigits, digit)
                            callbacks.onSendDtmf(digit)
                        },
                        onClose = { keypadOpen = false },
                    )
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement =
                        Arrangement.spacedBy(
                            if (compact) 10.dp else 16.dp,
                            Alignment.CenterVertically,
                        ),
                ) {
                    CarContactAvatar(
                        displayName = callerTitle,
                        size = avatarSize,
                        ringColor = glowColor.copy(alpha = 0.55f),
                    )
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = callerTitle,
                            fontSize = if (compact) 26.sp else 32.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (callerSubtitle != null) {
                            Text(
                                text = callerSubtitle,
                                fontSize = 18.sp,
                                color = palette.secondaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        InCallStatusPill(call = call, statusText = statusText)
                    }
                    if (call != null) {
                        CarInCallActionsBar(
                            call = call,
                            actionSize = actionSize,
                            keypadOpen = keypadOpen,
                            onToggleKeypad = { keypadOpen = !keypadOpen },
                            callbacks = callbacks,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InCallStatusPill(
    call: ActiveCallInfo?,
    statusText: String,
) {
    val palette = LocalCarPalette.current
    val pillBg =
        when {
            call?.isIncoming == true -> palette.callAnswer.copy(alpha = if (palette.dark) 0.28f else 0.16f)
            call?.held == true -> palette.accent.copy(alpha = if (palette.dark) 0.24f else 0.14f)
            else -> palette.cardSurfaceElevated
        }
    val pillFg =
        when {
            call?.isIncoming == true -> if (palette.dark) Color(0xFF81C995) else palette.callAnswer
            call?.held == true -> palette.accent
            else -> palette.primaryText
        }
    Surface(shape = RoundedCornerShape(percent = 50), color = pillBg) {
        Text(
            text = statusText,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            color = pillFg,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 5.dp),
        )
    }
}

private val COMPACT_IN_CALL_HEIGHT = 430.dp
