package com.vayunmathur.auto.ui

import android.app.Activity
import android.media.projection.MediaProjectionManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vayunmathur.auto.R
import com.vayunmathur.auto.platform.MusicCapturePrefs
import com.vayunmathur.auto.service.MusicCaptureService
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberMessenger

/**
 * Gates car music on two switches: the in-app consent and the system
 * media-projection grant. Both must be on before phone audio reaches the head
 * unit on ch5; either off means fail-closed silence. Denials report on the
 * shared snackbar host -- never a Toast.
 */
@Composable
fun MusicCaptureCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val messenger = rememberMessenger()
    val deniedMessage = stringResource(R.string.music_capture_denied)
    var consented by rememberSaveable { mutableStateOf(MusicCapturePrefs.isMusicCaptureConsented(context)) }
    var granted by rememberSaveable { mutableStateOf(MusicCaptureGrant.hasGrant()) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    consented = MusicCapturePrefs.isMusicCaptureConsented(context)
                    granted = MusicCaptureGrant.hasGrant()
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val projectionLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) { result ->
            val data = result.data
            if (result.resultCode == Activity.RESULT_OK && data != null) {
                MusicCaptureGrant.storeResult(result.resultCode, data)
                granted = true
                MusicCaptureService.startIfGranted(context)
            } else {
                messenger.show(deniedMessage)
                granted = false
            }
        }
    MusicCaptureCard(
        consented = consented,
        granted = granted,
        onConsentedChange = {
            consented = it
            MusicCapturePrefs.setMusicCaptureConsented(context, it)
            if (it) {
                MusicCaptureService.startIfGranted(context)
            } else {
                MusicCaptureService.stop(context)
            }
        },
        onRequestGrant = {
            val manager = context.getSystemService(MediaProjectionManager::class.java)
            if (manager == null) {
                Log.status(TAG, "MediaProjectionManager unavailable")
                messenger.show(deniedMessage)
            } else {
                runCatching {
                    projectionLauncher.launch(manager.createScreenCaptureIntent())
                }.onFailure { err ->
                    Log.status(TAG, "could not launch screen capture consent", err)
                    messenger.show(deniedMessage)
                }
            }
        },
        modifier = modifier,
    )
}

/** Stateless music-capture consent card for direct rendering and screenshot previews. */
@Composable
fun MusicCaptureCard(
    consented: Boolean,
    granted: Boolean,
    onConsentedChange: (Boolean) -> Unit,
    onRequestGrant: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 8.dp)) {
            SettingsSection(title = stringResource(R.string.music_capture_headline)) {
                SettingsSwitchRow(
                    title = stringResource(R.string.music_capture_consent),
                    checked = consented,
                    onCheckedChange = onConsentedChange,
                    supportingText =
                        stringResource(
                            if (consented) {
                                R.string.music_capture_consent_on
                            } else {
                                R.string.music_capture_consent_off
                            },
                        ),
                )
                ListItem(
                    headlineContent = {
                        Text(
                            stringResource(R.string.music_capture_projection),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    supportingContent = {
                        Text(
                            stringResource(
                                if (granted) {
                                    R.string.music_capture_projection_granted
                                } else {
                                    R.string.music_capture_projection_missing
                                },
                            ),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    },
                    trailingContent = {
                        if (!granted) {
                            Button(
                                onClick = onRequestGrant,
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            ) {
                                Text(stringResource(R.string.mic_allow))
                            }
                        }
                    },
                )
            }
        }
    }
}

private const val TAG = "MaAuto.MusicCaptureCard"
