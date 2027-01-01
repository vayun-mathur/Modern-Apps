package com.vayunmathur.communicate.data.signal.call

/**
 * The other end of a 1:1 Signal call, identified by ACI.
 *
 * Pure Kotlin peer descriptor carrying zero RingRTC dependencies.
 */
data class SignalRemote(val aci: String) {
    /** Case-insensitive ACI equality check matching Signal's UUID comparison rules. */
    fun recipientEquals(other: Any?): Boolean =
        other is SignalRemote && other.aci.equals(aci, ignoreCase = true)
}
