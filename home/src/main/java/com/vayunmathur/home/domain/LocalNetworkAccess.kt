package com.vayunmathur.home.domain

/**
 * Local Network Protection gate for hub discovery (pure, JVM-testable).
 *
 * `ACCESS_LOCAL_NETWORK` exists only since API 37 (Android 17), where it is
 * a runtime permission. Below API 37 the permission does not exist and
 * discovery needs no runtime grant.
 */
object LocalNetworkAccess {
    /** The runtime permission string, equal to `Manifest.permission.ACCESS_LOCAL_NETWORK`. */
    const val PERMISSION: String = "android.permission.ACCESS_LOCAL_NETWORK"

    /** First API level with Local Network Protection (Android 17). */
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
 * Runtime Bluetooth permission gate for BLE Wi-Fi provisioning of a new
 * hardware hub (pure, JVM-testable).
 */
object BleProvisionAccess {
    /** Runtime permissions required for BLE scan + GATT connect on Android 12+ (API 31+). */
    val PERMISSIONS: List<String> =
        listOf(
            "android.permission.BLUETOOTH_SCAN",
            "android.permission.BLUETOOTH_CONNECT",
        )

    /** First API level requiring `BLUETOOTH_SCAN` and `BLUETOOTH_CONNECT`. */
    const val REQUIRED_SDK: Int = 31

    /** True when [sdkInt] requires runtime Bluetooth scan/connect grants. */
    fun requiresRuntimeGrant(sdkInt: Int): Boolean = sdkInt >= REQUIRED_SDK
}

/**
 * De-duplicates in-flight NSD resolves for one service instance.
 *
 * A claim expires after [timeoutMs] so an unanswered platform resolve never
 * blocks future announcements of the same hub.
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
