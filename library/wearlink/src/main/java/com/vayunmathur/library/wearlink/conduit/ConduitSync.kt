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
 * addresses the intent to the registered package explicitly
 * (`setPackage`), so no other app can trigger or receive it.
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
 * Fans a sync trigger out to a registry of appId -> package. The
 * [send] lambda performs the platform intent send for one app and
 * returns whether it was delivered; an app that is absent (or whose
 * send throws) is tolerated and simply not reported as delivered, so
 * one missing app never blocks the rest. Pure: unit-tested with a
 * fake sender.
 */
class ConduitSyncDispatcher(
    private val send: (appId: String, packageName: String) -> Boolean,
) {
    /** Trigger every registered app; returns the appIds delivered to. */
    fun dispatchAll(registry: Map<String, String>): List<String> =
        registry.entries.mapNotNull { (appId, pkg) -> if (dispatch(appId, pkg)) appId else null }

    /** Trigger one app; false when absent or the send failed. */
    fun dispatch(appId: String, packageName: String): Boolean = runCatching { send(appId, packageName) }.getOrDefault(false)
}
