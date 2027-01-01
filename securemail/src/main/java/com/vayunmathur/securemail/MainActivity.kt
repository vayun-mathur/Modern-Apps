package com.vayunmathur.securemail

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import com.vayunmathur.library.ui.MaFragmentActivity
import com.vayunmathur.library.xr.ui.SpatialAppHost
import com.vayunmathur.securemail.intents.SecureMailIntentContract
import com.vayunmathur.securemail.platform.FormFactor
import com.vayunmathur.securemail.platform.IntentState
import com.vayunmathur.securemail.platform.MailViewModel
import com.vayunmathur.securemail.service.MailSocketService
import com.vayunmathur.securemail.sync.WearSecureMailSync
import com.vayunmathur.securemail.ui.WearMainActivity

/**
 * SecureMail entry point. A [MaFragmentActivity] (not plain MaActivity) because
 * unlocking the PGP private key needs a fragment host for the biometric prompt.
 * Composition is deferred until the key gate succeeds.
 */
class MainActivity : MaFragmentActivity() {
    override val autoSetContent: Boolean = false
    override val hideOverlayWindows: Boolean = true
    override val hideRecentsScreenshot: Boolean = true

    /** True on a watch, where this activity only forwards to [WearMainActivity] (no key unlock). */
    private var routedToWear = false

    override fun onCreate(savedInstanceState: Bundle?) {
        routedToWear = FormFactor.isWatch(this)
        super.onCreate(savedInstanceState)
        if (routedToWear) {
            try {
                startActivity(Intent(this, WearMainActivity::class.java))
            } catch (e: ActivityNotFoundException) {
                Log.status(TAG, "WearMainActivity unavailable", e)
            }
            finish()
        }
    }

    private val viewModel: MailViewModel by viewModels()

    override fun onCreateBeforeContent() {
        if (routedToWear) return
        // mail.maemail.org is a pinned first-party host; WKD/VKS lookups for
        // arbitrary external domains ride the platform trust store instead.
        NetworkClient.init(this, TrustBundle.FIRST_PARTY)
        WearSecureMailSync.get(this).start()
        handleIntent(intent)
        viewModel.unlockIfReady(
            activity = this,
            onUnlocked = {
                MailSocketService.start(this)
                showContent()
            },
            onLocked = {
                // Stay on the lock screen: composition waits for the key gate.
                showContent()
            },
        )
    }

    @Composable
    override fun Content() {
        if (routedToWear) return
        val route = IntentState.navigationRoute
        val ready = viewModel.state.onboarded && !viewModel.state.locked
        // XR: spatial panel on headsets, direct render everywhere else.
        SpatialAppHost {
            Navigation(
                viewModel,
                initialRoute = if (ready) route else null,
                onConsumeInitialRoute = { IntentState.navigationRoute = null },
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        SecureMailIntentContract.parseMainIntent(intent)?.let { route ->
            IntentState.navigationRoute = route
        }
    }

    private companion object {
        const val TAG = "MainActivity"
    }
}
