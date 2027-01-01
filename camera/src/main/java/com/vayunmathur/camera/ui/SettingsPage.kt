package com.vayunmathur.camera.ui

import android.Manifest
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vayunmathur.camera.R
import com.vayunmathur.camera.data.SafDocuments
import com.vayunmathur.camera.data.SaveTarget
import com.vayunmathur.camera.data.clearSaveTreeUri
import com.vayunmathur.camera.data.setAudioInputDevice
import com.vayunmathur.camera.data.setEdgeSharpeningEnabled
import com.vayunmathur.camera.data.setLocationEnabled
import com.vayunmathur.camera.data.setMirrorFront
import com.vayunmathur.camera.data.setMotionPhotoDuration
import com.vayunmathur.camera.data.setNoiseReductionEnabled
import com.vayunmathur.camera.data.setPalmGestureEnabled
import com.vayunmathur.camera.data.setPhotoFormat
import com.vayunmathur.camera.data.setPhotoResolution
import com.vayunmathur.camera.data.setSaveTreeUri
import com.vayunmathur.camera.data.setVideoCodec
import com.vayunmathur.camera.data.setVideoResolution
import com.vayunmathur.camera.data.updateLocation
import com.vayunmathur.camera.domain.PhotoResolutionOption
import com.vayunmathur.camera.domain.PhotoResolutionTier
import com.vayunmathur.camera.domain.ResolutionPolicy
import com.vayunmathur.camera.domain.VideoResolutionTier
import com.vayunmathur.camera.platform.CameraResolutionCapabilities
import com.vayunmathur.camera.platform.CameraResolutionCapabilitiesProbe
import com.vayunmathur.camera.platform.CameraViewModel
import com.vayunmathur.camera.platform.MotionPhotoDuration
import com.vayunmathur.camera.platform.PhotoFormat
import com.vayunmathur.camera.platform.VideoCodec
import com.vayunmathur.camera.platform.camera2.AudioInputDeviceOption
import com.vayunmathur.camera.platform.camera2.AudioInputDevicePolicy
import com.vayunmathur.camera.platform.camera2.AudioInputDeviceSelection
import com.vayunmathur.camera.platform.camera2.AudioInputDevices
import com.vayunmathur.camera.platform.still.toCameraAspectRatio
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.ui.rememberPermissionRequest
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.NavKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun <T : NavKey> SettingsPage(
    backStack: NavBackStack<T>,
    viewModel: CameraViewModel,
) {
    val locationEnabled by viewModel.locationEnabled.collectAsState()
    val videoCodec by viewModel.videoCodec.collectAsState()
    val photoFormat by viewModel.photoFormat.collectAsState()
    val photoResolution by viewModel.photoResolution.collectAsState()
    val videoResolution by viewModel.videoResolution.collectAsState()
    val aspectRatio by viewModel.aspectRatio.collectAsState()
    val audioInputDevice by viewModel.audioInputDevice.collectAsState()
    val mirrorFront by viewModel.mirrorFront.collectAsState()
    val palmGestureEnabled by viewModel.palmGestureEnabled.collectAsState()
    val noiseReductionEnabled by viewModel.noiseReductionEnabled.collectAsState()
    val edgeSharpeningEnabled by viewModel.edgeSharpeningEnabled.collectAsState()
    val motionPhotoDuration by viewModel.motionPhotoDuration.collectAsState()
    val saveTarget by viewModel.saveTarget.collectAsState()
    val context = LocalContext.current

    var resolutionCapabilities by remember { mutableStateOf(CameraResolutionCapabilities()) }
    LaunchedEffect(context) {
        resolutionCapabilities =
            withContext(Dispatchers.Default) {
                CameraResolutionCapabilitiesProbe.probe(context)
            }
    }
    val activeAspect = aspectRatio.toCameraAspectRatio()
    val photoResolutionOptions =
        remember(resolutionCapabilities, activeAspect) {
            ResolutionPolicy.availablePhotoOptions(
                resolutionCapabilities.backLensJpegSizes,
                activeAspect,
            )
        }
    val effectivePhotoResolution =
        remember(photoResolutionOptions, photoResolution, resolutionCapabilities, activeAspect) {
            ResolutionPolicy.effectivePhotoTier(
                photoResolutionOptions,
                photoResolution,
                resolutionCapabilities.backLensJpegSizes,
                activeAspect,
            )
        }

    // Physical input devices, refreshed when devices connect/disconnect.
    var audioDeviceOptions by remember { mutableStateOf(AudioInputDevices.options(context)) }
    DisposableEffect(context) {
        val audioManager = context.getSystemService(AudioManager::class.java)
        val callback =
            object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                    audioDeviceOptions = AudioInputDevices.options(context)
                }

                override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                    audioDeviceOptions = AudioInputDevices.options(context)
                }
            }
        audioManager?.registerAudioDeviceCallback(callback, null)
        onDispose { audioManager?.unregisterAudioDeviceCallback(callback) }
    }
    // Effective picker selection: a disconnected chosen device selects no row.
    val effectiveAudioDevice =
        remember(audioDeviceOptions, audioInputDevice) {
            AudioInputDevicePolicy.resolve(
                audioInputDevice,
                AudioInputDevices.enumerate(context),
            )
        }
    val messenger = rememberMessenger()
    val saveLocationError = stringResource(R.string.settings_save_location_error)
    // Bind-time settings (codec/audio/mirror/resolution) changed mid-recording are persisted
    // by their setters but deferred by the ViewModel until the recording stops.
    val deferredNote = stringResource(R.string.setting_applies_after_recording)

    fun applyDeferred(update: () -> Unit) {
        update()
        if (viewModel.isRecording.value) messenger.show(deferredNote)
    }

    val requestLocation =
        rememberPermissionRequest(Manifest.permission.ACCESS_FINE_LOCATION) { granted ->
            viewModel.setLocationEnabled(granted)
            if (granted) viewModel.updateLocation()
        }

    // Publish the foreground route so MainActivity's hardware shutter only fires on camera.
    DisposableEffect(Unit) {
        viewModel.foregroundRoute = "settings"
        onDispose { viewModel.foregroundRoute = "camera" }
    }

    // ACTION_OPEN_DOCUMENT_TREE via a hand-built intent to carry FLAG_GRANT_PERSISTABLE_URI_PERMISSION.
    val folderPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val treeUri: Uri? = result.data?.data
            if (result.resultCode == android.app.Activity.RESULT_OK && treeUri != null) {
                val rw = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                val modeFlags = (result.data?.flags?.and(rw) ?: 0).takeIf { it != 0 } ?: rw
                if (SafDocuments.takePersistablePermission(context.contentResolver, treeUri, modeFlags)) {
                    viewModel.setSaveTreeUri(treeUri)
                } else {
                    messenger.show(saveLocationError)
                }
            }
        }

    AppScaffold(
        title = stringResource(R.string.settings),
        backStack = backStack,
    ) { padding ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
            CameraSettingsContent(
                saveTarget = saveTarget,
                videoCodec = videoCodec,
                audioInputDevice = effectiveAudioDevice,
                audioInputDeviceOptions = audioDeviceOptions,
                mirrorFront = mirrorFront,
                palmGestureEnabled = palmGestureEnabled,
                photoFormat = photoFormat,
                photoResolution = effectivePhotoResolution,
                photoResolutionOptions = photoResolutionOptions,
                videoResolution = videoResolution,
                supportsUhd4k = resolutionCapabilities.supportsUhd4k,
                noiseReductionEnabled = noiseReductionEnabled,
                edgeSharpeningEnabled = edgeSharpeningEnabled,
                motionPhotoDuration = motionPhotoDuration,
                locationEnabled = locationEnabled,
                onChooseFolder = {
                    val intent =
                        Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                            addFlags(
                                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                                    Intent.FLAG_GRANT_PREFIX_URI_PERMISSION,
                            )
                        }
                    runCatching { folderPicker.launch(intent) }.onFailure { messenger.show(saveLocationError) }
                },
                onResetSaveLocation = { viewModel.clearSaveTreeUri() },
                onVideoCodecChange = { applyDeferred { viewModel.setVideoCodec(it) } },
                onAudioInputDeviceChange = { applyDeferred { viewModel.setAudioInputDevice(it) } },
                onMirrorFrontChange = { applyDeferred { viewModel.setMirrorFront(it) } },
                onPalmGestureEnabledChange = { viewModel.setPalmGestureEnabled(it) },
                onPhotoFormatChange = { applyDeferred { viewModel.setPhotoFormat(it) } },
                onPhotoResolutionChange = { applyDeferred { viewModel.setPhotoResolution(it) } },
                onVideoResolutionChange = { applyDeferred { viewModel.setVideoResolution(it) } },
                onNoiseReductionChange = { viewModel.setNoiseReductionEnabled(it) },
                onEdgeSharpeningChange = { viewModel.setEdgeSharpeningEnabled(it) },
                onMotionDurationChange = { viewModel.setMotionPhotoDuration(it) },
                onLocationEnabledChange = { enabled ->
                    if (enabled) requestLocation() else viewModel.setLocationEnabled(false)
                },
            )
        }
    }
}

/**
 * The settings form itself, stateless: every value is passed in and every change is reported
 * through a callback, so the screen renders identically from the ViewModel (in [SettingsPage]) or
 * from literal fixtures (the `src/screenshotTest` capture for `Route.Settings`).
 */
@Composable
internal fun CameraSettingsContent(
    saveTarget: SaveTarget,
    videoCodec: VideoCodec,
    audioInputDevice: AudioInputDeviceSelection,
    audioInputDeviceOptions: List<AudioInputDeviceOption>,
    mirrorFront: Boolean,
    palmGestureEnabled: Boolean = false,
    photoFormat: PhotoFormat,
    photoResolution: PhotoResolutionTier = PhotoResolutionTier.FULL,
    photoResolutionOptions: List<PhotoResolutionOption> =
        PhotoResolutionTier.entries.map { PhotoResolutionOption(it, null, null) },
    videoResolution: VideoResolutionTier = VideoResolutionTier.FHD_1080P,
    supportsUhd4k: Boolean = false,
    noiseReductionEnabled: Boolean,
    edgeSharpeningEnabled: Boolean,
    motionPhotoDuration: MotionPhotoDuration,
    locationEnabled: Boolean,
    onChooseFolder: () -> Unit,
    onResetSaveLocation: () -> Unit,
    onVideoCodecChange: (VideoCodec) -> Unit,
    onAudioInputDeviceChange: (AudioInputDeviceSelection) -> Unit,
    onMirrorFrontChange: (Boolean) -> Unit,
    onPalmGestureEnabledChange: (Boolean) -> Unit = {},
    onPhotoFormatChange: (PhotoFormat) -> Unit,
    onPhotoResolutionChange: (PhotoResolutionTier) -> Unit = {},
    onVideoResolutionChange: (VideoResolutionTier) -> Unit = {},
    onNoiseReductionChange: (Boolean) -> Unit,
    onEdgeSharpeningChange: (Boolean) -> Unit,
    onMotionDurationChange: (MotionPhotoDuration) -> Unit,
    onLocationEnabledChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
    ) {
        CameraSaveLocationSettings(
            saveTarget = saveTarget,
            onChooseFolder = onChooseFolder,
            onReset = onResetSaveLocation,
        )
        CameraCodecSettings(
            videoCodec = videoCodec,
            audioInputDevice = audioInputDevice,
            audioInputDeviceOptions = audioInputDeviceOptions,
            onVideoCodecChange = onVideoCodecChange,
            onAudioInputDeviceChange = onAudioInputDeviceChange,
        )

        SettingsSection(title = stringResource(R.string.settings_mirror_front)) {
            SettingsSwitchRow(
                title = stringResource(R.string.settings_mirror_front_description),
                checked = mirrorFront,
                onCheckedChange = onMirrorFrontChange,
            )
        }
        CameraPalmGestureSettings(palmGestureEnabled, onPalmGestureEnabledChange)

        CameraPhotoFormatSettings(
            photoFormat = photoFormat,
            onPhotoFormatChange = onPhotoFormatChange,
        )

        CameraResolutionSettings(
            photoResolution = photoResolution,
            photoResolutionOptions = photoResolutionOptions,
            videoResolution = videoResolution,
            supportsUhd4k = supportsUhd4k,
            onPhotoResolutionChange = onPhotoResolutionChange,
            onVideoResolutionChange = onVideoResolutionChange,
        )

        CameraPostProcessingSettings(
            noiseReductionEnabled = noiseReductionEnabled,
            edgeSharpeningEnabled = edgeSharpeningEnabled,
            motionPhotoDuration = motionPhotoDuration,
            onNoiseReductionChange = onNoiseReductionChange,
            onEdgeSharpeningChange = onEdgeSharpeningChange,
            onMotionDurationChange = onMotionDurationChange,
        )

        SettingsSection(title = stringResource(R.string.settings_location)) {
            SettingsSwitchRow(
                title = stringResource(R.string.settings_location_description),
                checked = locationEnabled,
                onCheckedChange = onLocationEnabledChange,
            )
        }
    }
}
