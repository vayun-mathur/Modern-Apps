package com.vayunmathur.library.wearlink.conduit

/**
 * Contract for the Watch-app-scheduled push sync (owner decision
 * 2026-12-04): "the watch app on the phone regularly calls an intent on
 * the phone app to do a push sync with the corresponding app on the
 * watch."
 *
 * The phone Watch app (`com.vayunmathur.watch`, the sender) fires
 * [ACTION] at every sync-capable phone app, meaning "push your current
 * snapshot to your watch counterpart now" through the app's existing
 * conduit client. The intent carries no data: only [EXTRA_APP_ID],
 * which sync (the conduit appId) is being asked. The snapshot itself
 * travels over the conduit exactly as a change-triggered push does.
 *
 * This is one of three triggers for the same push, all converging on
 * the app's existing conduit publish path:
 * 1. this scheduled intent (link connect, periodic, on-register),
 * 2. the phone app's own data changing (immediate publish, e.g.
 *    Contacts publishes on every book change),
 * 3. the watch app's own data changing (immediate publish over its
 *    conduit client in the watch->phone direction, e.g. Contacts'
 *    watch-state / handoff traffic).
 *
 * Protection follows the conduit's existing surface: the receiver is
 * `exported` only under the signature permission [PERMISSION] (declared
 * by both Watch apps, auto-granted to same-signed apps), and the sender
 * addresses the intent to the target package explicitly
 * (`setPackage`), so no other app can trigger or receive it.
 *
 * Sync-capable apps are discovered, not merely remembered: the sender
 * queries the package manager for broadcast receivers answering
 * [ACTION] (a manifest receiver wakes a phone app that has never run
 * since install or reboot) and merges those packages with the live
 * registration registry, deduped by package. The persisted registry
 * stays as a supplement for apps a package-manager query cannot name
 * an appId for, never the source of truth.
 */
object ConduitSync {
    /** Action the phone Watch app sends to a phone app: push your snapshot now. */
    const val ACTION = "com.vayunmathur.watch.action.SYNC_TRIGGER"

    /** Extra carrying the conduit appId being asked to push. No data rides the intent. */
    const val EXTRA_APP_ID = ConduitProtocol.KEY_APP_ID

    /** Signature permission guarding every sync-trigger receiver. */
    const val PERMISSION = ConduitProtocol.PERMISSION

    /** Package of the sending Watch app. */
    const val SENDER_PACKAGE = ConduitProtocol.WATCH_PACKAGE

    /** Fallback package for an appId whose registration carried none. */
    fun defaultPackage(appId: String): String = "com.vayunmathur.$appId"

    /**
     * Conduit appId for a package found by package-manager discovery:
     * the inverse of [defaultPackage]. Packages outside the
     * `com.vayunmathur.<appId>` convention carry no derivable appId and
     * return null; only a registration can name their appId.
     */
    fun appIdForPackage(packageName: String): String? {
        val appId = packageName.removePrefix(PACKAGE_PREFIX)
        if (appId == packageName || appId.isEmpty() || '.' in appId || '/' in appId) return null
        return appId
    }

    /**
     * Merge sync targets from [registered] (appId -> package, from live
     * registrations / the persisted supplement) with packages found by
     * package-manager discovery, deduped by package. A registration
     * names the appId(s) for its package authoritatively (preserving multiple
     * appIds registered by one package); a discovered package with no
     * registration gets its derived appId. The sender itself and packages
     * with no derivable appId are skipped in both inputs.
     */
    fun mergeTargets(
        registered: Map<String, String>,
        discoveredPackages: Collection<String>,
    ): Map<String, String> {
        val targets = LinkedHashMap<String, String>()
        val registeredPackages = HashSet<String>()
        for ((appId, packageName) in registered) {
            if (appId.isEmpty() || packageName.isEmpty() || packageName == SENDER_PACKAGE) continue
            targets[appId] = packageName
            registeredPackages.add(packageName)
        }
        for (packageName in discoveredPackages) {
            if (packageName == SENDER_PACKAGE || packageName in registeredPackages) continue
            val appId = appIdForPackage(packageName) ?: continue
            targets.putIfAbsent(appId, packageName)
        }
        return targets
    }

    private const val PACKAGE_PREFIX = "com.vayunmathur."

    /** True when [action]/[appId] ask [expectedAppId] to push. Pure: unit-tested. */
    fun isTrigger(
        action: String?,
        appId: String?,
        expectedAppId: String,
    ): Boolean = action == ACTION && !appId.isNullOrEmpty() && appId == expectedAppId

    /** Apps in [current] that were not in [previous] (the on-register trigger set). */
    fun newlyRegistered(
        previous: Set<String>,
        current: Set<String>,
    ): Set<String> = current - previous
}

/**
 * Fans a sync trigger out to every sync-capable app. Targets are the
 * merge (see [ConduitSync.mergeTargets]) of the registration registry
 * with the packages [discover] finds — on the phone, a package-manager
 * query for broadcast receivers answering [ConduitSync.ACTION], so an
 * app that has never registered (never run since install/reboot) is
 * still reached through its manifest receiver. The [send] lambda
 * performs the platform intent send for one app and returns whether it
 * was delivered; an app that is absent (or whose send throws — e.g.
 * uninstalled between discovery and send) is tolerated and simply not
 * reported as delivered, so one missing app never blocks the rest.
 * Pure: unit-tested with a fake sender and fake discovery.
 */
class ConduitSyncDispatcher(
    private val discover: () -> Collection<String> = { emptyList() },
    private val send: (appId: String, packageName: String) -> Boolean,
) {
    /** Trigger every sync-capable app; returns the appIds delivered to. */
    fun dispatchAll(registry: Map<String, String>): List<String> {
        val discovered = runCatching { discover() }.getOrDefault(emptyList())
        val targets = ConduitSync.mergeTargets(registry, discovered)
        return targets.entries.mapNotNull { (appId, pkg) -> if (dispatch(appId, pkg)) appId else null }
    }

    /** Trigger one app; false when absent or the send failed. */
    fun dispatch(
        appId: String,
        packageName: String,
    ): Boolean =
        runCatching {
            send(appId, packageName)
        }.getOrDefault(false)
}
