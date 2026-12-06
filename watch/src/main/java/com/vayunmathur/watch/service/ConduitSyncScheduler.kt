package com.vayunmathur.watch.service

import android.content.Context
import android.content.Intent
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitRuntime
import com.vayunmathur.library.wearlink.conduit.ConduitSync
import com.vayunmathur.library.wearlink.conduit.ConduitSyncDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Persisted supplement to package-manager discovery: every appId that
 * has ever registered with the conduit, with the package it registered
 * from. Fed from [ConduitRuntime] registrations and kept across
 * process death. Discovery (see [ConduitSyncScheduler]) is the source
 * of truth for sync-capable apps; this registry only names the appId
 * for a package discovery cannot derive one for, and covers apps that
 * registered before ever declaring a sync-trigger receiver.
 */
object ConduitSyncRegistry {
    private const val PREFS = "conduit_sync_registry"

    fun load(context: Context): Map<String, String> =
        context
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .all
            .entries
            .mapNotNull { (key, value) -> (value as? String)?.let { key to it } }
            .toMap()

    /** Merge [packages] into the persisted registry; returns the full registry. */
    fun record(
        context: Context,
        packages: Map<String, String>,
    ): Map<String, String> {
        if (packages.isNotEmpty()) {
            val editor = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            for ((appId, pkg) in packages) editor.putString(appId, pkg)
            editor.apply()
        }
        return load(context)
    }
}

/**
 * The three scheduled triggers for the conduit push sync, run by the
 * phone Watch app:
 * (a) the RFCOMM link to the watch connects,
 * (b) periodically (WorkManager, see [ConduitSyncWorker]),
 * (c) a phone app registers with the conduit.
 * Each fires the [ConduitSync.ACTION] intent at every sync-capable
 * app; absent apps are tolerated. Sync-capable apps are discovered
 * from the package manager (broadcast receivers answering
 * [ConduitSync.ACTION] under the [ConduitSync.PERMISSION] signature
 * permission), merged with the registration registry, so a phone app
 * that has not run since install/reboot is still woken through its
 * manifest receiver. Change-triggered pushes (an app's own data
 * changing, in either direction) ride the same conduit publish paths
 * and need no scheduler involvement.
 */
class ConduitSyncScheduler(
    private val context: Context,
    private val scope: CoroutineScope,
) {
    private val appContext = context.applicationContext

    private val dispatcher =
        ConduitSyncDispatcher(
            send = { appId, packageName -> sendTrigger(appId, packageName) },
            discover = { discoverSyncPackages() },
        )

    private var started = false

    fun start() {
        if (started) return
        started = true
        ConduitSyncWorker.schedule(appContext)
        scope.launch {
            var previousApps = emptySet<String>()
            var wasConnected = false
            ConduitRuntime.state.collectLatest { snapshot ->
                val registry = ConduitSyncRegistry.record(appContext, snapshot.registeredPackages)
                val fresh = ConduitSync.newlyRegistered(previousApps, snapshot.registeredApps)
                previousApps = snapshot.registeredApps
                for (appId in fresh) {
                    val pkg = registry[appId] ?: ConduitSync.defaultPackage(appId)
                    dispatcher.dispatch(appId, pkg)
                }
                val connected = snapshot.linkState == ConduitProtocol.STATUS_CONNECTED
                if (connected && !wasConnected) dispatchAll()
                wasConnected = connected
            }
        }
    }

    /** Trigger every sync-capable app (the periodic worker's entry). */
    fun dispatchAll() {
        val delivered = dispatcher.dispatchAll(ConduitSyncRegistry.load(appContext))
        Log.status(TAG, "sync trigger delivered to $delivered")
    }

    /**
     * Packages declaring a broadcast receiver for [ConduitSync.ACTION]
     * under the [ConduitSync.PERMISSION] signature permission — the
     * sync-capable phone apps, including ones that have never run (and
     * so never registered) since install/reboot. Their manifest
     * receivers wake them when the package-addressed trigger arrives.
     */
    private fun discoverSyncPackages(): List<String> =
        runCatching {
            val intent = Intent(ConduitSync.ACTION)
            appContext.packageManager
                .queryBroadcastReceivers(intent, 0)
                .filter { it.activityInfo?.permission == ConduitSync.PERMISSION }
                .mapNotNull { it.activityInfo?.packageName }
                .distinct()
        }.getOrDefault(emptyList())

    private fun sendTrigger(
        appId: String,
        packageName: String,
    ): Boolean {
        // Tolerates an app uninstalled between discovery and this send.
        val installed =
            runCatching {
                appContext.packageManager.getPackageInfo(packageName, 0)
                true
            }.getOrDefault(false)
        if (!installed) return false
        val intent =
            Intent(ConduitSync.ACTION).apply {
                setPackage(packageName)
                // Wake stopped (never-launched / force-stopped) apps too:
                // without this flag the platform drops the broadcast.
                addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                putExtra(ConduitSync.EXTRA_APP_ID, appId)
            }
        // Only receivers holding the signature permission may receive it.
        appContext.sendBroadcast(intent, ConduitSync.PERMISSION)
        return true
    }

    companion object {
        private const val TAG = "ConduitSyncScheduler"
    }
}
