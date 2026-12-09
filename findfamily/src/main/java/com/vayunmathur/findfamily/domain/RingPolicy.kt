package com.vayunmathur.findfamily.domain

import com.vayunmathur.library.wearlink.findfamily.WearDeviceKind
import com.vayunmathur.library.wearlink.findfamily.WearFindFamilyProtocol
import com.vayunmathur.library.wearlink.findfamily.WearRingRequest
import com.vayunmathur.library.wearlink.findfamily.wearRingIsFresh

/** Pure ring timing policy (TTL enforced on receive, auto-stop on the ringing device). */
object RingPolicy {
    const val TTL_MS = WearFindFamilyProtocol.RING_TTL_MS
    const val MAX_CLOCK_SKEW_MS = WearFindFamilyProtocol.MAX_CLOCK_SKEW_MS
    const val AUTO_STOP_MS = WearFindFamilyProtocol.RING_AUTO_STOP_MS

    fun isFresh(requestedAtMillis: Long, nowMillis: Long): Boolean =
        wearRingIsFresh(
            WearRingRequest(target = WearDeviceKind.PHONE, requestedAtMillis = requestedAtMillis),
            nowMillis,
        )

    fun shouldAutoStop(startedAtMillis: Long, nowMillis: Long): Boolean =
        startedAtMillis > 0L && nowMillis - startedAtMillis >= AUTO_STOP_MS
}
