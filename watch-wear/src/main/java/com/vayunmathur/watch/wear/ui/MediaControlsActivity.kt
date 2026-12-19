package com.vayunmathur.watch.wear.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.core.view.ViewConfigurationCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.TimeText
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlOp
import com.vayunmathur.library.wearlink.mediacontrols.MediaOpKind
import com.vayunmathur.watch.wear.domain.RotaryVolumeAccumulator
import com.vayunmathur.watch.wear.intents.WatchWearEntryIntents
import com.vayunmathur.watch.wear.platform.MediaControlsNotifier
import com.vayunmathur.watch.wear.service.MediaControlsBridge

/**
 * Separate media-controls activity: the launcher entry and the
 * ongoing-notification tap target. The conduit status activity
 * ([WearMainActivity]) is untouched and shows only its own screen.
 *
 * Rotary crown scroll adjusts phone volume on Now Playing (handled by Compose
 * rotary focus with an [onGenericMotionEvent] fallback when Compose does not
 * hold focus) and scrolls the Other players list while that sub-screen is open.
 */
class MediaControlsActivity : ComponentActivity() {
    private val windowFocusTick = mutableIntStateOf(0)
    private var isOtherPlayersOpen = false
    private val fallbackRotaryAccumulator by lazy {
        RotaryVolumeAccumulator(detentPx = ROTARY_DETENT_DP * resources.displayMetrics.density)
    }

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
                var otherPlayersOpen by remember { mutableStateOf(false) }
                Scaffold(
                    timeText = { if (!otherPlayersOpen) TimeText() },
                ) {
                    val state by MediaControlsBridge.state.collectAsState()
                    val lifecycleOwner = LocalLifecycleOwner.current
                    var resumeFocusTick by remember { mutableIntStateOf(0) }
                    DisposableEffect(lifecycleOwner) {
                        val observer =
                            LifecycleEventObserver { _, event ->
                                if (event == Lifecycle.Event.ON_RESUME) {
                                    resumeFocusTick++
                                }
                            }
                        lifecycleOwner.lifecycle.addObserver(observer)
                        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                    }
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colors.background),
                    ) {
                        MediaControlsContent(
                            state = state,
                            onOp = MediaControlsBridge::sendOp,
                            focusRequestTick = resumeFocusTick + windowFocusTick.intValue,
                            showMoreTimeText = true,
                            onOtherPlayersOpenChanged = { open ->
                                otherPlayersOpen = open
                                isOtherPlayersOpen = open
                                fallbackRotaryAccumulator.reset()
                            },
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        MediaControlsBridge.start(this)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            windowFocusTick.intValue++
        }
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (!isOtherPlayersOpen &&
            event.action == MotionEvent.ACTION_SCROLL &&
            event.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)
        ) {
            val scrollFactor =
                ViewConfigurationCompat.getScaledVerticalScrollFactor(
                    ViewConfiguration.get(this),
                    this,
                )
            val volumeDelta =
                fallbackRotaryAccumulator.onAxisScroll(
                    axisScroll = event.getAxisValue(MotionEvent.AXIS_SCROLL),
                    verticalScrollFactorPx = scrollFactor,
                )
            if (volumeDelta != 0) {
                window.decorView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                MediaControlsBridge.sendOp(
                    MediaControlOp(
                        MediaOpKind.ADJUST_VOLUME,
                        volumeDelta = volumeDelta,
                    ),
                )
            }
            return true
        }
        return super.onGenericMotionEvent(event)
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
    }
}
