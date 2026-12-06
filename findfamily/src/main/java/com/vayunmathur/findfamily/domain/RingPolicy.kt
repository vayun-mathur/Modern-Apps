package com.vayunmathur.findfamily.domain

/** Pure ring timing policy (TTL enforced on receive, auto-stop on the ringing device). */
object RingPolicy {
    const val TTL_MS = com.vayunmathur.library.wearlink.findfamily.WearFindFamilyProtocol.RING_TTL_MS
    const val AUTO_STOP_MS = com.vayunmathur.library.wearlink.findfamily.WearFindFamilyProtocol.RING_AUTO_STOP_MS

    fun isFresh(requestedAtMillis: Long, nowMillis: Long): Boolean =
        requestedAtMillis > 0L && nowMillis - requestedAtMillis in 0..TTL_MS

    fun shouldAutoStop(startedAtMillis: Long, nowMillis: Long): Boolean =
        startedAtMillis > 0L && nowMillis - startedAtMillis >= AUTO_STOP_MS
}
