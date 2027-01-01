package com.vayunmathur.communicate.data.signal.call

import com.vayunmathur.communicate.data.call.IceServerSpec

/** Identity key pair for Signal V4 identity-bound SRTP key agreement. */
data class IdentityKeyPairBytes(val local: ByteArray, val remote: ByteArray)

/** How Signal 1:1 call signaling reaches the network, and how call state reaches the app. */
interface SignalCallSignaling {
    /** Send one `CallMessage` to [aci]. [deviceId] is null when the message should be broadcast. */
    suspend fun sendCallMessage(
        aci: String,
        deviceId: Int?,
        message: SignalCallMessage,
        urgent: Boolean,
    ): Boolean

    /** The identity keys bound into Signal V4 SRTP key derivation. */
    suspend fun identityKeys(aci: String): IdentityKeyPairBytes?

    /** The peer turned their camera on or off. */
    fun onRemoteVideo(enabled: Boolean)

    /** The peer started or stopped sharing their screen. */
    fun onRemoteScreenShare(enabled: Boolean)

    /**
     * TURN/TURNS/STUN relays for the call. Without them only host candidates are available, so a call
     * fails behind NAT.
     */
    suspend fun iceServers(): List<IceServerSpec>

    fun onCallStateChanged(aci: String, callId: Long, state: SignalCallManager.CallState, isVideo: Boolean)
}
