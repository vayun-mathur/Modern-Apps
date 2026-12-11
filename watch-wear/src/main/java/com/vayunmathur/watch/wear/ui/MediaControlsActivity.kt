package com.vayunmathur.watch.wear.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.TimeText
import androidx.wear.compose.material.Vignette
import androidx.wear.compose.material.VignettePosition
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlOp
import com.vayunmathur.library.wearlink.mediacontrols.MediaOpKind
import com.vayunmathur.library.wearlink.mediacontrols.rotaryVolumeDelta
import com.vayunmathur.watch.wear.intents.WatchWearEntryIntents
import com.vayunmathur.watch.wear.platform.MediaControlsNotifier
import com.vayunmathur.watch.wear.service.MediaControlsBridge

/**
 * Separate media-controls activity: the launcher entry and the
 * ongoing-notification tap target. The conduit status activity
 * ([WearMainActivity]) is untouched and shows only its own screen.
 *
 * Rotary crown scroll adjusts phone volume (one detent, one step),
 * mirroring the stock app's rotary volume input.
 */
class MediaControlsActivity : ComponentActivity() {
    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                MediaControlsNotifier.update(this, MediaControlsBridge.state.value)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!WatchWearEntryIntents.isSupportedMediaControlsIntent(intent)) {
            Log.status(TAG, "Unexpected media controls launch action: ${intent?.action}")
        }
        if (savedInstanceState == null) {
            requestNotificationPermissionIfMissing()
        }
        MediaControlsBridge.start(this)
        setContent {
            MaterialTheme {
                Scaffold(
                    timeText = { TimeText() },
                    vignette = { Vignette(vignettePosition = VignettePosition.TopAndBottom) },
                ) {
                    val state by MediaControlsBridge.state.collectAsState()
                    val focusRequester = remember { FocusRequester() }
                    val lifecycleOwner = LocalLifecycleOwner.current
                    var focusRequestTick by remember { mutableIntStateOf(0) }
                    var rotaryAccumulator by remember { mutableFloatStateOf(0f) }
                    DisposableEffect(lifecycleOwner) {
                        val observer =
                            LifecycleEventObserver { _, event ->
                                if (event == Lifecycle.Event.ON_RESUME) {
                                    focusRequestTick++
                                }
                            }
                        lifecycleOwner.lifecycle.addObserver(observer)
                        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                    }
                    LaunchedEffect(focusRequestTick) {
                        try {
                            focusRequester.requestFocus()
                        } catch (e: IllegalStateException) {
                            Log.dev(TAG, "Rotary focus requester not yet attached", e)
                        }
                    }
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colors.background)
                                .focusRequester(focusRequester)
                                .focusable()
                                .onRotaryScrollEvent { event ->
                                    val delta = event.verticalScrollPixels
                                    if (delta == 0f) return@onRotaryScrollEvent false
                                    if ((delta > 0f && rotaryAccumulator < 0f) ||
                                        (delta < 0f && rotaryAccumulator > 0f)
                                    ) {
                                        rotaryAccumulator = 0f
                                    }
                                    rotaryAccumulator += delta
                                    val steps = (rotaryAccumulator / ROTARY_DETENT_PX).toInt()
                                    if (steps != 0) {
                                        rotaryAccumulator -= steps * ROTARY_DETENT_PX
                                        MediaControlsBridge.sendOp(
                                            MediaControlOp(
                                                MediaOpKind.ADJUST_VOLUME,
                                                volumeDelta = rotaryVolumeDelta(steps),
                                            ),
                                        )
                                    }
                                    true
                                },
                    ) {
                        MediaControlsContent(state = state, onOp = MediaControlsBridge::sendOp)
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        MediaControlsBridge.start(this)
    }

    private fun requestNotificationPermissionIfMissing() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            try {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } catch (e: ActivityNotFoundException) {
                Log.status(TAG, "Notification permission prompt unavailable", e)
            } catch (e: SecurityException) {
                Log.status(TAG, "Notification permission prompt denied", e)
            }
        }
    }

    private companion object {
        const val TAG = "MediaControlsActivity"
        const val ROTARY_DETENT_PX = 48f
    }
}
