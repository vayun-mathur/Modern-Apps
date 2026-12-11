package com.vayunmathur.appstore.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.AppStoreDatabaseRepository
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.data.toUnifiedApp
import com.vayunmathur.appstore.platform.AppStoreViewModel
import com.vayunmathur.appstore.platform.FormFactor
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.appstore.WearSyncProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitSync
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Decides whether an incoming intent is this app's phone-side sync trigger and,
 * if so, invokes [publish]. Pure (no Android types) so the decision is
 * unit-tested; [ConduitSyncTriggerReceiver] supplies the platform values.
 */
object ConduitSyncTriggerHandler {
    /** Conduit appId this app pushes under (first segment of its catalog path). */
    val APP_ID: String = ConduitProtocol.routeKey(WearSyncProtocol.CATALOG_PATH)

    /**
     * True (and [publish] invoked) only on a non-watch device for the
     * [ConduitSync.ACTION] intent addressed to [APP_ID]; anything else is ignored.
     */
    fun handle(
        isWatch: Boolean,
        action: String?,
        appId: String?,
        publish: () -> Unit,
    ): Boolean {
        if (isWatch) return false
        if (!ConduitSync.isTrigger(action, appId, APP_ID)) return false
        publish()
        return true
    }
}

/**
 * Receiver for the Watch conduit's scheduled push sync: the phone Watch app
 * fires [ConduitSync.ACTION] (signature permission [ConduitSync.PERMISSION],
 * package-addressed to this app) meaning "push your current catalog snapshot
 * to your watch counterpart now".
 *
 * Inert on a watch ([FormFactor.isWatch] early-returns). On a phone it runs
 * under [goAsync] with a bounded timeout so it loads the cached Room catalog
 * and publishes through [WearSyncManager] without ever risking a BroadcastReceiver
 * ANR.
 */
class ConduitSyncTriggerReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (FormFactor.isWatch(context)) return
        ConduitSyncTriggerHandler.handle(
            isWatch = false,
            action = intent.action,
            appId = intent.getStringExtra(ConduitSync.EXTRA_APP_ID),
        ) {
            val pending = goAsync()
            val appContext = context.applicationContext
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            scope.launch {
                try {
                    withTimeoutOrNull(SYNC_TIMEOUT_MS) {
                        pushCachedCatalog(appContext)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (expected: Exception) {
                    Log.status(TAG, "conduit sync trigger failed: ${expected.message}")
                } finally {
                    pending.finish()
                    scope.cancel()
                }
            }
        }
    }

    private suspend fun pushCachedCatalog(appContext: Context) {
        val apps = loadCachedCatalogApps(appContext)
        if (apps.isEmpty()) return
        val sync = WearSyncManager.get(appContext)
        sync.acquire()
        try {
            sync.syncCatalogNow(apps)
        } finally {
            sync.release()
        }
    }

    private suspend fun loadCachedCatalogApps(appContext: Context): List<UnifiedApp> {
        val dao = AppStoreDatabaseRepository.get(appContext).database.cachedAppDao()
        val limit = AppStoreViewModel.RECENT_PER_SOURCE_LIMIT
        return buildList {
            addAll(dao.bySourceAll(AppSource.MODERN_APPS.name))
            addAll(dao.recentlyUpdatedBySource(AppSource.PROPRIETARY.name, limit))
            addAll(dao.recentlyUpdatedBySource(AppSource.FDROID.name, limit))
            addAll(dao.recentlyUpdatedBySource(AppSource.IZZY.name, limit))
        }.map { it.toUnifiedApp() }.distinctBy { it.packageName }
    }

    /** Holds logging tag and timeout constants for scheduled conduit push sync. */
    companion object {
        private const val TAG = "ConduitSyncTrigger"
        internal const val SYNC_TIMEOUT_MS = 8_000L
    }
}
