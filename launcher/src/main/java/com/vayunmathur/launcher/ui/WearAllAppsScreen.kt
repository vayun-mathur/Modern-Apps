package com.vayunmathur.launcher.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.launcher.data.WearLauncherStore
import com.vayunmathur.launcher.domain.WatchApp
import com.vayunmathur.launcher.domain.buildWearLauncherSections
import com.vayunmathur.launcher.platform.InstalledApps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * All-apps route: the same stock grid drawer as the launcher home (stock
 * Wear OS has one drawer surface, not two). Kept as a route so back
 * navigation from the home grid stays a route change, never selection state.
 */
@Composable
fun WearAllAppsScreen(store: WearLauncherStore, onBack: () -> Unit, onOpenSettings: () -> Unit = {}) {
    val context = LocalContext.current
    val snapshot by store.snapshot.collectAsState()
    val installed by produceState(initialValue = emptyList<WatchApp>(), context) {
        value = withContext(Dispatchers.IO) { InstalledApps.load(context) }
    }
    val all = remember(installed, snapshot) {
        buildWearLauncherSections(installed, snapshot, emptyList(), context.packageName).all
    }
    WearLauncherContent(
        apps = all,
        installedEmpty = installed.isEmpty(),
        onOpenFlashlight = { runCatching { context.startActivity(InstalledApps.flashlightIntent(context)) } },
        onLaunch = { app ->
            val intent = InstalledApps.launchIntent(context, app) ?: return@WearLauncherContent
            store.recordLaunch(app.packageName)
            runCatching { context.startActivity(intent) }
        },
        onAppInfo = { app -> runCatching { context.startActivity(InstalledApps.appDetailsIntent(app)) } },
        onOpenSettings = onOpenSettings,
    )
}
