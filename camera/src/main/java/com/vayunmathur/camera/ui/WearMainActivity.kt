package com.vayunmathur.camera.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.camera.data.WearCameraStore
import com.vayunmathur.camera.domain.WearWatchScreen
import com.vayunmathur.camera.domain.wearWatchScreen
import com.vayunmathur.camera.sync.WearLinkBridge
import com.vayunmathur.library.wearlink.WearShellActivity
import kotlinx.coroutines.delay

/**
 * Camera watch companion entry: while the phone Camera app is not open
 * the watch shows a single "Open in phone" button; once the phone app is
 * open it shows only the live viewfinder streamed from the phone camera
 * plus one mode-themed capture button. The watch has no camera of its
 * own. Screen changes travel through [WearRoute], driven by the mirrored
 * `phoneOpen` state plus frame liveness (see `wearWatchScreen`): a
 * `phoneOpen` whose frames never arrive — a stale conduit replay, a lost
 * preview request, a stalled stream — falls back to the open-on-phone
 * button after a short window instead of waiting forever, and the
 * preview request is retried while no frame is held so a stream that
 * recovers routes back to the viewfinder on its own.
 */
class WearMainActivity : WearShellActivity<WearRoute, WearCameraStore>(WearRoute.OpenOnPhone) {
    // No Bluetooth prompt here: the Watch app owns the conduit link
    // and its permission. With the Watch app absent the bridge stays
    // NotInstalled/Unavailable and the watch keeps its open-on-phone
    // button; the watch camera remote never opens a local camera.
    override fun createStore() = WearCameraStore.get().also { WearLinkBridge.get(this) }

    @Composable
    override fun Screen(
        route: WearRoute,
        navigate: (WearRoute) -> Unit,
    ) {
        val context = LocalContext.current
        val connected by store.linkConnected.collectAsState()
        val state by store.state.collectAsState()
        val previewJpeg by store.previewJpeg.collectAsState()
        val lastFrameAt by store.lastPreviewFrameAtMillis.collectAsState()
        val awaitingSince by store.awaitingPreviewSinceMillis.collectAsState()

        // The frame-liveness decision is time-based: tick while it can
        // still change so the timeout fires without any state change.
        var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(connected, state.phoneOpen, previewJpeg, awaitingSince) {
            while (connected && state.phoneOpen) {
                nowMillis = System.currentTimeMillis()
                delay(TICK_MS)
                nowMillis = System.currentTimeMillis()
            }
        }

        // Ask for the stream, and keep asking while no frame is held: a
        // preview request lost to a stale state replay or a link edge is
        // retried instead of leaving the watch waiting on one send.
        LaunchedEffect(connected, state.phoneOpen, previewJpeg) {
            if (connected && state.phoneOpen && previewJpeg == null) {
                while (true) {
                    WearLinkBridge.startPreview(context)
                    delay(PREVIEW_RETRY_MS)
                }
            }
        }

        val target =
            when (
                wearWatchScreen(
                    linkConnected = connected,
                    state = state,
                    hasLiveFrame = previewJpeg != null,
                    frameAgeMillis = lastFrameAt?.let { nowMillis - it },
                    awaitingAgeMillis = awaitingSince?.let { nowMillis - it },
                )
            ) {
                WearWatchScreen.OpenOnPhone -> WearRoute.OpenOnPhone
                WearWatchScreen.Viewfinder -> WearRoute.Viewfinder
            }
        LaunchedEffect(target) {
            if (target != route) navigate(target)
        }
        when (route) {
            WearRoute.OpenOnPhone -> WearOpenOnPhoneScreen()
            WearRoute.Viewfinder -> WearViewfinderScreen(store = store)
        }
    }

    private companion object {
        const val TICK_MS = 250L
        const val PREVIEW_RETRY_MS = 1_000L
    }
}
