package com.vayunmathur.securemail

import android.content.Intent
import android.os.Bundle
import com.vayunmathur.securemail.platform.FormFactor
import com.vayunmathur.securemail.platform.IntentState
import com.vayunmathur.securemail.sync.WearSecureMailSync
import com.vayunmathur.securemail.ui.WearMainActivity

import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import com.vayunmathur.library.ui.MaFragmentActivity
import com.vayunmathur.library.xr.ui.SpatialAppHost
import com.vayunmathur.securemail.platform.MailViewModel
import com.vayunmathur.securemail.service.MailSocketService

/**
 * SecureMail entry point. A [MaFragmentActivity] (not plain MaActivity) because
 * unlocking the PGP private key needs a fragment host for the biometric prompt.
 * Composition is deferred until the key gate succeeds.
 */
class MainActivity : MaFragmentActivity() {

    override val autoSetContent: Boolean = false

    /** True on a watch, where this activity only forwards to [WearMainActivity] (no key unlock). */
    private var routedToWear = false

    override fun onCreate(savedInstanceState: Bundle?) {
        routedToWear = FormFactor.isWatch(this)
        super.onCreate(savedInstanceState)
        if (routedToWear) {
            startActivity(Intent(this, WearMainActivity::class.java))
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
        LaunchedEffect(route) { IntentState.navigationRoute = null }
        // XR: spatial panel on headsets, direct render everywhere else.
        SpatialAppHost {
            Navigation(viewModel, initialRoute = route)
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: android.content.Intent?) {
        if (intent == null) return
        val shared = intent.getStringExtra(android.content.Intent.EXTRA_TEXT)
        val to = if (intent.action == android.content.Intent.ACTION_SENDTO) {
            intent.data?.schemeSpecificPart ?: ""
        } else {
            ""
        }
        if (intent.action == android.content.Intent.ACTION_SEND ||
            intent.action == android.content.Intent.ACTION_SENDTO
        ) {
            IntentState.navigationRoute = Route.Composer(
                to = to,
                subject = intent.getStringExtra(android.content.Intent.EXTRA_SUBJECT) ?: "",
                body = shared ?: "",
            )
        }
    }
}
