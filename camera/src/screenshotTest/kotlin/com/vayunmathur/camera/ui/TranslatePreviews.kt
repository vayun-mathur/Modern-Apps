package com.vayunmathur.camera.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.camera.R
import com.vayunmathur.camera.domain.PhotoResolutionOption
import com.vayunmathur.camera.domain.PhotoResolutionTier
import com.vayunmathur.camera.domain.ResolutionSize
import com.vayunmathur.camera.domain.VideoResolutionTier
import com.vayunmathur.camera.domain.WifiQrConfig
import com.vayunmathur.camera.domain.WifiSecurity
import com.vayunmathur.camera.platform.AspectRatioOption
import com.vayunmathur.camera.platform.CameraMode
import com.vayunmathur.camera.platform.FlashMode
import com.vayunmathur.camera.platform.MotionPhotoDuration
import com.vayunmathur.camera.platform.PhotoFormat
import com.vayunmathur.camera.platform.TimerDuration
import com.vayunmathur.camera.platform.VideoCodec
import com.vayunmathur.camera.platform.camera2.AudioInputDeviceSelection
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.ErrorState
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SelectableDropdownMenuItem
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

// Deterministic CBOR-encoded FIDO caBLE v2 QR URIs carrying map key 5 hints:
// "mc" -> CREATE, "ga" -> SIGN_IN, bare prefix -> UNKNOWN.
private const val FIDO_CREATE_URI = "FIDO:/0427036902817"
private const val FIDO_SIGN_IN_URI = "FIDO:/0418346304929"
private const val FIDO_UNKNOWN_URI = "FIDO:/000"
private const val ESIM_QR_URI = "LPA:1\$smdp.example.org\$MATCHING-ID"
private const val SAMPLE_WIFI_SSID = "HomeNet"
private val FIXTURE_ZOOM_LEVELS = listOf("0.5x" to 0.5f, "1x" to 1f, "2x" to 2f)
private val FIXTURE_UNSELECTED_AUDIO =
    AudioInputDeviceSelection(
        deviceId = -1,
        deviceType = 0,
        productName = "",
    )

/**
 * Translator-only screenshot previews (`group = "translate"`) for `:camera`.
 *
 * These never enter the store-listing `phone/` or `large-tablet/` buckets; they
 * render every non-default camera overlay, control state, settings picker menu,
 * bind-failure screen, and messenger snackbar so `strings.json` carries exact
 * red-box coordinates for `git.maproj.org/translate`.
 */
class TranslatePreviews {
    @PreviewTest
    @Preview(name = "90-video-recording", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90VideoRecordingControls() {
        DynamicTheme(darkTheme = true) {
            Column(Modifier.fillMaxSize().background(Color.Black)) {
                CameraTopBar(
                    flashMode = FlashMode.ON,
                    torchEnabled = false,
                    hasFlashUnit = true,
                    gridEnabled = false,
                    levelEnabled = false,
                    aspectRatio = AspectRatioOption.RATIO_16_9,
                    stillCropEnabled = false,
                    isPhotoType = false,
                    isVideoType = true,
                    micMuted = false,
                    timerDuration = TimerDuration.NONE,
                    onFlashToggle = {},
                    onTorchToggle = {},
                    onGridToggle = {},
                    onLevelToggle = {},
                    onAspectCycle = {},
                    onMicToggle = {},
                    onTimerCycle = {},
                    iconRotation = 0f,
                )
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    FakeCameraPreview(Modifier.fillMaxSize())
                    RecordingIndicator(
                        durationSec = 42L,
                        modifier = Modifier.align(Alignment.TopCenter).padding(top = 24.dp),
                    )
                    ZoomBar(
                        currentZoom = 1f,
                        zoomLevels = FIXTURE_ZOOM_LEVELS,
                        onZoomSelected = {},
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp),
                    )
                }
                CameraWideLayout(
                    shutter = {
                        CameraShutterPane(
                            cameraMode = CameraMode.VIDEO,
                            isRecording = true,
                            isCapturing = false,
                            recordingPaused = false,
                            videoSnapshotSupported = true,
                            galleryBitmap = null,
                            onCaptureResult = null,
                            onBurstStart = {},
                            onBurstStop = {},
                            onCapture = {},
                            onPauseResume = {},
                            onSnapshot = {},
                            onFlipCamera = {},
                            onGallery = {},
                            iconRotation = 0f,
                            pauseSupported = true,
                        )
                    },
                    modes = {
                        CameraModesPane(
                            cameraMode = CameraMode.VIDEO,
                            isPhotoType = false,
                            sloMoSupported = true,
                            captureForResult = false,
                            onModeSelected = {},
                            iconRotation = 0f,
                            onPickerChanged = {},
                            onSettingsClick = {},
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                    sideBySide = false,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "91-night-and-recording-states", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91NightAndRecordingStates() {
        DynamicTheme(darkTheme = true) {
            Column(Modifier.fillMaxSize().background(Color.Black)) {
                CameraTopBar(
                    flashMode = FlashMode.AUTO,
                    torchEnabled = false,
                    hasFlashUnit = true,
                    gridEnabled = false,
                    levelEnabled = false,
                    aspectRatio = AspectRatioOption.RATIO_4_3,
                    stillCropEnabled = false,
                    isPhotoType = false,
                    isVideoType = true,
                    micMuted = true,
                    timerDuration = TimerDuration.THREE,
                    onFlashToggle = {},
                    onTorchToggle = {},
                    onGridToggle = {},
                    onLevelToggle = {},
                    onAspectCycle = {},
                    onMicToggle = {},
                    onTimerCycle = {},
                    iconRotation = 0f,
                )
                CameraTopBar(
                    flashMode = FlashMode.OFF,
                    torchEnabled = true,
                    hasFlashUnit = true,
                    gridEnabled = false,
                    levelEnabled = true,
                    aspectRatio = AspectRatioOption.RATIO_4_3,
                    stillCropEnabled = true,
                    isPhotoType = true,
                    isVideoType = false,
                    micMuted = false,
                    timerDuration = TimerDuration.NONE,
                    onFlashToggle = {},
                    onTorchToggle = {},
                    onGridToggle = {},
                    onLevelToggle = {},
                    onAspectCycle = {},
                    onMicToggle = {},
                    onTimerCycle = {},
                    iconRotation = 0f,
                )
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    FakeCameraPreview(Modifier.fillMaxSize())
                    CameraPreviewOverlays(
                        gridEnabled = false,
                        levelEnabled = true,
                        isPhotoType = true,
                        roll = 0f,
                        modifier = Modifier.fillMaxSize(),
                        timerCountdown = 0,
                        longExposureProgress = 0f,
                        longExposureRemaining = "",
                        lowLightDetected = true,
                        nightExtAvailable = true,
                        nightModeActive = true,
                        onToggleNightOverride = {},
                        iconRotation = 0f,
                        extensionStrength = 75,
                        photoSessionActive = true,
                        analysisStreamActive = false,
                        palmHoldProgress = 0.65f,
                    )
                }
                CameraShutterPane(
                    cameraMode = CameraMode.VIDEO,
                    isRecording = false,
                    isCapturing = false,
                    recordingPaused = false,
                    videoSnapshotSupported = false,
                    galleryBitmap = null,
                    onCaptureResult = null,
                    onBurstStart = {},
                    onBurstStop = {},
                    onCapture = {},
                    onPauseResume = {},
                    onSnapshot = {},
                    onFlipCamera = {},
                    onGallery = {},
                    iconRotation = 0f,
                )
                CameraShutterPane(
                    cameraMode = CameraMode.VIDEO,
                    isRecording = true,
                    isCapturing = false,
                    recordingPaused = true,
                    videoSnapshotSupported = false,
                    galleryBitmap = null,
                    onCaptureResult = null,
                    onBurstStart = {},
                    onBurstStop = {},
                    onCapture = {},
                    onPauseResume = {},
                    onSnapshot = {},
                    onFlipCamera = {},
                    onGallery = {},
                    iconRotation = 0f,
                    pauseSupported = true,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "92-panorama-and-status", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92PanoramaAndStatusOverlays() {
        DynamicTheme(darkTheme = true) {
            val context = LocalContext.current
            Column(Modifier.fillMaxSize().background(Color.Black)) {
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    FakeCameraPreview(Modifier.fillMaxSize())
                    PanoramaOverlay(
                        isSweeping = false,
                        isStitching = true,
                        guideDots = emptyList(),
                        currentAngle = 0f,
                        currentPitch = 0f,
                        modifier = Modifier.fillMaxSize(),
                    )
                    CameraStatusIndicators(
                        qrResult = null,
                        onDismissQr = {},
                        context = context,
                        qrBottomPadding = 120.dp,
                        isRecording = false,
                        recordingDuration = 0L,
                        indicatorTopPadding = 40.dp,
                        burstActive = true,
                        burstCount = 12,
                        focusLocked = true,
                        focusTopPadding = 104.dp,
                    )
                }
                CameraShutterPane(
                    cameraMode = CameraMode.PANORAMA,
                    isRecording = false,
                    isCapturing = false,
                    recordingPaused = false,
                    videoSnapshotSupported = false,
                    galleryBitmap = null,
                    onCaptureResult = null,
                    onBurstStart = {},
                    onBurstStop = {},
                    onCapture = {},
                    onPauseResume = {},
                    onSnapshot = {},
                    onFlipCamera = {},
                    onGallery = {},
                    iconRotation = 0f,
                    flipEnabled = false,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "93-manual-controls", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93ManualControls() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                FakeCameraPreview(Modifier.fillMaxSize())
                Column(
                    modifier =
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(Color(0x99000000))
                            .padding(vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ExposureTimeBar(
                        selectedIndex = 0,
                        onIndexChange = {},
                    )
                    IsoBar(
                        selectedIndex = 0,
                        isoStops = emptyList(),
                        onIndexChange = {},
                    )
                    SettingsButtonRow(
                        activeSetting = CameraSetting.EXPOSURE_TIME,
                        cameraMode = CameraMode.PHOTO,
                        onSelect = {},
                    )
                    SettingsButtonRow(
                        activeSetting = CameraSetting.PORTRAIT_BLUR,
                        cameraMode = CameraMode.PORTRAIT,
                        onSelect = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "94-qr-overlays", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94QrOverlays() {
        DynamicTheme(darkTheme = true) {
            val context = LocalContext.current
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                FakeCameraPreview(Modifier.fillMaxSize())
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .align(Alignment.Center)
                            .padding(horizontal = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    QrResultOverlay(
                        text = "https://example.org",
                        onDismiss = {},
                        context = context,
                    )
                    FidoQrCard(
                        text = FIDO_CREATE_URI,
                        onDismiss = {},
                        context = context,
                    )
                    FidoQrCard(
                        text = FIDO_SIGN_IN_URI,
                        onDismiss = {},
                        context = context,
                    )
                    FidoQrCard(
                        text = FIDO_UNKNOWN_URI,
                        onDismiss = {},
                        context = context,
                    )
                    EsimQrCard(
                        text = ESIM_QR_URI,
                        onDismiss = {},
                        context = context,
                    )
                    WifiQrCard(
                        config =
                            WifiQrConfig(
                                ssid = SAMPLE_WIFI_SSID,
                                password = null,
                                security = WifiSecurity.OPEN,
                                hidden = false,
                            ),
                        onDismiss = {},
                        context = context,
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "95-bind-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95BindFailed() {
        DynamicTheme(darkTheme = true) {
            Box(
                modifier = Modifier.fillMaxSize().background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                ErrorState(
                    title = stringResource(R.string.camera_bind_failed_title),
                    message = stringResource(R.string.camera_bind_failed_message),
                    retryLabel = stringResource(R.string.retry),
                    onRetry = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "96-settings-video-codec-menu", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96SettingsVideoCodecMenu() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.settings),
                onNavigateBack = {},
            ) { padding ->
                DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
                    Column(Modifier.fillMaxSize()) {
                        SettingsSection(title = stringResource(R.string.settings_video_codec)) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                tonalElevation = 3.dp,
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp),
                            ) {
                                Column {
                                    VideoCodec.entries.forEach { codec ->
                                        SelectableDropdownMenuItem(
                                            selected = codec == VideoCodec.AVC,
                                            onClick = {},
                                            text = {
                                                Column {
                                                    Text(
                                                        stringResource(codec.labelRes),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    Text(
                                                        stringResource(codec.descriptionRes),
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            },
                                            selectedLeadingIcon = { IconCheck() },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "97-settings-format-and-defaults", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97SettingsFormatAndDefaults() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.settings),
                onNavigateBack = {},
            ) { padding ->
                DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
                    Column(Modifier.fillMaxSize()) {
                        SettingsSection(title = stringResource(R.string.settings_photo_format)) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                tonalElevation = 3.dp,
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp),
                            ) {
                                Column {
                                    PhotoFormat.entries.forEach { format ->
                                        SelectableDropdownMenuItem(
                                            selected = format == PhotoFormat.JPEG,
                                            onClick = {},
                                            text = {
                                                Column {
                                                    Text(
                                                        stringResource(format.labelRes),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    Text(
                                                        stringResource(format.descriptionRes),
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            },
                                            selectedLeadingIcon = { IconCheck() },
                                        )
                                    }
                                }
                            }
                        }
                        CameraCodecSettings(
                            videoCodec = VideoCodec.AVC,
                            audioInputDevice = FIXTURE_UNSELECTED_AUDIO,
                            audioInputDeviceOptions = emptyList(),
                            onVideoCodecChange = {},
                            onAudioInputDeviceChange = {},
                        )
                        CameraPostProcessingSettings(
                            noiseReductionEnabled = true,
                            edgeSharpeningEnabled = true,
                            motionPhotoDuration = MotionPhotoDuration.OFF,
                            onNoiseReductionChange = {},
                            onEdgeSharpeningChange = {},
                            onMotionDurationChange = {},
                        )
                        SettingsSection(title = stringResource(R.string.settings_location)) {
                            com.vayunmathur.library.ui.SettingsSwitchRow(
                                title = stringResource(R.string.settings_location_description),
                                checked = true,
                                onCheckedChange = {},
                            )
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "98-capture-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98CaptureSnackbars() {
        DynamicTheme(darkTheme = true) {
            SnackbarPreviewDeck(
                messages =
                    listOf(
                        stringResource(R.string.setting_applies_after_recording),
                        stringResource(R.string.switch_blocked_while_recording),
                        stringResource(R.string.lower_bitrate_low_storage),
                        stringResource(R.string.lower_bitrate_thermal),
                        stringResource(R.string.camera_recording_failed),
                        stringResource(R.string.camera_capture_failed),
                        stringResource(R.string.camera_save_failed),
                        stringResource(R.string.panorama_stitch_failed),
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "99-qr-and-settings-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99QrAndSettingsSnackbars() {
        DynamicTheme(darkTheme = true) {
            SnackbarPreviewDeck(
                messages =
                    listOf(
                        stringResource(R.string.no_app_to_add_esim),
                        stringResource(R.string.no_app_to_open_url),
                        stringResource(R.string.wifi_connect_suggested, SAMPLE_WIFI_SSID),
                        stringResource(R.string.wifi_already_suggested, SAMPLE_WIFI_SSID),
                        stringResource(R.string.wifi_connect_use_settings, SAMPLE_WIFI_SSID),
                        stringResource(R.string.wifi_connect_failed, SAMPLE_WIFI_SSID),
                        stringResource(R.string.a11y_invalid_capture_output),
                        stringResource(R.string.settings_save_location_error),
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "99b-settings-resolution-menus", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99bSettingsResolutionMenus() {
        val options =
            listOf(
                PhotoResolutionOption(PhotoResolutionTier.FULL, ResolutionSize(4032, 3024), "12 MP"),
                PhotoResolutionOption(PhotoResolutionTier.MEDIUM, ResolutionSize(3264, 2448), "8 MP"),
                PhotoResolutionOption(PhotoResolutionTier.SMALL, ResolutionSize(2048, 1536), "3.1 MP"),
            )
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.settings),
                onNavigateBack = {},
            ) { padding ->
                DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
                    Column(Modifier.fillMaxSize()) {
                        SettingsSection(title = stringResource(R.string.settings_photo_resolution)) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                tonalElevation = 3.dp,
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp),
                            ) {
                                Column {
                                    options.forEach { option ->
                                        SelectableDropdownMenuItem(
                                            selected = option.tier == PhotoResolutionTier.FULL,
                                            onClick = {},
                                            text = {
                                                Column {
                                                    Text(
                                                        photoResolutionOptionLabel(option),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    Text(
                                                        stringResource(photoResolutionTierLabelRes(option.tier)),
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            },
                                            selectedLeadingIcon = { IconCheck() },
                                        )
                                    }
                                }
                            }
                        }
                        SettingsSection(title = stringResource(R.string.settings_video_resolution)) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                tonalElevation = 3.dp,
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp),
                            ) {
                                Column {
                                    VideoResolutionTier.entries.forEach { tier ->
                                        SelectableDropdownMenuItem(
                                            selected = tier == VideoResolutionTier.FHD_1080P,
                                            onClick = {},
                                            text = {
                                                Column {
                                                    Text(
                                                        stringResource(videoResolutionLabelRes(tier)),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    Text(
                                                        stringResource(videoResolutionDescriptionRes(tier)),
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            },
                                            selectedLeadingIcon = { IconCheck() },
                                        )
                                    }
                                }
                            }
                        }
                        CameraPostProcessingSettings(
                            noiseReductionEnabled = true,
                            edgeSharpeningEnabled = true,
                            motionPhotoDuration = MotionPhotoDuration.THREE,
                            onNoiseReductionChange = {},
                            onEdgeSharpeningChange = {},
                            onMotionDurationChange = {},
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SnackbarPreviewDeck(messages: List<String>) {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        FakeCameraPreview(Modifier.fillMaxSize())
        Column(
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            messages.forEach { message ->
                Surface(
                    color = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    shape = RoundedCornerShape(4.dp),
                    shadowElevation = 6.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    )
                }
            }
        }
    }
}
