package com.vayunmathur.web

import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.image.ImageLoader
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.util.OfflineAware
import com.vayunmathur.library.xr.ui.SpatialAppHost
import com.vayunmathur.web.data.FaviconStore
import com.vayunmathur.library.image.fetchers.HttpImageFetcher
import com.vayunmathur.web.data.TabThumbnailStore
import com.vayunmathur.web.data.WebPrefs
import com.vayunmathur.web.data.WebRepository
import com.vayunmathur.web.intents.extractMainExternalUrl
import com.vayunmathur.web.intents.parseMainIntent
import com.vayunmathur.web.platform.shields.ShieldsEngine
import com.vayunmathur.web.platform.shields.ShieldsServiceWorkerClient
import com.vayunmathur.web.platform.WebViewModel
import com.vayunmathur.web.platform.WebViewModelFactory
import com.vayunmathur.web.platform.externalIntentUrl
import com.vayunmathur.web.ui.WebLoadingScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Main Activity: a ma activity implementation for main activity. */
class MainActivity : MaActivity() {

    private val readyState = mutableStateOf(false)
    private var factoryState by mutableStateOf<WebViewModelFactory?>(null)
    private val externalUrlState = mutableStateOf<String?>(null)

    override fun onCreateBeforeContent() {
        // SYSTEM permissive browser: any host + user CAs for MITM debug/corp proxies (per user exception)
        NetworkClient.init(this, TrustBundle.SYSTEM)
        // Search-result thumbnails and PWA icons load over HTTP(S) through the
        // shared image pipeline; the fetch function is built here from
        // NetworkClient so no library-to-library edge is needed (#884).
        ImageLoader.setDefault(
            ImageLoader.Builder(this)
                .remote { data, _ -> HttpImageFetcher.fetch(data, NetworkClient::getBytes) }
                .build(),
        )
        // Parses ~8 MB of filter lists off the main thread. Shields fail open until it lands.
        lifecycleScope.launch(Dispatchers.IO) { ShieldsEngine.load(applicationContext) }
        // Before any WebView exists: service-worker fetches bypass the WebViewClient entirely.
        ShieldsServiceWorkerClient.registerOnce(applicationContext)

        TabThumbnailStore.init(applicationContext)
        FaviconStore.init(applicationContext)

        // Each task (window) carries its own validated window id + incognito flag for an independent tab set.
        val launchRequest = parseMainIntent(intent)

        // Reap tab-sets left behind by windows the user has since closed (swiped from Recents).
        pruneClosedWindowTabs()

        lifecycleScope.launch(Dispatchers.IO) {
            runCatching {
                val repository = WebRepository.get(applicationContext)
                val initialShields = runCatching { repository.shields.all() }
                    .onFailure { e ->
                        if (e is CancellationException) throw e
                        Log.error("MainActivity", "initial shield settings read failed", e)
                    }
                    .getOrDefault(emptyList())
                val factory = WebViewModelFactory(
                    repository = repository,
                    context = applicationContext,
                    windowId = launchRequest.windowId,
                    incognito = launchRequest.incognito,
                    initialShieldSettings = initialShields,
                )
                withContext(Dispatchers.Main) {
                    factoryState = factory
                    readyState.value = true
                    if (externalUrlState.value == null) handleIntentUrl(intent)
                }
            }.onFailure { e ->
                if (e is CancellationException) throw e
                Log.error("MainActivity", "startup repository init failed", e)
            }
        }
    }

    @Composable
    override fun Content() {
        OfflineAware {
            Box(Modifier.fillMaxSize()) {
                val factory = factoryState
                if (!readyState.value || factory == null) {
                    WebLoadingScreen()
                } else {
                    AppRoot(factory, externalUrlState.value) {
                        externalUrlState.value = null
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntentUrl(intent)
    }

    @Composable
    private fun AppRoot(
        factory: WebViewModelFactory,
        pendingExternalUrl: String?,
        onExternalUrlConsumed: () -> Unit,
    ) {
        val viewModel: WebViewModel = viewModel(factory = factory)
        LaunchedEffect(pendingExternalUrl) {
            if (pendingExternalUrl != null) {
                viewModel.externalIntentUrl(pendingExternalUrl)
                onExternalUrlConsumed()
            }
        }
        // XR: spatial panel on headsets, direct render everywhere else.
        SpatialAppHost {
            Navigation(viewModel)
        }
    }

    private fun handleIntentUrl(intent: Intent?) {
        val url = extractMainExternalUrl(intent) ?: return
        externalUrlState.value = url
    }

    /**
     * Removes persisted tab-sets whose window is no longer a live task. Each non-incognito window
     * stores its tabs under keys suffixed with its window id (see [WebViewModel]); when the user
     * swipes a window out of Recents those keys would otherwise linger forever.
     */
    private fun pruneClosedWindowTabs() {
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching {
                val am = getSystemService(ACTIVITY_SERVICE) as? android.app.ActivityManager ?: return@launch
                val liveWindowIds = am.appTasks.mapNotNull { task ->
                    val base = runCatching { task.taskInfo?.baseIntent }.getOrNull()
                    base?.getStringExtra(EXTRA_WINDOW_ID)
                        ?: base?.data?.takeIf { it.scheme == "web-window" }?.host
                }.toSet()

                val liveTabIds = WebPrefs.pruneClosedWindows(applicationContext, liveWindowIds)
                TabThumbnailStore.retainOnly(liveTabIds)
            }.onFailure { e ->
                if (e is CancellationException) throw e
                Log.error("MainActivity", "pruneClosedWindowTabs failed", e)
            }
        }
    }

    /** Shared constants and helpers for MainActivity. */
    companion object {
        const val EXTRA_WINDOW_ID = "com.vayunmathur.web.WINDOW_ID"
        const val EXTRA_INCOGNITO = "com.vayunmathur.web.INCOGNITO"
    }
}
