package com.vayunmathur.camera.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.vayunmathur.camera.data.WearCameraStore
import com.vayunmathur.camera.domain.WearWatchScreen
import com.vayunmathur.camera.domain.wearWatchScreen
import com.vayunmathur.camera.sync.WearLinkBridge
import com.vayunmathur.library.wearlink.WearShellActivity
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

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
 * preview request is retried while on [WearRoute.Viewfinder] in STARTED
 * with no frame held so a stream that recovers displays promptly.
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
        val lifecycleOwner = LocalLifecycleOwner.current
        val connected by store.linkConnected.collectAsState()
        val state by store.state.collectAsState()
        val hasLiveFrame by remember(store) {
            store.previewJpeg.map { it != null }.distinctUntilChanged()
        }.collectAsState(initial = store.previewJpeg.value != null)
        val awaitingSince by store.awaitingPreviewSinceMillis.collectAsState()

        // Pressing/swiping back from Viewfinder finishes the watch activity
        // cleanly instead of popping onto OpenOnPhone while the phone is
        // still open and streaming.
        BackHandler(enabled = route == WearRoute.Viewfinder) {
            WearLinkBridge.stopPreview(context)
            finish()
        }

        // Entering STARTED after being stopped earns a fresh wait window for
        // the re-requested stream so waking the watch never kicks back to
        // OpenOnPhone immediately.
        LaunchedEffect(lifecycleOwner) {
            lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                store.refreshAwaitingOnResume()
                awaitCancellation()
            }
        }

        // The frame-liveness decision is time-based: tick only while STARTED
        // and linked with an open phone so the timeout fires without waking
        // the CPU while stopped.
        var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(lifecycleOwner, connected, state.phoneOpen, hasLiveFrame, awaitingSince) {
            if (!connected || !state.phoneOpen) return@LaunchedEffect
            lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    nowMillis = System.currentTimeMillis()
                    delay(TICK_MS)
                    nowMillis = System.currentTimeMillis()
                }
            }
        }

        // Retry PREVIEW_START only while on Viewfinder AND STARTED with no
        // frame held: never keep streaming while backgrounded or stranded on
        // OpenOnPhone.
        LaunchedEffect(lifecycleOwner, route, connected, state.phoneOpen, hasLiveFrame) {
            if (route != WearRoute.Viewfinder || !connected || !state.phoneOpen || hasLiveFrame) {
                return@LaunchedEffect
            }
            lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    WearLinkBridge.startPreview(context)
                    delay(PREVIEW_RETRY_MS)
                }
            }
        }

        val lastFrameAt = store.lastPreviewFrameAtMillis.value
        val target =
            when (
                wearWatchScreen(
                    linkConnected = connected,
                    state = state,
                    hasLiveFrame = hasLiveFrame,
                    frameAgeMillis = lastFrameAt?.let { nowMillis - it },
                    awaitingAgeMillis = awaitingSince?.let { nowMillis - it },
                )
            ) {
                WearWatchScreen.OpenOnPhone -> WearRoute.OpenOnPhone
                WearWatchScreen.Viewfinder -> WearRoute.Viewfinder
            }
        LaunchedEffect(target, route) {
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
