package com.vayunmathur.auto.ui

import android.content.ComponentName
import androidx.car.app.CarAppService
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.auto.R
import com.vayunmathur.auto.data.PinnedAppsPrefs
import com.vayunmathur.auto.platform.ActiveCallInfo
import com.vayunmathur.auto.platform.AudioSinkState
import com.vayunmathur.auto.platform.AudioSinkStatus
import com.vayunmathur.auto.platform.AutoConnectionState
import com.vayunmathur.auto.platform.CallDirection
import com.vayunmathur.auto.platform.CarMediaActionIcon
import com.vayunmathur.auto.platform.CarMediaBrowserState
import com.vayunmathur.auto.platform.CarMediaCustomAction
import com.vayunmathur.auto.platform.CarMediaQueueItem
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
import com.vayunmathur.library.carhost.HostTemplate
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val CAR = "spec:width=1024dp,height=600dp,dpi=160"
private const val CAR_COMPACT = "spec:width=800dp,height=480dp,dpi=160"
private const val FIXED_NOW_MS = 1_768_651_200_000L

/**
 * Non-store screenshot previews (`group = "translate"`) providing red-box
 * context on `git.maproj.org/translate` for every UI string state in `:auto`.
 */
class TranslatePreviews {
    private val baseSession =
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
            micAcks = 140L,
            ttsSpoken = 3L,
            touchesInjected = 42L,
            keysInjected = 7L,
            scrollsInjected = 12L,
            inputDropped = 3L,
            musicBytesCaptured = 2_097_152L,
        )

    @PreviewTest
    @Preview(name = "90-disconnected", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90Disconnected() {
        DynamicTheme(darkTheme = true) {
            AutoScreen(
                state = AutoConnectionState.Disconnected,
                session =
                    baseSession.copy(
                        video = null,
                        focusMode = null,
                        videoFocus = VideoFocus.NONE,
                        audioFocus = AudioFocusState.AUDIO_FOCUS_STATE_INVALID,
                        inputAllowed = false,
                        ackMismatches = 2L,
                        lastAckSeq = null,
                        avgEncodeLatencyUs = null,
                        surfaceValid = false,
                    ),
                onPairing = {},
                onPinnedApps = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-connecting", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91Connecting() {
        DynamicTheme(darkTheme = true) {
            AutoScreen(
                state = AutoConnectionState.Connecting,
                session =
                    baseSession.copy(
                        videoFocus = VideoFocus.NATIVE,
                        audioFocus = AudioFocusState.AUDIO_FOCUS_STATE_GAIN_TRANSIENT,
                    ),
                onPairing = {},
                onPinnedApps = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-rejected", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92Rejected() {
        DynamicTheme(darkTheme = true) {
            AutoScreen(
                state = AutoConnectionState.Rejected,
                session =
                    baseSession.copy(
                        audioFocus = AudioFocusState.AUDIO_FOCUS_STATE_GAIN_MEDIA_ONLY,
                    ),
                onPairing = {},
                onPinnedApps = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-session-surface-valid", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93SessionSurfaceValid() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.app_name)) { padding ->
                Column(Modifier.padding(padding).padding(16.dp)) {
                    SessionCard(
                        session =
                            baseSession.copy(
                                audioFocus = AudioFocusState.AUDIO_FOCUS_STATE_GAIN_TRANSIENT_GUIDANCE_ONLY,
                                lastAckAt = FIXED_NOW_MS - 400L,
                                surfaceValid = true,
                                sessionStartedAt = FIXED_NOW_MS - 125_000L,
                            ),
                        nowMillis = FIXED_NOW_MS,
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "94-session-audio-loss", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94SessionAudioLoss() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.app_name)) { padding ->
                Column(Modifier.padding(padding).padding(16.dp)) {
                    SessionCard(
                        session =
                            baseSession.copy(
                                audioFocus = AudioFocusState.AUDIO_FOCUS_STATE_LOSS,
                                surfaceValid = false,
                            ),
                        nowMillis = FIXED_NOW_MS,
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "95-session-loss-transient", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95SessionLossTransient() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.app_name)) { padding ->
                Column(Modifier.padding(padding).padding(16.dp)) {
                    SessionCard(
                        session =
                            baseSession.copy(
                                audioFocus = AudioFocusState.AUDIO_FOCUS_STATE_LOSS_TRANSIENT,
                            ),
                        nowMillis = FIXED_NOW_MS,
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "96-session-loss-duck", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96SessionLossDuck() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.app_name)) { padding ->
                Column(Modifier.padding(padding).padding(16.dp)) {
                    SessionCard(
                        session =
                            baseSession.copy(
                                audioFocus = AudioFocusState.AUDIO_FOCUS_STATE_LOSS_TRANSIENT_CAN_DUCK,
                            ),
                        nowMillis = FIXED_NOW_MS,
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "97-session-media-input", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97SessionMediaInput() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.app_name)) { padding ->
                Column(
                    modifier = Modifier.padding(padding).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Card(Modifier.fillMaxWidth()) {
                        Column {
                            NowPlayingRow(nowPlaying = null)
                            NowPlayingRow(nowPlaying = baseSession.nowPlaying)
                            MessagingRow(threads = 3L, messages = 11L, replies = 2L)
                            InputRow(touches = 42L, keys = 7L, scrolls = 12L, dropped = 3L)
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "98-session-audio", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98SessionAudio() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.app_name)) { padding ->
                Column(
                    modifier = Modifier.padding(padding).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Card(Modifier.fillMaxWidth()) {
                        Column {
                            AudioRow(
                                sinkStatus =
                                    mapOf(
                                        AudioSinkRole.SYSTEM to
                                            AudioSinkStatus(
                                                role = AudioSinkRole.SYSTEM,
                                                state = AudioSinkState.STARTED,
                                                gain = AudioGain.FULL,
                                            ),
                                    ),
                                bytesSent = 4_194_304L,
                                musicCaptured = 2_097_152L,
                                micTurns = 5L,
                                micAcks = 140L,
                                ttsSpoken = 3L,
                            )
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "99-session-credentials", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99SessionCredentials() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.app_name)) { padding ->
                Column(
                    modifier = Modifier.padding(padding).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Card(Modifier.fillMaxWidth()) {
                        Column {
                            CredentialRow(daysLeft = null)
                            CredentialRow(daysLeft = 120L)
                            CredentialRow(daysLeft = 45L)
                            CredentialRow(daysLeft = 12L)
                            CredentialRow(daysLeft = 3L)
                            CredentialRow(daysLeft = -1L)
                        }
                    }
                    Card(Modifier.fillMaxWidth()) {
                        Column {
                            AudioRow(
                                sinkStatus =
                                    mapOf(
                                        AudioSinkRole.SYSTEM to
                                            AudioSinkStatus(
                                                role = AudioSinkRole.SYSTEM,
                                                state = AudioSinkState.IDLE,
                                                gain = AudioGain.FULL,
                                            ),
                                        AudioSinkRole.MEDIA to
                                            AudioSinkStatus(
                                                role = AudioSinkRole.MEDIA,
                                                state = AudioSinkState.UNSUPPORTED,
                                                gain = AudioGain.MUTED,
                                            ),
                                    ),
                                bytesSent = 0L,
                                musicCaptured = 0L,
                                micTurns = 1L,
                                micAcks = 10L,
                                ttsSpoken = 0L,
                            )
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "99a-session-tokens", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99aSessionTokens() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.app_name)) { padding ->
                Column(Modifier.padding(padding).padding(16.dp)) {
                    Card(Modifier.fillMaxWidth()) {
                        Column {
                            TokenRow(
                                stringResource(R.string.session_now_playing),
                                stringResource(R.string.session_now_playing_playing),
                            )
                            TokenRow(
                                stringResource(R.string.session_now_playing),
                                stringResource(R.string.session_now_playing_paused),
                            )
                            TokenRow(
                                stringResource(R.string.session_now_playing),
                                stringResource(R.string.session_now_playing_unknown),
                            )
                            TokenRow(
                                stringResource(R.string.session_now_playing),
                                stringResource(R.string.session_now_playing_unknown_artist),
                            )
                            TokenRow(
                                stringResource(R.string.session_audio_sys),
                                stringResource(R.string.session_audio_gain_full),
                            )
                            TokenRow(
                                stringResource(R.string.session_audio_media),
                                stringResource(R.string.session_audio_gain_ducked),
                            )
                            TokenRow(
                                stringResource(R.string.session_audio_media),
                                stringResource(R.string.session_audio_gain_muted),
                            )
                            TokenRow(
                                stringResource(R.string.session_ack_age),
                                stringResource(R.string.session_ack_age_secs, 0.4),
                            )
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "99b-session-ack-whole", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99bSessionAckWhole() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.app_name)) { padding ->
                Column(Modifier.padding(padding).padding(16.dp)) {
                    Card(Modifier.fillMaxWidth()) {
                        TokenRow(
                            stringResource(R.string.session_ack_age),
                            stringResource(R.string.session_ack_age_secs_whole, 12),
                        )
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "99c-pairing-idle", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99cPairingIdle() {
        DynamicTheme(darkTheme = true) {
            PairingScreen(
                usbState = UsbSessionState.DETACHED,
                usbLabel = null,
                wirelessState = WirelessSessionState.IDLE,
                roleHeld = false,
                selected = null,
                onNavigateBack = {},
                onUsbRetry = {},
                onWirelessSearch = {},
                onWirelessCancel = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99d-pairing-searching", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99dPairingSearching() {
        DynamicTheme(darkTheme = true) {
            PairingScreen(
                usbState = UsbSessionState.AWAITING_PERMISSION,
                usbLabel = "Pioneer",
                wirelessState = WirelessSessionState.NEGOTIATING_WIFI,
                roleHeld = true,
                selected = TransportKind.TCP_LOOPBACK,
                onNavigateBack = {},
                onUsbRetry = {},
                onWirelessSearch = {},
                onWirelessCancel = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99e-pairing-denied", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99ePairingDenied() {
        DynamicTheme(darkTheme = true) {
            PairingScreen(
                usbState = UsbSessionState.PERMISSION_DENIED,
                usbLabel = null,
                wirelessState = WirelessSessionState.WIFI_READY,
                roleHeld = false,
                selected = TransportKind.WIRELESS,
                onNavigateBack = {},
                onUsbRetry = {},
                onWirelessSearch = {},
                onWirelessCancel = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99f-pairing-lost", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99fPairingLost() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                PairingScreen(
                    usbState = UsbSessionState.DISCONNECTED,
                    usbLabel = null,
                    wirelessState = WirelessSessionState.DISCONNECTED,
                    roleHeld = false,
                    selected = null,
                    onNavigateBack = {},
                    onUsbRetry = {},
                    onWirelessSearch = {},
                    onWirelessCancel = {},
                )
                PreviewSnackbar(
                    message = stringResource(R.string.pairing_wireless_permission_denied),
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "99g-music-mic-cards", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99gMusicAndMicCards() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.app_name),
                snackbarHost = { PreviewSnackbar(stringResource(R.string.music_capture_denied)) },
            ) { padding ->
                Column(
                    modifier = Modifier.padding(padding).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    MusicCaptureCard(
                        consented = true,
                        granted = true,
                        onConsentedChange = {},
                        onRequestGrant = {},
                    )
                    MusicCaptureCard(
                        consented = false,
                        granted = false,
                        onConsentedChange = {},
                        onRequestGrant = {},
                    )
                    MicPermissionCard(
                        granted = true,
                        onRequestPermission = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "99h-messaging-mic-cards", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99hMessagingAndMicCards() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.app_name),
                snackbarHost = { PreviewSnackbar(stringResource(R.string.messaging_settings_unavailable)) },
            ) { padding ->
                Column(
                    modifier = Modifier.padding(padding).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    MessagingConsentCard(
                        consented = true,
                        listenerGranted = true,
                        onConsentedChange = {},
                        onOpenSettings = {},
                    )
                    MessagingConsentCard(
                        consented = false,
                        listenerGranted = false,
                        onConsentedChange = {},
                        onOpenSettings = {},
                    )
                    MicPermissionCard(
                        granted = false,
                        onRequestPermission = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "99i-pinned-apps-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99iPinnedAppsEmpty() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                PinnedAppsScreen(
                    onNavigateBack = {},
                    rows = emptyList(),
                    onToggle = {},
                    onMoveUp = {},
                    onMoveDown = {},
                )
                PreviewSnackbar(
                    message =
                        pluralStringResource(
                            R.plurals.pinned_apps_full,
                            PinnedAppsPrefs.MAX_PINNED,
                            PinnedAppsPrefs.MAX_PINNED,
                        ),
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "99j-car-launcher-empty", device = CAR, group = "translate", showSystemUi = false)
    @Composable
    fun Preview99jCarLauncherEmpty() {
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
                        apps = emptyList(),
                        onOpen = {},
                    )
                }
                LauncherBottomBar(
                    pinned = emptyList(),
                    selectedId = null,
                    onHome = {},
                    onPin = {},
                    modifier = Modifier.fillMaxWidth().height(CarHorizontalRailHeight),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "80-in-call", device = CAR_COMPACT, group = "translate", showSystemUi = false)
    @Composable
    fun Preview80InCallActive() {
        CarTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize().background(LocalCarPalette.current.backdrop).padding(CarGutterPadding)) {
                CarInCallScreen(
                    call =
                        ActiveCallInfo(
                            telecomState = 4,
                            number = "+1 555-0101",
                            callerName = "Alex Morgan",
                            acceptedMs = FIXED_NOW_MS - 125_000L,
                            held = false,
                            muted = false,
                        ),
                    callbacks =
                        CarInCallCallbacks(
                            onBack = {},
                            onAnswer = {},
                            onEnd = {},
                            onMuteToggle = {},
                            onHoldToggle = {},
                        ),
                    nowMillis = FIXED_NOW_MS,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "80a-in-call-keypad", device = CAR_COMPACT, group = "translate", showSystemUi = false)
    @Composable
    fun Preview80aInCallKeypad() {
        CarTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize().background(LocalCarPalette.current.backdrop).padding(CarGutterPadding)) {
                CarInCallScreen(
                    call =
                        ActiveCallInfo(
                            telecomState = 4,
                            number = "+1 555-0101",
                            callerName = "Alex Morgan",
                            acceptedMs = FIXED_NOW_MS - 125_000L,
                        ),
                    callbacks =
                        CarInCallCallbacks(
                            onBack = {},
                            onAnswer = {},
                            onEnd = {},
                            onMuteToggle = {},
                            onHoldToggle = {},
                        ),
                    nowMillis = FIXED_NOW_MS,
                    initialKeypadOpen = true,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "81-in-call-held", device = CAR_COMPACT, group = "translate", showSystemUi = false)
    @Composable
    fun Preview81InCallHeldMuted() {
        CarTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize().background(LocalCarPalette.current.backdrop).padding(CarGutterPadding)) {
                CarInCallScreen(
                    call =
                        ActiveCallInfo(
                            telecomState = 3,
                            number = null,
                            acceptedMs = FIXED_NOW_MS - 60_000L,
                            held = true,
                            muted = true,
                        ),
                    callbacks =
                        CarInCallCallbacks(
                            onBack = {},
                            onAnswer = {},
                            onEnd = {},
                            onMuteToggle = {},
                            onHoldToggle = {},
                        ),
                    nowMillis = FIXED_NOW_MS,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "82-in-call-incoming", device = CAR_COMPACT, group = "translate", showSystemUi = false)
    @Composable
    fun Preview82InCallIncoming() {
        CarTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize().background(LocalCarPalette.current.backdrop).padding(CarGutterPadding)) {
                CarInCallScreen(
                    call =
                        ActiveCallInfo(
                            telecomState = 2,
                            number = "+1 555-0199",
                            acceptedMs = 0L,
                        ),
                    callbacks =
                        CarInCallCallbacks(
                            onBack = {},
                            onAnswer = {},
                            onEnd = {},
                            onMuteToggle = {},
                            onHoldToggle = {},
                        ),
                    nowMillis = FIXED_NOW_MS,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "83-dashboard-day-call", device = CAR_COMPACT, group = "translate", showSystemUi = false)
    @Composable
    fun Preview83DashboardDayWithCall() {
        val maps =
            DiscoveredApp(
                component = ComponentName("com.vayunmathur.maps", "com.vayunmathur.maps.MapsCarAppService"),
                label = "Maps",
                icon = null,
                categories = setOf(CarAppService.CATEGORY_NAVIGATION_APP),
            )
        val music =
            DiscoveredApp(
                component = ComponentName("com.vayunmathur.music", "com.vayunmathur.music.MusicCarAppService"),
                label = "Music",
                icon = null,
                categories = setOf("androidx.car.app.category.MEDIA"),
            )
        CarTheme(darkTheme = false) {
            Box(Modifier.fillMaxSize().background(LocalCarPalette.current.backdrop).padding(CarGutterPadding)) {
                CarDashboard(
                    state =
                        CarDashboardState(
                            navApp = maps,
                            navTemplate =
                                HostTemplate.Navigation(
                                    navigating = true,
                                    cue = null,
                                    road = null,
                                    distanceText = "300 m",
                                ),
                            mediaApp = music,
                            nowPlaying =
                                NowPlayingInfo(
                                    title = "Morning Commute",
                                    artist = "City Radio",
                                    playing = false,
                                    positionMs = 30_000L,
                                    durationMs = 180_000L,
                                    hasPrevious = true,
                                    hasNext = true,
                                ),
                            activeCall =
                                ActiveCallInfo(
                                    telecomState = 4,
                                    number = null,
                                    acceptedMs = FIXED_NOW_MS - 42_000L,
                                ),
                            nowMillis = FIXED_NOW_MS,
                        ),
                    callbacks =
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
                        ),
                    mapContent = { mod -> Box(mod.background(Color(0xFFDDE6EE))) },
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "84-dashboard-fallback", device = CAR_COMPACT, group = "translate", showSystemUi = false)
    @Composable
    fun Preview84DashboardFallback() {
        val music =
            DiscoveredApp(
                component = ComponentName("com.vayunmathur.music", "com.vayunmathur.music.MusicCarAppService"),
                label = "Music",
                icon = null,
                categories = setOf("androidx.car.app.category.MEDIA"),
            )
        CarTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize().background(LocalCarPalette.current.backdrop).padding(CarGutterPadding)) {
                CarDashboard(
                    state =
                        CarDashboardState(
                            navApp = null,
                            mediaApp = music,
                            nowPlaying = null,
                        ),
                    callbacks =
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
                        ),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "85-notifications-empty", device = CAR_COMPACT, group = "translate", showSystemUi = false)
    @Composable
    fun Preview85NotificationsEmpty() {
        CarTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize().background(LocalCarPalette.current.backdrop).padding(CarGutterPadding)) {
                CarNotificationsScreen(
                    messages = emptyList(),
                    canOpenMessaging = false,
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

    @PreviewTest
    @Preview(name = "85a-notifications-reading", device = CAR, group = "translate", showSystemUi = false)
    @Composable
    fun Preview85aNotificationsReading() {
        CarTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize().background(LocalCarPalette.current.backdrop).padding(CarGutterPadding)) {
                CarNotificationsScreen(
                    messages =
                        listOf(
                            CarMirroredMessage(
                                id = "m-r1",
                                threadId = "t-r1",
                                sender = "Taylor Chen",
                                body = "Flight landed early, waiting by pickup zone B.",
                                timestampMs = FIXED_NOW_MS - 7_200_000L,
                                canReply = true,
                                canMarkRead = true,
                                packageName = "org.thoughtcrime.securesms",
                                appLabel = "Signal",
                            ),
                        ),
                    canOpenMessaging = true,
                    speakingMessageId = "m-r1",
                    nowMillis = FIXED_NOW_MS,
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

    @PreviewTest
    @Preview(name = "86-phone-contacts", device = CAR_COMPACT, group = "translate", showSystemUi = false)
    @Composable
    fun Preview86PhoneContacts() {
        CarTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize().background(LocalCarPalette.current.backdrop).padding(CarGutterPadding)) {
                CarPhoneScreen(
                    directory =
                        PhoneDirectorySnapshot(
                            recents =
                                listOf(
                                    RecentCallItem("r1", "Alex", "+1 555-0101", FIXED_NOW_MS, CallDirection.INCOMING),
                                ),
                            contacts =
                                listOf(
                                    PhoneContactItem("c1", "Alex Morgan", "+1 555-0101", starred = true),
                                    PhoneContactItem("c2", "Jordan Lee", "+1 555-0104", starred = false),
                                ),
                            hasCallLogPermission = true,
                            hasContactsPermission = true,
                            hasCallPermission = true,
                        ),
                    onPlaceCall = {},
                    initialTab = CarPhoneTab.CONTACTS,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "87-phone-dialpad", device = CAR_COMPACT, group = "translate", showSystemUi = false)
    @Composable
    fun Preview87PhoneDialpad() {
        CarTheme(darkTheme = false) {
            Box(Modifier.fillMaxSize().background(LocalCarPalette.current.backdrop).padding(CarGutterPadding)) {
                CarPhoneScreen(
                    directory = PhoneDirectorySnapshot(),
                    onPlaceCall = {},
                    initialTab = CarPhoneTab.DIALPAD,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "88-phone-empty-recents", device = CAR_COMPACT, group = "translate", showSystemUi = false)
    @Composable
    fun Preview88PhoneEmptyRecents() {
        CarTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize().background(LocalCarPalette.current.backdrop).padding(CarGutterPadding)) {
                CarPhoneScreen(
                    directory = PhoneDirectorySnapshot(hasCallLogPermission = true, hasContactsPermission = true),
                    onPlaceCall = {},
                    initialTab = CarPhoneTab.RECENTS,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "88a-phone-empty-contacts", device = CAR_COMPACT, group = "translate", showSystemUi = false)
    @Composable
    fun Preview88aPhoneEmptyContacts() {
        CarTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize().background(LocalCarPalette.current.backdrop).padding(CarGutterPadding)) {
                CarPhoneScreen(
                    directory = PhoneDirectorySnapshot(hasCallLogPermission = true, hasContactsPermission = true),
                    onPlaceCall = {},
                    initialTab = CarPhoneTab.CONTACTS,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "88b-phone-perm-call-log", device = CAR_COMPACT, group = "translate", showSystemUi = false)
    @Composable
    fun Preview88bPhonePermCallLog() {
        CarTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize().background(LocalCarPalette.current.backdrop).padding(CarGutterPadding)) {
                CarPhoneScreen(
                    directory = PhoneDirectorySnapshot(hasCallLogPermission = false, hasContactsPermission = false),
                    onPlaceCall = {},
                    initialTab = CarPhoneTab.RECENTS,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "88c-phone-perm-contacts", device = CAR_COMPACT, group = "translate", showSystemUi = false)
    @Composable
    fun Preview88cPhonePermContacts() {
        CarTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize().background(LocalCarPalette.current.backdrop).padding(CarGutterPadding)) {
                CarPhoneScreen(
                    directory = PhoneDirectorySnapshot(hasCallLogPermission = false, hasContactsPermission = false),
                    onPlaceCall = {},
                    initialTab = CarPhoneTab.CONTACTS,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "88d-phone-recents-populated", device = CAR_COMPACT, group = "translate", showSystemUi = false)
    @Composable
    fun Preview88dPhoneRecentsPopulated() {
        CarTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize().background(LocalCarPalette.current.backdrop)) {
                CarPhoneScreen(
                    directory =
                        PhoneDirectorySnapshot(
                            recents =
                                listOf(
                                    RecentCallItem(
                                        "r1",
                                        "Alex Morgan",
                                        "+1 555-0101",
                                        FIXED_NOW_MS,
                                        CallDirection.INCOMING,
                                    ),
                                    RecentCallItem(
                                        "r2",
                                        "Sam Rivera",
                                        "+1 555-0102",
                                        FIXED_NOW_MS - 600_000L,
                                        CallDirection.OUTGOING,
                                    ),
                                    RecentCallItem(
                                        "r3",
                                        null,
                                        "+1 555-0199",
                                        FIXED_NOW_MS - 1_200_000L,
                                        CallDirection.MISSED,
                                    ),
                                ),
                            hasCallLogPermission = true,
                            hasContactsPermission = true,
                            hasCallPermission = true,
                        ),
                    onPlaceCall = {},
                    initialTab = CarPhoneTab.RECENTS,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "88e-phone-empty-favorites", device = CAR_COMPACT, group = "translate", showSystemUi = false)
    @Composable
    fun Preview88ePhoneEmptyFavorites() {
        CarTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize().background(LocalCarPalette.current.backdrop)) {
                CarPhoneScreen(
                    directory = PhoneDirectorySnapshot(hasCallLogPermission = true, hasContactsPermission = true),
                    onPlaceCall = {},
                    initialTab = CarPhoneTab.FAVORITES,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "89-media-now-playing", device = CAR, group = "translate", showSystemUi = false)
    @Composable
    fun Preview89MediaNowPlaying() {
        CarTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize().background(LocalCarPalette.current.backdrop).padding(CarGutterPadding)) {
                CarMediaAppScreen(
                    browserState = CarMediaBrowserState(appId = "tidal", appLabel = "TIDAL", connected = true),
                    nowPlaying =
                        baseSession.nowPlaying?.copy(
                            albumTitle = "After Hours",
                            isExplicit = true,
                            appLabel = "TIDAL",
                            customActions =
                                listOf(
                                    CarMediaCustomAction(
                                        "like",
                                        "Like",
                                        CarMediaActionIcon.HEART_FILLED,
                                        active = true,
                                    ),
                                    CarMediaCustomAction("shuffle", "Shuffle", CarMediaActionIcon.SHUFFLE),
                                    CarMediaCustomAction("repeat", "Repeat", CarMediaActionIcon.REPEAT),
                                ),
                            queue =
                                listOf(
                                    CarMediaQueueItem(0, "q0", "Midnight Drive", "Night Signals", active = true),
                                    CarMediaQueueItem(1, "q1", "Coastal Highway", "Sunset Echo"),
                                ),
                            activeQueueIndex = 0,
                        ),
                    callbacks = CarMediaAppCallbacks(),
                    initialMode = CarMediaAppMode.NOW_PLAYING,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "89c-media-queue-empty", device = CAR_COMPACT, group = "translate", showSystemUi = false)
    @Composable
    fun Preview89cMediaQueueEmpty() {
        CarTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize().background(LocalCarPalette.current.backdrop).padding(CarGutterPadding)) {
                CarMediaNowPlayingPane(
                    appLabel = "TIDAL",
                    appIcon = null,
                    nowPlaying = baseSession.nowPlaying,
                    onSwitchToBrowse = {},
                    callbacks = CarMediaAppCallbacks(),
                    initialShowQueue = true,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "89a-media-loading", device = CAR_COMPACT, group = "translate", showSystemUi = false)
    @Composable
    fun Preview89aMediaLoading() {
        CarTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize().background(LocalCarPalette.current.backdrop).padding(CarGutterPadding)) {
                CarMediaAppScreen(
                    browserState = CarMediaBrowserState(appId = "tidal", appLabel = "TIDAL", loading = true),
                    nowPlaying = null,
                    callbacks = CarMediaAppCallbacks(),
                    initialMode = CarMediaAppMode.BROWSE,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "89b-media-empty", device = CAR_COMPACT, group = "translate", showSystemUi = false)
    @Composable
    fun Preview89bMediaEmpty() {
        CarTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize().background(LocalCarPalette.current.backdrop).padding(CarGutterPadding)) {
                CarMediaAppScreen(
                    browserState =
                        CarMediaBrowserState(
                            appId = "tidal",
                            appLabel = "TIDAL",
                            connected = true,
                            breadcrumbs =
                                listOf(
                                    com.vayunmathur.auto.platform
                                        .CarMediaFolder("pl-1", "Road Trip"),
                                ),
                            items = emptyList(),
                        ),
                    nowPlaying = null,
                    callbacks = CarMediaAppCallbacks(),
                    initialMode = CarMediaAppMode.BROWSE,
                )
            }
        }
    }
}

@Composable
private fun TokenRow(
    label: String,
    value: String,
) {
    ListItem(
        headlineContent = { Text(label) },
        supportingContent = { Text(value) },
    )
}

@Composable
private fun PreviewSnackbar(
    message: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth().padding(16.dp),
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        shape = MaterialTheme.shapes.extraSmall,
        shadowElevation = 6.dp,
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
        )
    }
}
