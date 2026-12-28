package com.vayunmathur.auto.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vayunmathur.auto.platform.ActiveCallInfo
import com.vayunmathur.auto.platform.CarMirroredMessage
import com.vayunmathur.auto.platform.DiscoveredApp
import com.vayunmathur.auto.platform.NowPlayingInfo
import com.vayunmathur.auto.protocol.NavSnapshot
import com.vayunmathur.library.carhost.HostTemplate

/** Combined state for the Coolwalk split-screen dashboard (`Route.LauncherHome`). */
@Immutable
data class CarDashboardState(
    val navApp: DiscoveredApp?,
    val navTemplate: HostTemplate? = null,
    val navSnapshot: NavSnapshot? = null,
    val mediaApp: DiscoveredApp? = null,
    val nowPlaying: NowPlayingInfo? = null,
    val drivingRestricted: Boolean = false,
    val activeCall: ActiveCallInfo? = null,
    val messages: List<CarMirroredMessage> = emptyList(),
    val speakingMessageId: String? = null,
    val nowMillis: Long? = null,
)

/** Actions emitted by the Coolwalk split-screen dashboard. */
@Immutable
data class CarDashboardCallbacks(
    val onOpenNav: () -> Unit,
    val onOpenMedia: () -> Unit,
    val onOpenInCall: () -> Unit,
    val onOpenNotifications: () -> Unit,
    val onDismissMessage: (String) -> Unit,
    val onPlayPause: () -> Unit,
    val onPrevious: () -> Unit,
    val onNext: () -> Unit,
    val onAnswerCall: () -> Unit,
    val onEndCall: () -> Unit,
    val onMuteToggle: () -> Unit,
    val onHoldToggle: () -> Unit,
    val onReadAloudMessage: (CarMirroredMessage) -> Unit = {},
)

/**
 * Coolwalk split-screen dashboard (`Route.LauncherHome`):
 * - Primary left card (~65–68.75% width): active navigation map + turn overlay.
 * - Secondary right column (~31.25–35% width, `10dp` gutter): stacks up to two
 *   `24dp` rounded cards (active call > unread message above media, or media
 *   filling the column when neither call nor unread message is present).
 */
@Composable
fun CarDashboard(
    state: CarDashboardState,
    callbacks: CarDashboardCallbacks,
    modifier: Modifier = Modifier,
    mapContent: @Composable (Modifier) -> Unit = { CarMapSurfaceIsland(it, forwardTouches = false) },
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val widescreen = maxWidth >= WIDESCREEN_DASHBOARD_THRESHOLD
        val activeCall = state.activeCall
        val latestMessage = if (activeCall == null) state.messages.firstOrNull() else null
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(CarGutterPadding),
        ) {
            CarDashboardNavCard(
                state =
                    CarDashboardNavState(
                        navApp = state.navApp,
                        template = state.navTemplate,
                        snapshot = state.navSnapshot,
                    ),
                onOpenNav = callbacks.onOpenNav,
                modifier =
                    if (widescreen) {
                        Modifier.weight(CAR_DASHBOARD_WIDESCREEN_PRIMARY_WEIGHT).fillMaxHeight()
                    } else {
                        Modifier.weight(1f).fillMaxHeight()
                    },
                mapContent = mapContent,
            )
            Column(
                modifier =
                    if (widescreen) {
                        Modifier.weight(1f - CAR_DASHBOARD_WIDESCREEN_PRIMARY_WEIGHT).fillMaxHeight()
                    } else {
                        Modifier.width(CarDashboardSecondaryCompactWidth).fillMaxHeight()
                    },
                verticalArrangement = Arrangement.spacedBy(CarGutterPadding),
            ) {
                if (activeCall != null) {
                    CarCallCard(
                        call = activeCall,
                        callbacks =
                            CarCallCardCallbacks(
                                onOpenInCall = callbacks.onOpenInCall,
                                onAnswer = callbacks.onAnswerCall,
                                onEnd = callbacks.onEndCall,
                                onMuteToggle = callbacks.onMuteToggle,
                                onHoldToggle = callbacks.onHoldToggle,
                            ),
                        modifier = Modifier.weight(CALL_CARD_WEIGHT),
                        nowMillis = state.nowMillis,
                    )
                } else if (latestMessage != null) {
                    CarMessageCard(
                        message = latestMessage,
                        unreadCount = state.messages.size,
                        onOpen = callbacks.onOpenNotifications,
                        onDismiss = { callbacks.onDismissMessage(latestMessage.id) },
                        onReadAloud = { callbacks.onReadAloudMessage(latestMessage) },
                        isSpeaking = state.speakingMessageId == latestMessage.id,
                        nowMillis = state.nowMillis,
                        modifier = Modifier.weight(MESSAGE_CARD_WEIGHT),
                    )
                }
                CarMediaCard(
                    state =
                        CarMediaCardState(
                            nowPlaying = state.nowPlaying,
                            drivingRestricted = state.drivingRestricted,
                            hasMediaApp = state.mediaApp != null,
                        ),
                    callbacks =
                        CarMediaCardCallbacks(
                            onOpenMedia = callbacks.onOpenMedia,
                            onPlayPause = callbacks.onPlayPause,
                            onPrevious = callbacks.onPrevious,
                            onNext = callbacks.onNext,
                        ),
                    modifier =
                        Modifier.weight(
                            when {
                                activeCall != null -> 1f - CALL_CARD_WEIGHT
                                latestMessage != null -> 1f - MESSAGE_CARD_WEIGHT
                                else -> 1f
                            },
                        ),
                )
            }
        }
    }
}

private val WIDESCREEN_DASHBOARD_THRESHOLD = 850.dp
private const val CALL_CARD_WEIGHT = 0.46f
private const val MESSAGE_CARD_WEIGHT = 0.40f
