package com.vayunmathur.web.platform

import android.app.ActivityManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.web.data.WebPrefs
import com.vayunmathur.web.intents.parsePwaIntent
import com.vayunmathur.web.platform.shields.ShieldsEngine
import com.vayunmathur.web.platform.shields.ShieldsServiceWorkerClient

/**
 * A pinned installed site, running in its own task with no browser chrome.
 *
 * The cleartext gate applies here as everywhere, but there is no local-network prompt: PWAs
 * install from https origins and have no omnibox, and the permission is app-wide so granting it
 * once in the browser covers them. The seam is a PWA installed from a LAN origin — it gets
 * blocked with no in-PWA way to grant.
 */
class PwaActivity : ComponentActivity() {

    /** Shared constants and helpers for PwaActivity. */
    companion object {
        const val EXTRA_URL = "pwa_url"
        const val EXTRA_TITLE = "pwa_title"

        /** TaskDescription.Builder exists from Android 13 (Tiramisu). */
        private const val MIN_SDK_TASK_DESCRIPTION_BUILDER = 33
    }

    private val initialUrlState = mutableStateOf<String?>(null)
    private val titleState = mutableStateOf<String?>(null)
    private val acceptThirdPartyCookiesState = mutableStateOf<Boolean?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // A pinned shortcut can be the process entry point without MainActivity ever running.
        NetworkClient.init(applicationContext, TrustBundle.SYSTEM)
        // Installed sites get the same shields as the browser; loading is a no-op if the
        // engine is already up in this process.
        lifecycleScope.launch(Dispatchers.IO) {
            val acceptThirdParty = !WebPrefs.blockThirdPartyCookies(applicationContext)
            withContext(Dispatchers.Main) { acceptThirdPartyCookiesState.value = acceptThirdParty }
            ShieldsEngine.load(applicationContext)
        }
        ShieldsServiceWorkerClient.registerOnce(applicationContext)
        if (!handleIntent(intent)) {
            finish()
            return
        }
        setContent {
            DynamicTheme {
                val url = initialUrlState.value
                val acceptThirdParty = acceptThirdPartyCookiesState.value
                if (url.isNullOrBlank() || acceptThirdParty == null) {
                    Box(Modifier.fillMaxSize())
                } else {
                    PwaBrowser(
                        initialUrl = url,
                        title = titleState.value,
                        acceptThirdPartyCookies = acceptThirdParty,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?): Boolean {
        val launch = parsePwaIntent(intent) ?: return false
        initialUrlState.value = launch.url
        titleState.value = launch.title
        labelRecentsEntry(launch.url, launch.title)
        return true
    }

    /**
     * Name this task after the site it is showing. Every installed site is the same activity,
     * so without this Recents lists them all as "Web" and they can't be told apart.
     */
    private fun labelRecentsEntry(url: String, title: String?) {
        val label = title?.takeIf { it.isNotBlank() }
            ?: runCatching { BrowserUtils.hostFromUrl(url) }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: return
        setTaskDescription(
            if (Build.VERSION.SDK_INT >= MIN_SDK_TASK_DESCRIPTION_BUILDER) {
                ActivityManager.TaskDescription.Builder().setLabel(label).build()
            } else {
                @Suppress("DEPRECATION")
                ActivityManager.TaskDescription(label)
            }
        )
    }
}
