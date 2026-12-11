package com.vayunmathur.watch.service

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitRuntime
import com.vayunmathur.library.wearlink.conduit.ConduitSnapshot
import com.vayunmathur.library.wearlink.conduit.ConduitSync
import com.vayunmathur.library.wearlink.conduit.ConduitSyncDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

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
    private const val TAG = "ConduitSyncRegistry"
    private const val PREFS = "conduit_sync_registry"

    fun load(context: Context): Map<String, String> =
        runCatching {
            context
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .all
                .entries
                .mapNotNull { (key, value) ->
                    val pkg = value as? String
                    if (key.isBlank() || pkg.isNullOrBlank() || pkg == ConduitSync.SENDER_PACKAGE) {
                        null
                    } else {
                        key to pkg
                    }
                }.toMap()
        }.onFailure { err ->
            Log.status(TAG, "conduit sync registry load failed: ${err.message}")
        }.getOrDefault(emptyMap())

    /** Merge [packages] into the persisted registry; returns the full registry. */
    fun record(
        context: Context,
        packages: Map<String, String>,
    ): Map<String, String> {
        val external =
            packages.filter { (appId, pkg) ->
                appId.isNotBlank() && pkg.isNotBlank() && pkg != ConduitSync.SENDER_PACKAGE
            }
        if (external.isNotEmpty()) {
            runCatching {
                val editor = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                for ((appId, pkg) in external) editor.putString(appId, pkg)
                editor.apply()
            }.onFailure { err ->
                Log.status(TAG, "conduit sync registry record failed: ${err.message}")
            }
        }
        return load(context)
    }
}

/** Pure output of one [ConduitSyncPlanner] step over a [ConduitSnapshot]. */
internal data class SyncPlan(
    val packagesToRecord: Map<String, String> = emptyMap(),
    val dispatchAll: Boolean = false,
    val dispatchApps: List<Pair<String, String>> = emptyList(),
)

/**
 * Pure state machine deciding registry writes and sync broadcasts from
 * successive [ConduitSnapshot]s.
 *
 * - Skips [ConduitSync.SENDER_PACKAGE] so the Watch app never broadcasts
 *   to itself or persists its own bridges (`mediacontrols`, `watchfaces`).
 * - Emits [SyncPlan.packagesToRecord] only when external registrations
 *   actually change, avoiding per-tick `SharedPreferences` rewrites.
 * - Suppresses per-app `newlyRegistered` triggers while disconnected and
 *   within [debounceAfterDispatchAllMs] after a connect-triggered
 *   `dispatchAll`, avoiding a duplicate sync storm as woken apps register.
 */
internal class ConduitSyncPlanner(
    initialRecordedPackages: Map<String, String> = emptyMap(),
    private val debounceAfterDispatchAllMs: Long = DEFAULT_DEBOUNCE_AFTER_DISPATCH_ALL_MS,
) {
    private var previousApps: Set<String> = emptySet()
    private var lastRecordedPackages: Map<String, String> =
        initialRecordedPackages.filterValues { it != ConduitSync.SENDER_PACKAGE }
    private var wasConnected: Boolean = false
    private var lastDispatchAllAtMs: Long = Long.MIN_VALUE

    fun onSnapshot(
        snapshot: ConduitSnapshot,
        nowMs: Long,
    ): SyncPlan {
        val externalPackages = snapshot.registeredPackages.filterValues { it != ConduitSync.SENDER_PACKAGE }
        val changedPackages = externalPackages.filter { (appId, pkg) -> lastRecordedPackages[appId] != pkg }
        if (changedPackages.isNotEmpty()) {
            lastRecordedPackages = lastRecordedPackages + changedPackages
        }

        val fresh = ConduitSync.newlyRegistered(previousApps, snapshot.registeredApps)
        previousApps = snapshot.registeredApps

        val connected = snapshot.linkState == ConduitProtocol.STATUS_CONNECTED
        val justConnected = connected && !wasConnected
        wasConnected = connected

        if (justConnected) {
            lastDispatchAllAtMs = nowMs
            return SyncPlan(packagesToRecord = changedPackages, dispatchAll = true)
        }
        if (!connected) {
            return SyncPlan(packagesToRecord = changedPackages)
        }
        val withinDebounce =
            lastDispatchAllAtMs != Long.MIN_VALUE &&
                (nowMs - lastDispatchAllAtMs) in 0L until debounceAfterDispatchAllMs
        if (withinDebounce || fresh.isEmpty()) {
            return SyncPlan(packagesToRecord = changedPackages)
        }
        val toDispatch =
            fresh.mapNotNull { appId ->
                val rawPkg = snapshot.registeredPackages[appId]
                if (rawPkg == ConduitSync.SENDER_PACKAGE) return@mapNotNull null
                val pkg = rawPkg ?: lastRecordedPackages[appId] ?: ConduitSync.defaultPackage(appId)
                if (pkg == ConduitSync.SENDER_PACKAGE) null else appId to pkg
            }
        return SyncPlan(packagesToRecord = changedPackages, dispatchApps = toDispatch)
    }

    companion object {
        const val DEFAULT_DEBOUNCE_AFTER_DISPATCH_ALL_MS = 30_000L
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
    context: Context,
    private val scope: CoroutineScope,
) {
    private val appContext = context.applicationContext

    private val dispatcher = createDispatcher(appContext)

    private val started = AtomicBoolean(false)

    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            runCatching { ConduitSyncWorker.schedule(appContext) }
                .onFailure { Log.status(TAG, "periodic sync worker schedule failed: ${it.message}") }
            val planner = ConduitSyncPlanner(initialRecordedPackages = ConduitSyncRegistry.load(appContext))
            ConduitRuntime.state.collect { snapshot ->
                val plan = planner.onSnapshot(snapshot, SystemClock.elapsedRealtime())
                if (plan.packagesToRecord.isNotEmpty()) {
                    ConduitSyncRegistry.record(appContext, plan.packagesToRecord)
                }
                if (plan.dispatchAll) {
                    dispatchAll()
                } else {
                    for ((appId, pkg) in plan.dispatchApps) {
                        dispatcher.dispatch(appId, pkg)
                    }
                }
            }
        }
    }

    /** Trigger every sync-capable app. */
    fun dispatchAll() {
        val delivered = dispatcher.dispatchAll(ConduitSyncRegistry.load(appContext))
        Log.status(TAG, "sync trigger delivered to $delivered")
    }

    /** Stateless one-shot sync dispatch and constants for [ConduitSyncScheduler]. */
    companion object {
        private const val TAG = "ConduitSyncScheduler"

        /** Trigger every sync-capable app without owning a coroutine scope (periodic worker entry). */
        fun dispatchAll(context: Context) {
            val appContext = context.applicationContext
            val delivered = createDispatcher(appContext).dispatchAll(ConduitSyncRegistry.load(appContext))
            Log.status(TAG, "sync trigger delivered to $delivered")
        }

        private fun createDispatcher(appContext: Context): ConduitSyncDispatcher =
            ConduitSyncDispatcher(
                send = { appId, packageName -> sendTrigger(appContext, appId, packageName) },
                discover = { discoverSyncPackages(appContext) },
            )

        /**
         * Packages declaring a broadcast receiver for [ConduitSync.ACTION]
         * under the [ConduitSync.PERMISSION] signature permission — the
         * sync-capable phone apps, including ones that have never run (and
         * so never registered) since install/reboot. Their manifest
         * receivers wake them when the package-addressed trigger arrives.
         */
        private fun discoverSyncPackages(appContext: Context): List<String> =
            runCatching {
                val intent = Intent(ConduitSync.ACTION)
                appContext.packageManager
                    .queryBroadcastReceivers(intent, 0)
                    .filter { it.activityInfo?.permission == ConduitSync.PERMISSION }
                    .mapNotNull { it.activityInfo?.packageName }
                    .filter { it != ConduitSync.SENDER_PACKAGE }
                    .distinct()
            }.onFailure { err ->
                Log.status(TAG, "sync package discovery failed: ${err.message}")
            }.getOrDefault(emptyList())

        private fun sendTrigger(
            appContext: Context,
            appId: String,
            packageName: String,
        ): Boolean {
            if (packageName == ConduitSync.SENDER_PACKAGE) return false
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
            return runCatching {
                appContext.sendBroadcast(intent, ConduitSync.PERMISSION)
                true
            }.onFailure { err ->
                Log.status(TAG, "sync broadcast to $packageName failed: ${err.message}")
            }.getOrDefault(false)
        }
    }
}
