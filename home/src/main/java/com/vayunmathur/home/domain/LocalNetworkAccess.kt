package com.vayunmathur.home.domain

/**
 * Local Network Protection gate for hub discovery (pure, JVM-testable).
 *
 * `ACCESS_LOCAL_NETWORK` exists only since API 37 (Android 17), where it is
 * a runtime permission: an app targeting API 37 that has not been granted it
 * gets a `SecurityException` from NSD discovery/registration and cannot reach
 * local-network addresses at all. Below API 37 the permission does not exist
 * and discovery needs no runtime grant. The permission string is kept here
 * (not as an Android type) so this rule stays testable off-device; it must
 * always equal `Manifest.permission.ACCESS_LOCAL_NETWORK`.
 */
object LocalNetworkAccess {
    /** The runtime permission string, equal to `Manifest.permission.ACCESS_LOCAL_NETWORK`. */
    const val PERMISSION: String = "android.permission.ACCESS_LOCAL_NETWORK"

    /** First API level with Local Network Protection (Android 17, CINNAMON_BUN). */
    const val REQUIRED_SDK: Int = 37

    /** True when [sdkInt] enforces Local Network Protection. */
    fun requiresRuntimeGrant(sdkInt: Int): Boolean = sdkInt >= REQUIRED_SDK

    /** True when discovery/connect may proceed on [sdkInt] given the runtime [granted] state. */
    fun canUseLocalNetwork(
        sdkInt: Int,
        granted: Boolean,
    ): Boolean = !requiresRuntimeGrant(sdkInt) || granted
}

/**
 * De-duplicates in-flight NSD resolves for one service instance.
 *
 * A hub re-announces often; resolving every announcement leaks listeners, but
 * a resolve whose callback never arrives must not block that instance for the
 * rest of the process. A claim therefore expires after [timeoutMs]: the caller
 * passes monotonic timestamps, so this class stays pure and testable.
 */
class ResolveGate(
    private val timeoutMs: Long,
) {
    private val pending = HashMap<String, Long>()

    /** True when [instance] has no live resolve and the caller should start one now. */
    @Synchronized
    fun claim(
        instance: String,
        nowMs: Long,
    ): Boolean {
        pending.entries.removeAll { nowMs - it.value > timeoutMs }
        if (instance in pending) return false
        pending[instance] = nowMs
        return true
    }

    /** Drops any claim for [instance] (its resolve answered, failed, or threw). */
    @Synchronized
    fun release(instance: String?) {
        if (instance == null) return
        pending.remove(instance)
    }

    /** Drops every claim (discovery restarted or stopped). */
    @Synchronized
    fun clear() {
        pending.clear()
    }

    /** How many resolves are currently claimed. */
    @Synchronized
    fun pendingCount(): Int = pending.size
}
