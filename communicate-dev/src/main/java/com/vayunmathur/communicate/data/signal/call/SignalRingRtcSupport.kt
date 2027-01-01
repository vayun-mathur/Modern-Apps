package com.vayunmathur.communicate.data.signal.call

/** Pure-Kotlin support helpers for Signal 1:1 calling (zero RingRTC / libwebrtc dependencies). */
fun SignalCallMediaType.isVideo(): Boolean = this == SignalCallMediaType.VIDEO_CALL

/**
 * Deterministic glare tie-breaker when both peers place a 1:1 call simultaneously:
 * returns `true` if the incoming offer from [remoteAci] wins over our outgoing call from [localAci].
 */
fun remoteWinsGlare(localAci: String, remoteAci: String, localCallId: Long, remoteCallId: Long): Boolean {
    val cmp = remoteAci.lowercase().compareTo(localAci.lowercase())
    return when {
        cmp != 0 -> cmp > 0
        else -> remoteCallId > localCallId
    }
}
