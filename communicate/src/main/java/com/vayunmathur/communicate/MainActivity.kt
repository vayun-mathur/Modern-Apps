package com.vayunmathur.communicate

import android.app.PictureInPictureParams
import android.content.Intent
import android.os.Bundle
import android.util.Rational
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.vayunmathur.communicate.data.call.InAppCallPhase
import com.vayunmathur.communicate.data.call.InAppCallRegistry
import com.vayunmathur.communicate.data.call.WebRtcProcessClient
import com.vayunmathur.communicate.intents.DeepLink
import com.vayunmathur.communicate.intents.DeepLinks
import com.vayunmathur.communicate.ui.FormFactor
import com.vayunmathur.communicate.ui.WearMainActivity
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.util.OfflineAware
import com.vayunmathur.library.xr.ui.SpatialAppHost

/**
 * Sole launcher entry of the single merged Communicate APK. On a watch
 * (the `android.hardware.type.watch` system feature, see [FormFactor])
 * it hands off to [WearMainActivity] and finishes before any phone state
 * (phone sync, deep links, PiP) is touched; on a phone it hosts the
 * navigation, deep links and line setup.
 */
class MainActivity : MaActivity() {
    /** True on a watch, where this activity only forwards to [WearMainActivity]. */
    private var routedToWear = false

    override fun onCreate(savedInstanceState: Bundle?) {
        routedToWear = FormFactor.isWatch(this)
        super.onCreate(savedInstanceState)
        if (routedToWear) {
            runCatching { startActivity(Intent(this, WearMainActivity::class.java)) }
                .onFailure { Log.error("MainActivity", "Failed to launch WearMainActivity", it) }
            finish()
        }
    }

    /** The deep link the app was opened with, or the most recent one delivered to a running instance. */
    private var pendingDeepLink by mutableStateOf<DeepLink?>(null)

    override fun onCreateBeforeContent() {
        if (routedToWear) return
        // Pin HTTP TLS to STANDARD (covers Google Voice, WhatsApp, and Signal roots);
        // carrier RCS file-transfer endpoints opt into system trust per request.
        NetworkClient.init(applicationContext, TrustBundle.STANDARD)
        WebRtcProcessClient.init(applicationContext)
        pendingDeepLink = DeepLinks.parse(intent)
        // Wear companion sync over the Watch conduit client lives and dies
        // with this process (no system wakeup); the watch reads its cached
        // snapshot offline. No Bluetooth prompt here: the Watch app owns
        // the conduit link and its permission.
        com.vayunmathur.communicate.data.WearCommunicateSync.get(this).start()
    }

    @Composable
    override fun Content() {
        // On a watch this activity is finishing towards WearMainActivity;
        // compose nothing (and touch no phone state) in the meantime.
        if (routedToWear) return
        OfflineAware {
            // XR: spatial panel on headsets, direct render everywhere else.
            SpatialAppHost {
                Navigation(
                    initialDeepLink = pendingDeepLink,
                    onDeepLinkConsumed = { pendingDeepLink = null },
                )
            }
        }
    }

    /**
     * A deep link that arrived while the activity was already running. Held in state so the composition picks
     * it up, rather than being lost — the app declared `sms:`/`tel:` filters for a long time and ignored them.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingDeepLink = DeepLinks.parse(intent)
    }

    /**
     * Shrink a video call into picture-in-picture when leaving the app, so the far end stays visible.
     *
     * Only for video: an audio call has nothing to show, and the ongoing-call notification already covers it.
     */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (routedToWear) return
        val call = InAppCallRegistry.state.value
        val videoActive = call.remoteVideoEnabled || call.localVideoEnabled
        if (!videoActive || call.phase == InAppCallPhase.Idle || call.phase == InAppCallPhase.Ended) return
        runCatching {
            enterPictureInPictureMode(
                PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(PORTRAIT_WIDTH, PORTRAIT_HEIGHT))
                    .setAutoEnterEnabled(true)
                    .setSourceRectHint(
                        android.graphics.Rect().also { window.decorView.getGlobalVisibleRect(it) },
                    )
                    .build(),
            )
        }
    }

    /** Splash aspect-ratio constants. */
    companion object {
        private const val PORTRAIT_WIDTH = 9
        private const val PORTRAIT_HEIGHT = 16
    }
}
