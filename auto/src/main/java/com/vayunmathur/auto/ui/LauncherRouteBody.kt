package com.vayunmathur.auto.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.auto.Route
import com.vayunmathur.auto.platform.ActiveCallInfo
import com.vayunmathur.auto.platform.CarLauncherActions
import com.vayunmathur.auto.platform.CarLauncherState
import com.vayunmathur.auto.platform.CarMediaBrowserState
import com.vayunmathur.auto.platform.CarMirroredMessage
import com.vayunmathur.auto.platform.CarPhoneDirectory
import com.vayunmathur.auto.platform.DiscoveredApp
import com.vayunmathur.auto.platform.NowPlayingInfo
import com.vayunmathur.auto.platform.PhoneDirectorySnapshot
import com.vayunmathur.auto.platform.navigateCarRoute
import com.vayunmathur.auto.protocol.NavSnapshot
import com.vayunmathur.library.carhost.HostTemplate
import com.vayunmathur.library.util.NavBackStack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Aggregated car-launcher UI state shared between [LauncherRoot] and [LauncherRouteBody]. */
internal data class LauncherContentState(
    val top: Route?,
    val openAppId: String?,
    val discovered: List<DiscoveredApp>,
    val navApp: DiscoveredApp?,
    val mediaApp: DiscoveredApp?,
    val messagingApp: DiscoveredApp?,
    val callingApp: DiscoveredApp?,
    val templates: Map<String, HostTemplate>,
    val navSnapshot: NavSnapshot?,
    val nowPlaying: NowPlayingInfo?,
    val mediaBrowser: CarMediaBrowserState,
    val drivingRestricted: Boolean,
    val activeCall: ActiveCallInfo?,
    val messages: List<CarMirroredMessage>,
    val speakingMessageId: String? = null,
    val quickReplyText: String,
)

/** Dispatches the active car [Route] inside [LauncherRoot]'s rounded content area. */
@Composable
internal fun LauncherRouteBody(
    state: LauncherContentState,
    backStack: NavBackStack<Route>,
    actions: CarLauncherActions,
) {
    val context = LocalContext.current
    when (val destination = state.top) {
        is Route.Loading -> Box(Modifier.fillMaxSize())
        is Route.App -> AppScreen(appId = destination.appId, modifier = Modifier.fillMaxSize())
        is Route.MediaApp -> {
            val selectedMedia = state.discovered.firstOrNull { it.id == destination.appId }
            val effectiveBrowser =
                if (state.mediaBrowser.appId == destination.appId) {
                    state.mediaBrowser
                } else {
                    CarMediaBrowserState(
                        appId = destination.appId,
                        packageName = selectedMedia?.component?.packageName,
                        appLabel = selectedMedia?.label?.toString().orEmpty(),
                        appIcon = selectedMedia?.icon,
                        loading = true,
                    )
                }
            CarMediaAppScreen(
                browserState = effectiveBrowser,
                nowPlaying = state.nowPlaying,
                callbacks =
                    CarMediaAppCallbacks(
                        onSelectTab = actions.onMediaTabSelect,
                        onBrowseInto = actions.onMediaBrowseInto,
                        onNavigateUp = actions.onMediaNavigateUp,
                        onPlayItem = actions.onMediaPlayItem,
                        onPlayPause = actions.onMediaTap,
                        onPrevious = actions.onPreviousTap,
                        onNext = actions.onNextTap,
                        onSeekTo = actions.onMediaSeekTo,
                        onCustomAction = actions.onMediaCustomAction,
                        onPlayQueueIndex = actions.onMediaPlayQueueIndex,
                    ),
                modifier = Modifier.fillMaxSize(),
            )
        }
        is Route.Phone -> {
            val directory by produceState(initialValue = PhoneDirectorySnapshot(), context, destination) {
                value = withContext(Dispatchers.IO) { CarPhoneDirectory.load(context) }
            }
            CarPhoneScreen(
                directory = directory,
                onPlaceCall = actions.onPlaceCall,
                modifier = Modifier.fillMaxSize(),
            )
        }
        is Route.AppLauncher ->
            LauncherHomeGrid(
                apps = state.discovered,
                onOpen = { CarLauncherState.selectApp(it) },
                modifier = Modifier.fillMaxSize(),
            )
        is Route.Notifications ->
            CarNotificationsScreen(
                messages = state.messages,
                canOpenMessaging = state.messagingApp != null,
                speakingMessageId = state.speakingMessageId,
                callbacks =
                    CarNotificationsCallbacks(
                        onClearAll = { CarLauncherState.clearMirroredMessages() },
                        onClose = { navigateCarRoute(backStack, Route.LauncherHome) },
                        onReply = { msg ->
                            if (msg.canReply) {
                                actions.onQuickReply(msg.threadId, state.quickReplyText)
                                CarLauncherState.dismissMirroredMessage(msg.id)
                            } else if (state.messagingApp != null) {
                                CarLauncherState.selectApp(state.messagingApp.id)
                            }
                        },
                        onDismiss = { CarLauncherState.dismissMirroredMessage(it) },
                        onReadAloud = actions.onReadAloud,
                        onMarkRead = { msg -> actions.onMarkRead(msg.threadId, msg.id) },
                        onQuickReply = { msg, replyText ->
                            if (msg.canReply) {
                                actions.onQuickReply(msg.threadId, replyText)
                                CarLauncherState.dismissMirroredMessage(msg.id)
                            }
                        },
                    ),
                modifier = Modifier.fillMaxSize(),
            )
        is Route.InCall ->
            CarInCallScreen(
                call = state.activeCall,
                callbacks =
                    CarInCallCallbacks(
                        onBack = { navigateCarRoute(backStack, Route.LauncherHome) },
                        onAnswer = actions.onAnswerCall,
                        onEnd = actions.onEndCall,
                        onMuteToggle = actions.onMuteToggle,
                        onHoldToggle = actions.onHoldToggle,
                        onSendDtmf = actions.onSendDtmf,
                    ),
                modifier = Modifier.fillMaxSize(),
            )
        else ->
            CarDashboard(
                state =
                    CarDashboardState(
                        navApp = state.navApp,
                        navTemplate = state.navApp?.let { state.templates[it.id] },
                        navSnapshot = state.navSnapshot,
                        mediaApp = state.mediaApp,
                        nowPlaying = state.nowPlaying,
                        drivingRestricted = state.drivingRestricted,
                        activeCall = state.activeCall,
                        messages = state.messages,
                        speakingMessageId = state.speakingMessageId,
                    ),
                callbacks =
                    CarDashboardCallbacks(
                        onOpenNav = { state.navApp?.let { CarLauncherState.selectApp(it.id) } },
                        onOpenMedia = { state.mediaApp?.let { CarLauncherState.selectApp(it.id) } },
                        onOpenInCall = {
                            CarLauncherState.selectApp(null)
                            navigateCarRoute(backStack, Route.InCall)
                        },
                        onOpenNotifications = {
                            CarLauncherState.selectApp(null)
                            navigateCarRoute(backStack, Route.Notifications)
                        },
                        onDismissMessage = { CarLauncherState.dismissMirroredMessage(it) },
                        onPlayPause = actions.onMediaTap,
                        onPrevious = actions.onPreviousTap,
                        onNext = actions.onNextTap,
                        onAnswerCall = actions.onAnswerCall,
                        onEndCall = actions.onEndCall,
                        onMuteToggle = actions.onMuteToggle,
                        onHoldToggle = actions.onHoldToggle,
                        onReadAloudMessage = actions.onReadAloud,
                    ),
                modifier = Modifier.fillMaxSize(),
            )
    }
}
