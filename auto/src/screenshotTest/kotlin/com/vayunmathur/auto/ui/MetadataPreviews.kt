package com.vayunmathur.auto.ui

import android.content.ComponentName
import androidx.car.app.CarAppService
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.auto.domain.PinnedAppRow
import com.vayunmathur.auto.platform.AudioSinkState
import com.vayunmathur.auto.platform.AudioSinkStatus
import com.vayunmathur.auto.platform.AutoConnectionState
import com.vayunmathur.auto.platform.CallDirection
import com.vayunmathur.auto.platform.CarAppDiscovery
import com.vayunmathur.auto.platform.CarAppKind
import com.vayunmathur.auto.platform.CarMediaBrowserState
import com.vayunmathur.auto.platform.CarMediaItem
import com.vayunmathur.auto.platform.CarMirroredMessage
import com.vayunmathur.auto.platform.DiscoveredApp
import com.vayunmathur.auto.platform.NowPlayingInfo
import com.vayunmathur.auto.platform.PhoneContactItem
import com.vayunmathur.auto.platform.PhoneDirectorySnapshot
import com.vayunmathur.auto.platform.RecentCallItem
import com.vayunmathur.auto.platform.VideoInfo
import com.vayunmathur.auto.protocol.AudioGain
import com.vayunmathur.auto.protocol.AudioSinkRole
import com.vayunmathur.auto.protocol.TransportKind
import com.vayunmathur.auto.protocol.UsbSessionState
import com.vayunmathur.auto.protocol.VideoFocus
import com.vayunmathur.auto.protocol.WirelessSessionState
import com.vayunmathur.auto.protocol.gal.AudioFocusState
import com.vayunmathur.library.carhost.CarTemplateView
import com.vayunmathur.library.carhost.HostTemplate
import com.vayunmathur.library.carhost.HostUiRow
import com.vayunmathur.library.carhost.HostUiSection
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.Surface

/** Phone-shaped, roughly 1080x2340 at xxhdpi — comfortably above the F-Droid minimum. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/** Widescreen landscape head-unit display (`1024x600`, vertical Coolwalk rail). */
private const val CAR_WIDE = "spec:width=1024dp,height=600dp,dpi=160"

/** Standard compact head-unit display (`800x480`, horizontal bottom Coolwalk rail). */
private const val CAR_COMPACT = "spec:width=800dp,height=480dp,dpi=160"

private const val FIXED_MESSAGE_TIME_MS = 1_768_651_200_000L

/**
 * Store-listing images for `:auto`, rendered from Compose previews instead of an
 * instrumented test on a device (projection needs a car or the Desktop Head Unit
 * loopback and cannot run here).
 */
class MetadataPreviews {
    private val session =
        SessionSnapshot(
            video = VideoInfo(width = 1280, height = 720, frameRate = 60, configIndex = 0),
            focusMode = "VIDEO_FOCUS_PROJECTED",
            videoFocus = VideoFocus.PROJECTED,
            audioFocus = AudioFocusState.AUDIO_FOCUS_STATE_GAIN,
            inputAllowed = true,
            framesSent = 12_480L,
            acksSeen = 12_475L,
            ackMismatches = 0L,
            encodedFps = 59.8,
            ackFps = 59.7,
            lastAckAt = null,
            lastAckSeq = 214L,
            avgEncodeLatencyUs = 8_400L,
            encoderDrains = 312L,
            surfaceValid = true,
            credentialDaysLeft = 320L,
            sessionStartedAt = null,
            nowPlaying =
                NowPlayingInfo(
                    title = "Midnight Drive",
                    artist = "Night Signals",
                    playing = true,
                    positionMs = 95_000L,
                    durationMs = 214_000L,
                    hasPrevious = true,
                    hasNext = true,
                ),
            threadsPosted = 3L,
            messagesPosted = 11L,
            repliesReceived = 2L,
            sinkStatus =
                mapOf(
                    AudioSinkRole.SYSTEM to
                        AudioSinkStatus(
                            role = AudioSinkRole.SYSTEM,
                            state = AudioSinkState.STARTED,
                            gain = AudioGain.FULL,
                        ),
                    AudioSinkRole.MEDIA to
                        AudioSinkStatus(
                            role = AudioSinkRole.MEDIA,
                            state = AudioSinkState.STARTED,
                            gain = AudioGain.DUCKED,
                        ),
                ),
            audioBytesSent = 4_194_304L,
            micTurns = 5L,
            micAcks = 5L,
            ttsSpoken = 3L,
            touchesInjected = 42L,
            keysInjected = 7L,
            scrollsInjected = 12L,
            inputDropped = 0L,
            musicBytesCaptured = 2_097_152L,
        )

    private val mapsApp =
        DiscoveredApp(
            component =
                ComponentName(
                    "com.vayunmathur.maps",
                    "com.vayunmathur.maps.service.car.MapsCarAppService",
                ),
            label = "Maps",
            icon = null,
            categories = setOf(CarAppService.CATEGORY_NAVIGATION_APP),
        )

    private val musicApp =
        DiscoveredApp(
            component =
                ComponentName(
                    "com.vayunmathur.music",
                    "com.vayunmathur.music.service.car.MusicCarAppService",
                ),
            label = "Music",
            icon = null,
            categories = setOf("androidx.car.app.category.MEDIA"),
        )

    private val communicateApp =
        DiscoveredApp(
            component =
                ComponentName(
                    "com.vayunmathur.communicate",
                    "com.vayunmathur.communicate.service.car.CommunicateCarAppService",
                ),
            label = "Communicate",
            icon = null,
            categories = setOf(CarAppService.CATEGORY_MESSAGING_APP),
        )

    private val weatherApp =
        DiscoveredApp(
            component =
                ComponentName(
                    "com.vayunmathur.weather",
                    "com.vayunmathur.weather.service.car.WeatherCarAppService",
                ),
            label = "Weather",
            icon = null,
            categories = setOf(CarAppService.CATEGORY_WEATHER_APP),
        )

    private val pinnedRows =
        listOf(
            PinnedAppRow(app = mapsApp, rank = 0),
            PinnedAppRow(app = musicApp, rank = 1),
            PinnedAppRow(app = communicateApp, rank = null),
        )

    private val previewMessages =
        listOf(
            CarMirroredMessage(
                id = "m-1b",
                threadId = "t-1",
                sender = "Alex",
                body = "Grabbed a table by the window — see you in 5!",
                timestampMs = FIXED_MESSAGE_TIME_MS - 15_000L,
                canReply = true,
                canMarkRead = true,
                packageName = "com.whatsapp",
                appLabel = "WhatsApp",
            ),
            CarMirroredMessage(
                id = "m-1a",
                threadId = "t-1",
                sender = "Alex",
                body = "Almost at the coffee shop!",
                timestampMs = FIXED_MESSAGE_TIME_MS - 180_000L,
                canReply = true,
                canMarkRead = true,
                packageName = "com.whatsapp",
                appLabel = "WhatsApp",
            ),
            CarMirroredMessage(
                id = "m-2",
                threadId = "t-2",
                sender = "Sam",
                body = "Grabbed a parking spot near the entrance.",
                timestampMs = FIXED_MESSAGE_TIME_MS - 300_000L,
                canReply = false,
                canMarkRead = true,
                packageName = "org.thoughtcrime.securesms",
                appLabel = "Signal",
            ),
        )

    private val phoneApp =
        DiscoveredApp(
            component = ComponentName("com.vayunmathur.auto", "com.vayunmathur.auto.BuiltInPhone"),
            label = "Phone",
            icon = null,
            categories = setOf(CarAppService.CATEGORY_CALLING_APP),
            kind = CarAppKind.BUILT_IN_PHONE,
        )

    private val mediaBrowserApp =
        DiscoveredApp(
            component = ComponentName("com.spotify.music", "com.spotify.music.MediaBrowserService"),
            label = "Spotify",
            icon = null,
            categories = setOf("androidx.car.app.category.MEDIA"),
            kind = CarAppKind.MEDIA_BROWSER,
        )

    @PreviewTest
    @Preview(name = "1-home-status", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview1Status() {
        DynamicTheme(darkTheme = true) {
            AutoScreen(
                state =
                    AutoConnectionState.Projecting(
                        carName = "Demo Head Unit",
                        videoFocus = VideoFocus.PROJECTED,
                    ),
                session = session,
                onPairing = {},
                onPinnedApps = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "2-pairing", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview2Pairing() {
        DynamicTheme(darkTheme = true) {
            PairingScreen(
                usbState = UsbSessionState.CONNECTED,
                usbLabel = "Demo Head Unit",
                wirelessState = WirelessSessionState.CONNECTED,
                roleHeld = true,
                selected = TransportKind.USB,
                onNavigateBack = {},
                onUsbRetry = {},
                onWirelessSearch = {},
                onWirelessCancel = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "3-pinned-apps", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview3PinnedApps() {
        DynamicTheme(darkTheme = true) {
            PinnedAppsScreen(
                onNavigateBack = {},
                rows = pinnedRows,
                onToggle = {},
                onMoveUp = {},
                onMoveDown = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "4-launcher-home", device = CAR_WIDE, group = "phone", showSystemUi = false)
    @Composable
    fun Preview4LauncherHome() {
        CarTheme(darkTheme = true) {
            val palette = LocalCarPalette.current
            Row(Modifier.fillMaxSize().background(palette.backdrop)) {
                LauncherBottomBar(
                    state =
                        CarRailState(
                            pinned = listOf(mapsApp, musicApp, communicateApp, weatherApp),
                            selectedId = null,
                            inAppLauncher = false,
                            vertical = true,
                            unreadMessageCount = previewMessages.size,
                        ),
                    callbacks = CarRailCallbacks(),
                    modifier = Modifier.width(CarVerticalRailWidth).fillMaxHeight(),
                )
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .padding(top = CarGutterPadding, end = CarGutterPadding, bottom = CarGutterPadding),
                ) {
                    CarDashboard(
                        state =
                            CarDashboardState(
                                navApp = mapsApp,
                                navTemplate =
                                    HostTemplate.Navigation(
                                        navigating = true,
                                        cue = "Turn right onto Market St",
                                        road = "Market St",
                                        distanceText = "250 m",
                                        etaText = "12 min",
                                        lanesText = "↑  →",
                                    ),
                                mediaApp = musicApp,
                                nowPlaying = session.nowPlaying?.copy(appLabel = "TIDAL"),
                                messages = previewMessages,
                                nowMillis = FIXED_MESSAGE_TIME_MS,
                            ),
                        callbacks = noopDashboardCallbacks(),
                        mapContent = { mod ->
                            Box(mod.background(Color(0xFF1A242D)))
                        },
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "5-app", device = CAR_COMPACT, group = "phone", showSystemUi = false)
    @Composable
    fun Preview5App() {
        CarTheme(darkTheme = true) {
            val palette = LocalCarPalette.current
            Column(Modifier.fillMaxSize().background(palette.backdrop)) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    androidx.compose.runtime.CompositionLocalProvider(
                        LocalCarCardShape provides androidx.compose.ui.graphics.RectangleShape,
                    ) {
                        Surface(
                            modifier = Modifier.fillMaxSize(),
                            shape = LocalCarCardShape.current,
                            color = palette.cardSurface,
                        ) {
                            CarTemplateView(
                                HostTemplate.TemplateList(
                                    title = "Music",
                                    header =
                                        com.vayunmathur.library.carhost.HostUiHeader(
                                            title = "Music",
                                            startAction =
                                                com.vayunmathur.library.carhost.HostUiAction(
                                                    title = "Back",
                                                    isBack = true,
                                                    onClick = {},
                                                ),
                                        ),
                                    sections =
                                        listOf(
                                            HostUiSection(
                                                rows = listOf(HostUiRow("Shuffle all", onClick = {})),
                                                chips = true,
                                            ),
                                            HostUiSection(
                                                header = "Music",
                                                rows =
                                                    listOf(
                                                        HostUiRow("Playlists", browse = true, onClick = {}),
                                                        HostUiRow(
                                                            "Albums",
                                                            listOf("20 items"),
                                                            browse = true,
                                                            onClick = {},
                                                        ),
                                                        HostUiRow(
                                                            "Artists",
                                                            listOf("30 items"),
                                                            browse = true,
                                                            onClick = {},
                                                        ),
                                                    ),
                                            ),
                                        ),
                                ),
                            )
                        }
                    }
                }
                LauncherBottomBar(
                    state =
                        CarRailState(
                            pinned = listOf(mapsApp, musicApp, phoneApp, weatherApp),
                            selectedId = musicApp.id,
                            inAppLauncher = false,
                            showDashboardToggle = true,
                            hasAssistant = true,
                            vertical = false,
                        ),
                    callbacks = CarRailCallbacks(),
                    modifier = Modifier.fillMaxWidth().height(CarHorizontalRailHeight),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "6-loading", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview6Loading() {
        DynamicTheme(darkTheme = true) {
            AutoLoadingScreen()
        }
    }

    @PreviewTest
    @Preview(name = "7-app-launcher", device = CAR_COMPACT, group = "phone", showSystemUi = false)
    @Composable
    fun Preview7AppLauncher() {
        CarTheme(darkTheme = true) {
            val palette = LocalCarPalette.current
            Column(Modifier.fillMaxSize().background(palette.backdrop)) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    androidx.compose.runtime.CompositionLocalProvider(
                        LocalCarCardShape provides androidx.compose.ui.graphics.RectangleShape,
                    ) {
                        LauncherHomeGrid(
                            apps = listOf(mapsApp, musicApp, communicateApp, weatherApp, phoneApp, mediaBrowserApp),
                            onOpen = {},
                        )
                    }
                }
                LauncherBottomBar(
                    state =
                        CarRailState(
                            pinned = listOf(mapsApp, musicApp, phoneApp, weatherApp),
                            selectedId = null,
                            inAppLauncher = true,
                            showDashboardToggle = true,
                            hasAssistant = true,
                            vertical = false,
                        ),
                    callbacks = CarRailCallbacks(),
                    modifier = Modifier.fillMaxWidth().height(CarHorizontalRailHeight),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "8-notifications", device = CAR_WIDE, group = "phone", showSystemUi = false)
    @Composable
    fun Preview8Notifications() {
        CarTheme(darkTheme = true) {
            val palette = LocalCarPalette.current
            Row(Modifier.fillMaxSize().background(palette.backdrop)) {
                LauncherBottomBar(
                    state =
                        CarRailState(
                            pinned = listOf(mapsApp, musicApp, communicateApp, weatherApp),
                            selectedId = null,
                            inAppLauncher = false,
                            vertical = true,
                            unreadMessageCount = previewMessages.size,
                        ),
                    callbacks = CarRailCallbacks(),
                    modifier = Modifier.width(CarVerticalRailWidth).fillMaxHeight(),
                )
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .padding(top = CarGutterPadding, end = CarGutterPadding, bottom = CarGutterPadding),
                ) {
                    CarNotificationsScreen(
                        messages = previewMessages,
                        canOpenMessaging = true,
                        nowMillis = FIXED_MESSAGE_TIME_MS,
                        callbacks =
                            CarNotificationsCallbacks(
                                onClearAll = {},
                                onClose = {},
                                onReply = {},
                                onDismiss = {},
                            ),
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "9-phone", device = CAR_WIDE, group = "phone", showSystemUi = false)
    @Composable
    fun Preview9Phone() {
        CarTheme(darkTheme = true) {
            val palette = LocalCarPalette.current
            Row(Modifier.fillMaxSize().background(palette.backdrop)) {
                LauncherBottomBar(
                    state =
                        CarRailState(
                            pinned = listOf(mapsApp, mediaBrowserApp, phoneApp, communicateApp),
                            selectedId = CarAppDiscovery.BUILT_IN_PHONE_ID,
                            inAppLauncher = false,
                            vertical = true,
                        ),
                    callbacks = CarRailCallbacks(),
                    modifier = Modifier.width(CarVerticalRailWidth).fillMaxHeight(),
                )
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .padding(top = CarGutterPadding, end = CarGutterPadding, bottom = CarGutterPadding),
                ) {
                    CarPhoneScreen(
                        directory =
                            PhoneDirectorySnapshot(
                                recents =
                                    listOf(
                                        RecentCallItem(
                                            id = "r1",
                                            name = "Alex Morgan",
                                            number = "+1 555-0101",
                                            timestampMs = FIXED_MESSAGE_TIME_MS,
                                            direction = CallDirection.INCOMING,
                                        ),
                                        RecentCallItem(
                                            id = "r2",
                                            name = "Sam Rivera",
                                            number = "+1 555-0102",
                                            timestampMs = FIXED_MESSAGE_TIME_MS - 900_000L,
                                            direction = CallDirection.OUTGOING,
                                        ),
                                        RecentCallItem(
                                            id = "r3",
                                            name = null,
                                            number = "+1 555-0199",
                                            timestampMs = FIXED_MESSAGE_TIME_MS - 3_600_000L,
                                            direction = CallDirection.MISSED,
                                        ),
                                    ),
                                contacts =
                                    listOf(
                                        PhoneContactItem("c1", "Alex Morgan", "+1 555-0101", starred = true),
                                        PhoneContactItem("c2", "Sam Rivera", "+1 555-0102", starred = true),
                                        PhoneContactItem("c3", "Jordan Lee", "+1 555-0104", starred = true),
                                        PhoneContactItem("c4", "Taylor Chen", "+1 555-0108", starred = true),
                                    ),
                                hasCallLogPermission = true,
                                hasContactsPermission = true,
                                hasCallPermission = true,
                            ),
                        onPlaceCall = {},
                        initialTab = CarPhoneTab.FAVORITES,
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "10-media-app", device = CAR_WIDE, group = "phone", showSystemUi = false)
    @Composable
    fun Preview10MediaApp() {
        CarTheme(darkTheme = true) {
            val palette = LocalCarPalette.current
            Row(Modifier.fillMaxSize().background(palette.backdrop)) {
                LauncherBottomBar(
                    state =
                        CarRailState(
                            pinned = listOf(mapsApp, mediaBrowserApp, phoneApp, communicateApp),
                            selectedId = mediaBrowserApp.id,
                            inAppLauncher = false,
                            vertical = true,
                        ),
                    callbacks = CarRailCallbacks(),
                    modifier = Modifier.width(CarVerticalRailWidth).fillMaxHeight(),
                )
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .padding(top = CarGutterPadding, end = CarGutterPadding, bottom = CarGutterPadding),
                ) {
                    CarMediaAppScreen(
                        browserState =
                            CarMediaBrowserState(
                                appId = mediaBrowserApp.id,
                                packageName = mediaBrowserApp.component.packageName,
                                appLabel = "TIDAL",
                                connected = true,
                                tabs =
                                    listOf(
                                        CarMediaItem("tab-home", "For You", browsable = true),
                                        CarMediaItem("tab-library", "Your Library", browsable = true),
                                        CarMediaItem("tab-explore", "Explore", browsable = true),
                                    ),
                                activeTabId = "tab-home",
                                items =
                                    listOf(
                                        CarMediaItem(
                                            "a1",
                                            "Night Drive",
                                            "Synthwave Mix",
                                            browsable = true,
                                            groupTitle = "Made for you",
                                            preferGrid = true,
                                            isExplicit = true,
                                        ),
                                        CarMediaItem(
                                            "a2",
                                            "Coastal Roads",
                                            "Sunset Echo",
                                            browsable = true,
                                            groupTitle = "Made for you",
                                            preferGrid = true,
                                            isDownloaded = true,
                                        ),
                                        CarMediaItem(
                                            "a3",
                                            "Deep Focus",
                                            "Ambient",
                                            browsable = true,
                                            groupTitle = "Made for you",
                                            preferGrid = true,
                                        ),
                                        CarMediaItem(
                                            "a4",
                                            "City Lights",
                                            "Midnight Club",
                                            playable = true,
                                            groupTitle = "Made for you",
                                            preferGrid = true,
                                        ),
                                        CarMediaItem(
                                            "t1",
                                            "Midnight Drive",
                                            "Night Signals",
                                            playable = true,
                                            groupTitle = "Recently played",
                                            preferGrid = false,
                                            isExplicit = true,
                                        ),
                                    ),
                            ),
                        nowPlaying = session.nowPlaying?.copy(appLabel = "TIDAL", albumTitle = "After Hours"),
                        callbacks = CarMediaAppCallbacks(),
                    )
                }
            }
        }
    }

    private fun noopDashboardCallbacks() =
        CarDashboardCallbacks(
            onOpenNav = {},
            onOpenMedia = {},
            onOpenInCall = {},
            onOpenNotifications = {},
            onDismissMessage = {},
            onPlayPause = {},
            onPrevious = {},
            onNext = {},
            onAnswerCall = {},
            onEndCall = {},
            onMuteToggle = {},
            onHoldToggle = {},
        )
}
