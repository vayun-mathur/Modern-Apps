package com.vayunmathur.appstore

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vayunmathur.appstore.data.AppStoreDatabaseRepository
import com.vayunmathur.appstore.data.ExternalLinks
import com.vayunmathur.appstore.data.ParsedExternalLink
import com.vayunmathur.appstore.data.UpdateCheckWorker
import com.vayunmathur.appstore.platform.AppStoreViewModel
import com.vayunmathur.appstore.platform.AppStoreViewModelFactory
import com.vayunmathur.appstore.platform.FormFactor
import com.vayunmathur.appstore.ui.AppRoot
import com.vayunmathur.appstore.ui.WearMainActivity
import com.vayunmathur.library.image.ImageLoader
import com.vayunmathur.library.image.fetchers.HttpImageFetcher
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.util.OfflineAware
import com.vayunmathur.library.xr.ui.SpatialAppHost

/**
 * Sole phone/TV launcher entry of the single merged App Store APK. On a watch
 * (the `android.hardware.type.watch` system feature, see [FormFactor]) it hands
 * off to [WearMainActivity] and finishes before any phone state (catalog Room
 * database, update-check scheduling, network/image setup) is touched; on a
 * phone or TV it wires the store UI, navigation and catalog startup.
 */
class MainActivity : MaActivity() {
    /** True on a watch, where this activity only forwards to [WearMainActivity]. */
    private var routedToWear = false

    override fun onCreate(savedInstanceState: Bundle?) {
        routedToWear = FormFactor.isWatch(this)
        super.onCreate(savedInstanceState)
        if (routedToWear) {
            try {
                startActivity(Intent(this, WearMainActivity::class.java))
            } catch (expected: ActivityNotFoundException) {
                Log.error("MainActivity", "Failed to launch WearMainActivity", expected)
            }
            finish()
        }
    }

    private var factoryState by mutableStateOf<AppStoreViewModelFactory?>(null)

    /** Deep link from a `market://`/listing URL or a Settings store link we were launched with. */
    private var externalLink by mutableStateOf<ParsedExternalLink?>(null)

    private var vmRef: AppStoreViewModel? = null

    override fun onCreateBeforeContent() {
        if (routedToWear) return
        // STANDARD covers opt-in Play Store (play.google.com / android.clients.google.com / auroraoss.com)
        // without full system ~140 roots; all first-party static.maproj.org repos and mirrors use
        // TrustBundle.FIRST_PARTY directly.
        // Wear sync runs over the Watch conduit client: no Bluetooth
        // prompt here — prompting is the Watch app's job.
        NetworkClient.init(this, TrustBundle.STANDARD)
        UpdateCheckWorker.schedule(this)
        // Listing artwork (iconUrl) loads over HTTP(S) through the shared image
        // pipeline; the fetch function is built here from NetworkClient so no
        // library-to-library edge is needed (#884).
        ImageLoader.setDefault(
            ImageLoader
                .Builder(this)
                .remote { data, _ -> HttpImageFetcher.fetch(data, NetworkClient::getBytes) }
                .build(),
        )

        val repository = AppStoreDatabaseRepository.get(this)
        factoryState = AppStoreViewModelFactory(applicationContext, repository.database)
        handleIntentUrl(intent)
    }

    @Composable
    override fun Content() {
        // On a watch this activity is finishing towards WearMainActivity;
        // compose nothing (and touch no phone state) in the meantime.
        if (routedToWear) return
        OfflineAware {
            val factory = factoryState
            if (factory == null) {
                Box(Modifier.fillMaxSize())
            } else {
                val vm: AppStoreViewModel = viewModel(factory = factory)
                vmRef = vm
                // XR: spatial panel on headsets, direct render everywhere
                // else. Phone root only: the watch forward above returns
                // before this, and TV has its own TvMainActivity.
                SpatialAppHost {
                    AppRoot(vm, externalLink) { externalLink = null }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Catch installs and uninstalls that completed in the system dialog.
        vmRef?.refreshInstalled()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntentUrl(intent)
    }

    private fun handleIntentUrl(intent: Intent?) {
        // Settings' Store > "App details" link (ACTION_SHOW_APP_INFO) names
        // the package in EXTRA_PACKAGE_NAME and carries no data URI, so it
        // is read first; every listing-URL form names it in the data URI.
        val link =
            if (intent?.action == Intent.ACTION_SHOW_APP_INFO) {
                ExternalLinks
                    .parseShowAppInfoPackage(intent.getStringExtra(Intent.EXTRA_PACKAGE_NAME))
                    ?.let { ParsedExternalLink(packageName = it) }
            } else {
                null
            } ?: ExternalLinks.parseExternalLink(intent?.dataString)
        if (link != null) externalLink = link
    }
}
