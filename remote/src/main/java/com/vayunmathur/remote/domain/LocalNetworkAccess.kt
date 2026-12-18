package com.vayunmathur.remote.domain

/**
 * Local Network Protection gate for Google TV discovery (pure, JVM-testable).
 *
 * `ACCESS_LOCAL_NETWORK` exists only since API 37 (Android 17), where it is
 * a runtime permission. Below API 37 the permission does not exist and
 * discovery needs no runtime grant.
 */
object LocalNetworkAccess {
    const val PERMISSION: String = "android.permission.ACCESS_LOCAL_NETWORK"
    const val REQUIRED_SDK: Int = 37

    fun requiresRuntimeGrant(sdkInt: Int): Boolean = sdkInt >= REQUIRED_SDK

    fun canUseLocalNetwork(
        sdkInt: Int,
        granted: Boolean,
    ): Boolean = !requiresRuntimeGrant(sdkInt) || granted
}

/**
 * De-duplicates in-flight NSD resolves for one service instance.
 *
 * A claim expires after [timeoutMs] so an unanswered platform resolve never
 * blocks future announcements of the same TV.
 */
class ResolveGate(
    private val timeoutMs: Long,
) {
    private val pending = HashMap<String, Long>()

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

    @Synchronized
    fun release(instance: String?) {
        if (instance == null) return
        pending.remove(instance)
    }

    @Synchronized
    fun clear() {
        pending.clear()
    }
}
