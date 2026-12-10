package com.vayunmathur.securemail

import android.content.Intent
import android.os.Bundle
import com.vayunmathur.securemail.platform.FormFactor
import com.vayunmathur.securemail.platform.IntentState
import com.vayunmathur.securemail.sync.WearSecureMailSync
import com.vayunmathur.securemail.ui.WearMainActivity

import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import com.vayunmathur.library.ui.MaFragmentActivity
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneContract
import com.vayunmathur.library.xr.ui.SpatialAppHost
import com.vayunmathur.securemail.domain.mail.AddressValidator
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

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: android.content.Intent?) {
        if (intent == null) return
        val wearOpenId = intent.getStringExtra(OpenOnPhoneContract.EXTRA_ENTITY_ID)
        if (!wearOpenId.isNullOrBlank()) {
            IntentState.navigationRoute = Route.Reader(wearOpenId)
            return
        }
        if (intent.action == android.content.Intent.ACTION_SEND ||
            intent.action == android.content.Intent.ACTION_SENDTO
        ) {
            val mailto = if (intent.action == android.content.Intent.ACTION_SENDTO &&
                intent.data?.scheme.equals("mailto", ignoreCase = true)
            ) {
                AddressValidator.parseMailto(intent.data.toString())
            } else {
                AddressValidator.MailtoParts()
            }
            val extraTo = intent.getStringArrayExtra(android.content.Intent.EXTRA_EMAIL)
                ?.joinToString(", ").orEmpty()
            val extraCc = intent.getStringArrayExtra(android.content.Intent.EXTRA_CC)
                ?.joinToString(", ").orEmpty()
            val extraBcc = intent.getStringArrayExtra(android.content.Intent.EXTRA_BCC)
                ?.joinToString(", ").orEmpty()
            val to = listOf(mailto.to, extraTo).filter { it.isNotBlank() }.joinToString(", ")
            val cc = listOf(mailto.cc, extraCc).filter { it.isNotBlank() }.joinToString(", ")
            val bcc = listOf(mailto.bcc, extraBcc).filter { it.isNotBlank() }.joinToString(", ")
            val subject = intent.getStringExtra(android.content.Intent.EXTRA_SUBJECT)
                ?.takeIf { it.isNotBlank() } ?: mailto.subject
            val body = intent.getStringExtra(android.content.Intent.EXTRA_TEXT)
                ?.takeIf { it.isNotBlank() } ?: mailto.body
            IntentState.navigationRoute = Route.Composer(
                to = to,
                cc = cc,
                bcc = bcc,
                subject = subject,
                body = body,
            )
        }
    }
}
