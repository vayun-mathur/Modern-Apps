package com.vayunmathur.camera.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.camera.R
import com.vayunmathur.camera.platform.CameraViewModel
import com.vayunmathur.camera.platform.MotionPhotoDuration
import com.vayunmathur.camera.platform.PhotoFormat
import com.vayunmathur.camera.platform.VideoCodec
import com.vayunmathur.camera.platform.camera2.AudioInputDeviceOption
import com.vayunmathur.camera.platform.camera2.AudioInputDeviceSelection
import com.vayunmathur.camera.platform.requestedStillFormat
import com.vayunmathur.camera.data.SafDocuments
import com.vayunmathur.camera.data.SaveTarget
import com.vayunmathur.camera.data.clearSaveTreeUri
import com.vayunmathur.camera.data.setAudioInputDevice
import com.vayunmathur.camera.data.setEdgeSharpeningEnabled
import com.vayunmathur.camera.data.setLocationEnabled
import com.vayunmathur.camera.data.setMirrorFront
import com.vayunmathur.camera.data.setMotionPhotoDuration
import com.vayunmathur.camera.data.setNoiseReductionEnabled
import com.vayunmathur.camera.data.setSaveTreeUri
import com.vayunmathur.camera.data.setPhotoFormat
import com.vayunmathur.camera.data.setVideoCodec
import com.vayunmathur.camera.data.updateLocation
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.IconFolder
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.ui.rememberPermissionRequest
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.NavKey

@Composable
fun <T : NavKey> SettingsPage(backStack: NavBackStack<T>, viewModel: CameraViewModel) {
    val locationEnabled by viewModel.locationEnabled.collectAsState()
    val videoCodec by viewModel.videoCodec.collectAsState()
    val photoFormat by viewModel.photoFormat.collectAsState()
    val audioInputDevice by viewModel.audioInputDevice.collectAsState()
    val mirrorFront by viewModel.mirrorFront.collectAsState()
    val noiseReductionEnabled by viewModel.noiseReductionEnabled.collectAsState()
    val edgeSharpeningEnabled by viewModel.edgeSharpeningEnabled.collectAsState()
    val motionPhotoDuration by viewModel.motionPhotoDuration.collectAsState()
    val saveTarget by viewModel.saveTarget.collectAsState()
    val context = LocalContext.current
    // Physical input devices, refreshed when devices connect/disconnect.
    var audioDeviceOptions by remember {
        mutableStateOf(com.vayunmathur.camera.platform.camera2.AudioInputDevices.options(context))
    }
    androidx.compose.runtime.DisposableEffect(context) {
        val audioManager = context.getSystemService(android.media.AudioManager::class.java)
        val callback = object : android.media.AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out android.media.AudioDeviceInfo>?) {
                audioDeviceOptions =
                    com.vayunmathur.camera.platform.camera2.AudioInputDevices.options(context)
            }
            override fun onAudioDevicesRemoved(removedDevices: Array<out android.media.AudioDeviceInfo>?) {
                audioDeviceOptions =
                    com.vayunmathur.camera.platform.camera2.AudioInputDevices.options(context)
            }
        }
        audioManager?.registerAudioDeviceCallback(callback, null)
        onDispose { audioManager?.unregisterAudioDeviceCallback(callback) }
    }
    // Effective picker selection: a disconnected chosen device selects no row.
    val effectiveAudioDevice = remember(audioDeviceOptions, audioInputDevice) {
        com.vayunmathur.camera.platform.camera2.AudioInputDevicePolicy.resolve(
            audioInputDevice,
            com.vayunmathur.camera.platform.camera2.AudioInputDevices.enumerate(context),
        )
    }
    val messenger = rememberMessenger()
    val saveLocationError = stringResource(R.string.settings_save_location_error)
    // Bind-time settings (codec/audio/mirror) changed mid-recording are persisted
    // by their setters but deferred by the ViewModel until the recording stops;
    // say so instead of letting the user believe the take switched — or died.
    val deferredNote = stringResource(R.string.setting_applies_after_recording)
    val noteIfDeferred: () -> Unit = {
        if (viewModel.isRecording.value) messenger.show(deferredNote)
    }

    val requestLocation = rememberPermissionRequest(
        Manifest.permission.ACCESS_FINE_LOCATION
    ) { granted ->
        viewModel.setLocationEnabled(granted)
        if (granted) viewModel.updateLocation()
    }

    // Publish the foreground route so MainActivity's hardware shutter only fires on camera.
    // onDispose restores "camera" (not null): popping Settings always returns to Camera, and
    // CameraScreen's entry effect won't re-run if NavDisplay kept it composed underneath.
    androidx.compose.runtime.DisposableEffect(Unit) {
        viewModel.foregroundRoute = "settings"
        onDispose { viewModel.foregroundRoute = "camera" }
    }

    // ACTION_OPEN_DOCUMENT_TREE via a hand-built intent: the stock
    // OpenDocumentTree contract doesn't set FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
    // which we need to keep the folder across restarts.
    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val treeUri: Uri? = result.data?.data
        if (result.resultCode == android.app.Activity.RESULT_OK && treeUri != null) {
            // Take only the modes the picker actually granted (an ungranted
            // mode throws and the pick is dropped), on the URI as returned;
            // setSaveTreeUri stores its tree form.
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
        title = stringResource(UiR.string.settings),
        backStack = backStack,
    ) { padding ->
        // Cap the form at a readable measure when the detail pane is wide
        // (large tablet beside the viewfinder); narrower panes pass through.
        DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
            CameraSettingsContent(
                saveTarget = saveTarget,
                videoCodec = videoCodec,
                audioInputDevice = effectiveAudioDevice,
                audioInputDeviceOptions = audioDeviceOptions,
                mirrorFront = mirrorFront,
                photoFormat = photoFormat,
                noiseReductionEnabled = noiseReductionEnabled,
                edgeSharpeningEnabled = edgeSharpeningEnabled,
                motionPhotoDuration = motionPhotoDuration,
                // Effective AVIF only (native encoder present): a JPEG-fallback
                // AVIF selection leaves Motion Photo available, as at capture.
                motionPhotoBlockedByAvif = com.vayunmathur.camera.domain.StillFormatRouting
                    .avifPrecludesMotionPhoto(viewModel.requestedStillFormat(), com.vayunmathur.camera.platform.StitchNative.isAvailable),
                locationEnabled = locationEnabled,
                onChooseFolder = {
                    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                        addFlags(
                            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION,
                        )
                    }
                    runCatching { folderPicker.launch(intent) }
                        .onFailure {
                            messenger.show(saveLocationError)
                        }
                },
                onResetSaveLocation = { viewModel.clearSaveTreeUri() },
                onVideoCodecChange = { viewModel.setVideoCodec(it); noteIfDeferred() },
                onAudioInputDeviceChange = { viewModel.setAudioInputDevice(it); noteIfDeferred() },
                onMirrorFrontChange = { viewModel.setMirrorFront(it); noteIfDeferred() },
                onPhotoFormatChange = { viewModel.setPhotoFormat(it); noteIfDeferred() },
                onNoiseReductionChange = { viewModel.setNoiseReductionEnabled(it) },
                onEdgeSharpeningChange = { viewModel.setEdgeSharpeningEnabled(it) },
                onMotionDurationChange = { viewModel.setMotionPhotoDuration(it) },
                onLocationEnabledChange = { enabled ->
                    if (enabled) {
                        requestLocation()
                    } else {
                        viewModel.setLocationEnabled(false)
                    }
                },
            )
        }
    }
}

/**
 * The settings form itself, stateless: every value is passed in and every
 * change is reported through a callback, so the screen renders identically
 * from the ViewModel (in [SettingsPage]) or from literal fixtures (the
 * `src/screenshotTest` capture for `Route.Settings`). All side-effectful
 * plumbing — the location-permission request, the folder picker, the
 * audio-device callback, the deferred-recording note and the foreground
 * route — stays in [SettingsPage]; this composable only lays out the rows.
 */
@Composable
internal fun CameraSettingsContent(
    saveTarget: SaveTarget,
    videoCodec: VideoCodec,
    audioInputDevice: AudioInputDeviceSelection,
    audioInputDeviceOptions: List<AudioInputDeviceOption>,
    mirrorFront: Boolean,
    photoFormat: PhotoFormat,
    noiseReductionEnabled: Boolean,
    edgeSharpeningEnabled: Boolean,
    motionPhotoDuration: MotionPhotoDuration,
    motionPhotoBlockedByAvif: Boolean,
    locationEnabled: Boolean,
    onChooseFolder: () -> Unit,
    onResetSaveLocation: () -> Unit,
    onVideoCodecChange: (VideoCodec) -> Unit,
    onAudioInputDeviceChange: (AudioInputDeviceSelection) -> Unit,
    onMirrorFrontChange: (Boolean) -> Unit,
    onPhotoFormatChange: (PhotoFormat) -> Unit,
    onNoiseReductionChange: (Boolean) -> Unit,
    onEdgeSharpeningChange: (Boolean) -> Unit,
    onMotionDurationChange: (MotionPhotoDuration) -> Unit,
    onLocationEnabledChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        SaveLocationSection(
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

        CameraPhotoFormatSettings(
            photoFormat = photoFormat,
            onPhotoFormatChange = onPhotoFormatChange,
        )

        CameraPostProcessingSettings(
            noiseReductionEnabled = noiseReductionEnabled,
            edgeSharpeningEnabled = edgeSharpeningEnabled,
            motionPhotoDuration = motionPhotoDuration,
            motionPhotoBlockedByAvif = motionPhotoBlockedByAvif,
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

@Composable
private fun SaveLocationSection(
    saveTarget: SaveTarget,
    onChooseFolder: () -> Unit,
    onReset: () -> Unit,
) {
    val context = LocalContext.current
    var folderName by remember { mutableStateOf<String?>(null) }
    val treeUri = (saveTarget as? SaveTarget.SafTree)?.treeUri
    LaunchedEffect(treeUri) {
        folderName = treeUri?.let {
            runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    SafDocuments.displayName(context.contentResolver, it)
                }
            }.getOrNull()
        }
    }
    SettingsSection(title = stringResource(R.string.settings_save_location)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                IconFolder()
                Text(
                    folderName ?: stringResource(R.string.settings_save_location_default),
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 12.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = onChooseFolder,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 4.dp),
                ) {
                    Text(stringResource(R.string.settings_save_location_choose))
                }
                TextButton(
                    onClick = onReset,
                    enabled = treeUri != null,
                    modifier = Modifier.padding(start = 4.dp),
                ) {
                    Text(stringResource(R.string.settings_save_location_reset))
                }
            }
        }
    }
}
