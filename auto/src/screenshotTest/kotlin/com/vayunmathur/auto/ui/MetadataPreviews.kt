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
import com.vayunmathur.auto.platform.CarMirroredMessage
import com.vayunmathur.auto.platform.DiscoveredApp
import com.vayunmathur.auto.platform.NowPlayingInfo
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
                id = "m-1",
                threadId = "t-1",
                sender = "Alex",
                body = "See you at the coffee shop in 10 minutes!",
                timestampMs = FIXED_MESSAGE_TIME_MS,
                canReply = true,
            ),
            CarMirroredMessage(
                id = "m-2",
                threadId = "t-2",
                sender = "Sam",
                body = "Grabbed a parking spot near the entrance.",
                timestampMs = FIXED_MESSAGE_TIME_MS - 300_000L,
                canReply = false,
            ),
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
                                nowPlaying = session.nowPlaying,
                                messages = previewMessages,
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
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(start = CarGutterPadding, top = CarGutterPadding, end = CarGutterPadding),
                ) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        shape = CarCardShape,
                        color = palette.cardSurface,
                    ) {
                        CarTemplateView(
                            HostTemplate.TemplateList(
                                title = "Maps",
                                sections =
                                    listOf(
                                        HostUiSection(
                                            rows =
                                                listOf(
                                                    HostUiRow("Home", listOf("123 Demo Street")),
                                                    HostUiRow("Work", listOf("456 Demo Avenue")),
                                                    HostUiRow("Recent places", listOf("Ferry Building")),
                                                ),
                                        ),
                                    ),
                            ),
                        )
                    }
                }
                LauncherBottomBar(
                    state =
                        CarRailState(
                            pinned = listOf(mapsApp, musicApp, communicateApp),
                            selectedId = mapsApp.id,
                            inAppLauncher = false,
                            vertical = false,
                            ongoingWidget = session.nowPlaying?.let { CarRailWidgetModel.Media(it) },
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
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(start = CarGutterPadding, top = CarGutterPadding, end = CarGutterPadding),
                ) {
                    LauncherHomeGrid(
                        apps = listOf(mapsApp, musicApp, communicateApp, weatherApp),
                        onOpen = {},
                    )
                }
                LauncherBottomBar(
                    state =
                        CarRailState(
                            pinned = listOf(mapsApp, musicApp, communicateApp, weatherApp),
                            selectedId = null,
                            inAppLauncher = true,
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
