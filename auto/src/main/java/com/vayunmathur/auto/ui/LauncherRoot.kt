package com.vayunmathur.auto.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.auto.R
import com.vayunmathur.auto.Route
import com.vayunmathur.auto.data.PinnedAppsPrefs
import com.vayunmathur.auto.platform.ActiveCallInfo
import com.vayunmathur.auto.platform.CarAppRoles
import com.vayunmathur.auto.platform.CarLauncherActions
import com.vayunmathur.auto.platform.CarLauncherState
import com.vayunmathur.auto.platform.CarMirroredMessage
import com.vayunmathur.auto.platform.DiscoveredApp
import com.vayunmathur.auto.platform.NowPlayingInfo
import com.vayunmathur.auto.platform.carRouteFor
import com.vayunmathur.auto.platform.navigateCarRoute
import com.vayunmathur.auto.platform.syncCarRoute
import com.vayunmathur.auto.protocol.NavSnapshot
import com.vayunmathur.library.carhost.HostTemplate
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.rememberLoadingNavBackStack

/**
 * The car launcher's Coolwalk Compose entry: adaptive navigation rail +
 * rounded `24dp` content pane backed by a `Route` [NavBackStack].
 *
 * Default destination is [Route.LauncherHome] (Coolwalk split-screen dashboard).
 * Rail actions switch between [Route.AppLauncher], [Route.Notifications],
 * [Route.InCall], and hosted [Route.App] destinations.
 */
@Composable
fun LauncherRoot(modifier: Modifier = Modifier) {
    val selected by CarLauncherState.selectedApp.collectAsStateWithLifecycle()
    val discovered by CarLauncherState.discovered.collectAsStateWithLifecycle()
    val hasLoaded by CarLauncherState.hasLoadedDiscovered.collectAsStateWithLifecycle()
    val pinnedIds by CarLauncherState.pinnedOrder.collectAsStateWithLifecycle()
    val actions by CarLauncherState.actions.collectAsStateWithLifecycle()
    val templates by CarLauncherState.templates.collectAsStateWithLifecycle()
    val navSnapshot by CarLauncherState.navSnapshot.collectAsStateWithLifecycle()
    val nowPlaying by CarLauncherState.nowPlaying.collectAsStateWithLifecycle()
    val drivingRestricted by CarLauncherState.drivingRestricted.collectAsStateWithLifecycle()
    val activeCall by CarLauncherState.activeCall.collectAsStateWithLifecycle()
    val messages by CarLauncherState.messages.collectAsStateWithLifecycle()

    val backStack =
        rememberLoadingNavBackStack<Route>(
            loading = Route.Loading,
            ready = hasLoaded,
            target = { carRouteFor(selected) },
        )
    val navApp = remember(discovered) { CarAppRoles.findNavApp(discovered) }
    val mediaApp = remember(discovered) { CarAppRoles.findMediaApp(discovered) }
    val messagingApp = remember(discovered) { CarAppRoles.findMessagingApp(discovered) }
    val callingApp = remember(discovered) { CarAppRoles.findCallingApp(discovered) }

    LaunchedEffect(hasLoaded, selected, discovered, actions) {
        if (!hasLoaded) return@LaunchedEffect
        syncCarRoute(backStack, selected)
        discovered.firstOrNull { it.id == selected }?.let { actions.onAppSelected(it.component) }
    }
    val top = backStack.backStack.lastOrNull()
    LaunchedEffect(top, activeCall) {
        if (top is Route.InCall && activeCall == null) navigateCarRoute(backStack, Route.LauncherHome)
    }
    LaunchedEffect(top, navApp, actions) {
        if (top is Route.LauncherHome && navApp != null) actions.onAppSelected(navApp.component)
    }

    val openAppId = (top as? Route.App)?.appId
    val dock = rememberDockApps(pinnedIds, discovered, openAppId)
    val contentState =
        LauncherContentState(
            top = top,
            openAppId = openAppId,
            discovered = discovered,
            navApp = navApp,
            mediaApp = mediaApp,
            messagingApp = messagingApp,
            callingApp = callingApp,
            templates = templates,
            navSnapshot = navSnapshot,
            nowPlaying = nowPlaying,
            drivingRestricted = drivingRestricted,
            activeCall = activeCall,
            messages = messages,
            quickReplyText = stringResource(R.string.car_notifications_quick_reply_text),
        )
    val railCallbacks = buildRailCallbacks(contentState, backStack, actions)
    val ongoingWidget = buildOngoingRailWidget(contentState)
    val palette = LocalCarPalette.current

    BoxWithConstraints(modifier = modifier.fillMaxSize().background(palette.backdrop)) {
        val useVerticalRail =
            maxWidth >= CarVerticalRailBreakpointDp &&
                (maxHeight <= 0.dp || maxWidth / maxHeight >= CAR_VERTICAL_RAIL_ASPECT_RATIO)
        val railState =
            CarRailState(
                pinned = dock,
                selectedId = openAppId,
                inAppLauncher = top is Route.AppLauncher,
                vertical = useVerticalRail,
                unreadMessageCount = messages.size,
                ongoingWidget = ongoingWidget,
            )
        if (useVerticalRail) {
            Row(Modifier.fillMaxSize()) {
                LauncherBottomBar(
                    state = railState,
                    callbacks = railCallbacks,
                    modifier = Modifier.width(CarVerticalRailWidth).fillMaxHeight(),
                )
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .padding(top = CarGutterPadding, end = CarGutterPadding, bottom = CarGutterPadding),
                ) {
                    LauncherRouteBody(contentState, backStack, actions)
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(start = CarGutterPadding, top = CarGutterPadding, end = CarGutterPadding),
                ) {
                    LauncherRouteBody(contentState, backStack, actions)
                }
                LauncherBottomBar(
                    state = railState,
                    callbacks = railCallbacks,
                    modifier = Modifier.fillMaxWidth().height(CarHorizontalRailHeight),
                )
            }
        }
    }
}

private data class LauncherContentState(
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
    val drivingRestricted: Boolean,
    val activeCall: ActiveCallInfo?,
    val messages: List<CarMirroredMessage>,
    val quickReplyText: String,
)

@Composable
private fun LauncherRouteBody(
    state: LauncherContentState,
    backStack: NavBackStack<Route>,
    actions: CarLauncherActions,
) {
    when (val destination = state.top) {
        is Route.Loading -> Box(Modifier.fillMaxSize())
        is Route.App -> AppScreen(appId = destination.appId, modifier = Modifier.fillMaxSize())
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
                    ),
                modifier = Modifier.fillMaxSize(),
            )
    }
}

@Composable
private fun rememberDockApps(
    pinnedIds: List<String>,
    discovered: List<DiscoveredApp>,
    openAppId: String?,
): List<DiscoveredApp> {
    val pinned =
        remember(pinnedIds, discovered) {
            val byId = discovered.associateBy { it.id }
            val ordered = pinnedIds.mapNotNull { byId[it] }
            (if (ordered.isNotEmpty()) ordered else discovered).take(PinnedAppsPrefs.MAX_PINNED)
        }
    return remember(pinned, openAppId, discovered) {
        if (openAppId != null && pinned.none { it.id == openAppId }) {
            val open = discovered.firstOrNull { it.id == openAppId }
            if (open != null) pinned + open else pinned
        } else {
            pinned
        }
    }
}

private fun buildOngoingRailWidget(state: LauncherContentState): CarRailWidgetModel? {
    val openId = state.openAppId ?: return null
    val call = state.activeCall
    if (call != null && openId != state.callingApp?.id) {
        return CarRailWidgetModel.Call(call)
    }
    val media = state.nowPlaying
    if (media?.shouldShowCard() == true && openId != state.mediaApp?.id) {
        return CarRailWidgetModel.Media(media, state.drivingRestricted)
    }
    return null
}

private fun buildRailCallbacks(
    state: LauncherContentState,
    backStack: NavBackStack<Route>,
    actions: CarLauncherActions,
): CarRailCallbacks =
    CarRailCallbacks(
        onToggleHome = {
            CarLauncherState.selectApp(null)
            val next = if (state.top is Route.AppLauncher) Route.LauncherHome else Route.AppLauncher
            navigateCarRoute(backStack, next)
        },
        onPin = { id ->
            if (id == state.openAppId) {
                state.discovered.firstOrNull { it.id == id }?.let { actions.onAppHomeTap(it.component) }
            } else {
                CarLauncherState.selectApp(id)
            }
        },
        onStatusClick = {
            CarLauncherState.selectApp(null)
            val next = if (state.top is Route.Notifications) Route.LauncherHome else Route.Notifications
            navigateCarRoute(backStack, next)
        },
        widgetCallbacks =
            CarRailWidgetCallbacks(
                onOpenCall = {
                    CarLauncherState.selectApp(null)
                    navigateCarRoute(backStack, Route.InCall)
                },
                onEndCall = actions.onEndCall,
                onOpenMedia = {
                    if (state.mediaApp != null) {
                        CarLauncherState.selectApp(state.mediaApp.id)
                    } else {
                        CarLauncherState.selectApp(null)
                        navigateCarRoute(backStack, Route.LauncherHome)
                    }
                },
                onPlayPause = actions.onMediaTap,
                onNext = actions.onNextTap,
            ),
    )
