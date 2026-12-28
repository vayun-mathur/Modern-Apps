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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.auto.R
import com.vayunmathur.auto.Route
import com.vayunmathur.auto.data.PinnedAppsPrefs
import com.vayunmathur.auto.platform.CarAppDiscovery
import com.vayunmathur.auto.platform.CarAppKind
import com.vayunmathur.auto.platform.CarAppRoles
import com.vayunmathur.auto.platform.CarApps
import com.vayunmathur.auto.platform.CarLauncherActions
import com.vayunmathur.auto.platform.CarLauncherState
import com.vayunmathur.auto.platform.DiscoveredApp
import com.vayunmathur.auto.platform.carRouteFor
import com.vayunmathur.auto.platform.navigateCarRoute
import com.vayunmathur.auto.platform.syncCarRoute
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.rememberLoadingNavBackStack

/**
 * The car launcher's Coolwalk Compose entry: adaptive navigation rail +
 * content pane backed by a `Route` [NavBackStack].
 *
 * On compact `800x480` displays (`!useVerticalRail`), the dashboard keeps `10dp`
 * gutters and `24dp` card corners above the `80dp` black rail, while full-screen
 * apps and App Launcher span full edge-to-edge (`800x400`, `0dp` corners).
 * Widescreen displays (`useVerticalRail`) keep `10dp` gutters and `24dp` corners.
 */
@Composable
fun LauncherRoot(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val selected by CarLauncherState.selectedApp.collectAsStateWithLifecycle()
    val discovered by CarLauncherState.discovered.collectAsStateWithLifecycle()
    val hasLoaded by CarLauncherState.hasLoadedDiscovered.collectAsStateWithLifecycle()
    val pinnedIds by CarLauncherState.pinnedOrder.collectAsStateWithLifecycle()
    val actions by CarLauncherState.actions.collectAsStateWithLifecycle()
    val templates by CarLauncherState.templates.collectAsStateWithLifecycle()
    val navSnapshot by CarLauncherState.navSnapshot.collectAsStateWithLifecycle()
    val nowPlaying by CarLauncherState.nowPlaying.collectAsStateWithLifecycle()
    val mediaBrowser by CarLauncherState.mediaBrowser.collectAsStateWithLifecycle()
    val drivingRestricted by CarLauncherState.drivingRestricted.collectAsStateWithLifecycle()
    val activeCall by CarLauncherState.activeCall.collectAsStateWithLifecycle()
    val messages by CarLauncherState.messages.collectAsStateWithLifecycle()
    val speakingMessageId by CarLauncherState.speakingMessageId.collectAsStateWithLifecycle()
    val assistant = remember(context) { CarApps.assistant(context) }

    val backStack =
        rememberLoadingNavBackStack<Route>(
            loading = Route.Loading,
            ready = hasLoaded,
            target = { carRouteFor(selected, discovered) },
        )
    val navApp = remember(discovered) { CarAppRoles.findNavApp(discovered) }
    val mediaApp =
        remember(discovered, nowPlaying?.packageName) {
            CarAppRoles.findMediaApp(discovered, nowPlaying?.packageName)
        }
    val messagingApp = remember(discovered) { CarAppRoles.findMessagingApp(discovered) }
    val callingApp = remember(discovered) { CarAppRoles.findCallingApp(discovered) }

    LaunchedEffect(hasLoaded, selected, discovered, actions) {
        if (!hasLoaded) return@LaunchedEffect
        syncCarRoute(backStack, selected, discovered)
        val app = discovered.firstOrNull { it.id == selected }
        when (app?.kind) {
            CarAppKind.CAR_APP_SERVICE -> actions.onAppSelected(app.component)
            CarAppKind.MEDIA_BROWSER -> actions.onMediaAppOpen(app)
            CarAppKind.BUILT_IN_PHONE, null -> Unit
        }
    }
    val top = backStack.backStack.lastOrNull()
    LaunchedEffect(top, activeCall) {
        if (top is Route.InCall && activeCall == null) {
            navigateCarRoute(backStack, Route.LauncherHome)
        } else if (top is Route.Phone && activeCall != null) {
            CarLauncherState.selectApp(null)
            navigateCarRoute(backStack, Route.InCall)
        }
    }
    LaunchedEffect(top, navApp, actions) {
        if (top is Route.LauncherHome && navApp != null) actions.onAppSelected(navApp.component)
    }

    val openAppId =
        when (top) {
            is Route.App -> top.appId
            is Route.MediaApp -> top.appId
            is Route.Phone -> CarAppDiscovery.BUILT_IN_PHONE_ID
            else -> null
        }
    val isDashboard = top == null || top is Route.LauncherHome || top is Route.Loading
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
            mediaBrowser = mediaBrowser,
            drivingRestricted = drivingRestricted,
            activeCall = activeCall,
            messages = messages,
            speakingMessageId = speakingMessageId,
            quickReplyText = stringResource(R.string.car_notifications_quick_reply_text),
        )
    val railCallbacks =
        buildRailCallbacks(
            state = contentState,
            backStack = backStack,
            actions = actions,
            onAssistant = { assistant?.launch?.let { runCatching { context.startActivity(it) } } },
        )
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
                showDashboardToggle = !isDashboard,
                inNotifications = top is Route.Notifications,
                hasAssistant = assistant != null,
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
                    CompositionLocalProvider(LocalCarCardShape provides CarCardShape) {
                        LauncherRouteBody(contentState, backStack, actions)
                    }
                }
            }
        } else {
            val edgeToEdge = !isDashboard
            val contentShape = if (edgeToEdge) RectangleShape else CarCardShape
            Column(Modifier.fillMaxSize()) {
                Box(
                    if (edgeToEdge) {
                        Modifier.weight(1f).fillMaxWidth()
                    } else {
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(start = CarGutterPadding, top = CarGutterPadding, end = CarGutterPadding)
                    },
                ) {
                    CompositionLocalProvider(LocalCarCardShape provides contentShape) {
                        LauncherRouteBody(contentState, backStack, actions)
                    }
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
    onAssistant: () -> Unit,
): CarRailCallbacks =
    CarRailCallbacks(
        onToggleHome = {
            CarLauncherState.selectApp(null)
            val onDashboard = state.top == null || state.top is Route.LauncherHome || state.top is Route.Loading
            val next = if (onDashboard) Route.AppLauncher else Route.LauncherHome
            navigateCarRoute(backStack, next)
        },
        onAssistant = onAssistant,
        onPin = { id ->
            if (id == state.openAppId) {
                val app = state.discovered.firstOrNull { it.id == id }
                when (app?.kind) {
                    CarAppKind.CAR_APP_SERVICE -> actions.onAppHomeTap(app.component)
                    CarAppKind.MEDIA_BROWSER -> actions.onMediaAppOpen(app)
                    CarAppKind.BUILT_IN_PHONE, null -> Unit
                }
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
