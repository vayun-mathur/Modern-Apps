package com.vayunmathur.library.wearlink.conduit

import android.content.Intent
import com.vayunmathur.library.wearlink.findfamily.WearDeviceUwbKind
import com.vayunmathur.library.wearlink.findfamily.WearDeviceUwbMessage
import com.vayunmathur.library.wearlink.findfamily.WearFindFamilyProtocol
import com.vayunmathur.library.wearlink.maps.WearMapsProtocol
import com.vayunmathur.library.wearlink.openassistant.WearAssistantProtocol

/**
 * Contract for waking a dead or cached-frozen companion app (phone or watch)
 * when an urgent peer message arrives at [ConduitHost].
 *
 * A oneway Messenger callback alone cannot start a dead process and does not
 * unfreeze an Android cached-frozen process even when its binder registration
 * is still present. Sending a package-addressed, signature-permission
 * broadcast carrying [broadcastFlags] both starts a dead process and
 * immediately unfreezes a cached process. Receivers and handlers must be
 * idempotent (e.g. deduping by ringId / sessionId / query id) because a live
 * foreground client may receive both the Messenger callback and the wake.
 */
object ConduitWakeContract {
    /** Broadcast sent by a conduit host to wake a local app for an urgent message. */
    const val ACTION = "com.vayunmathur.watch.action.WAKE_MESSAGE"

    /** Signature permission guarding every wake receiver. */
    const val PERMISSION = ConduitProtocol.PERMISSION

    /** Extra carrying the target conduit appId. */
    const val EXTRA_APP_ID = ConduitProtocol.KEY_APP_ID

    /** Extra carrying the conduit message path (e.g. `/findfamily/ring`). */
    const val EXTRA_PATH = ConduitProtocol.KEY_PATH

    /** Extra carrying the raw conduit message body bytes. */
    const val EXTRA_BODY = ConduitProtocol.KEY_BODY

    /** Wake stopped apps and dispatch on the foreground broadcast queue. */
    fun broadcastFlags(): Int = Intent.FLAG_INCLUDE_STOPPED_PACKAGES or Intent.FLAG_RECEIVER_FOREGROUND

    /**
     * True when an inbound peer message needs immediate process wake/unfreeze
     * (ringing the paired device, starting UWB finding, or answering a watch
     * voice query).
     */
    fun isUrgentWakeMessage(
        path: String,
        body: ByteArray,
    ): Boolean =
        when (path) {
            WearFindFamilyProtocol.RING_PATH -> true
            WearFindFamilyProtocol.REQUEST_WATCH_LOCATION_PATH -> true
            WearAssistantProtocol.QUERY_PATH -> true
            WearFindFamilyProtocol.DEVICE_UWB_PATH -> {
                val msg =
                    runCatching {
                        WearFindFamilyProtocol.json.decodeFromString<WearDeviceUwbMessage>(body.decodeToString())
                    }.getOrNull()
                msg?.kind == WearDeviceUwbKind.FIND_REQUEST
            }
            else -> false
        }

    /**
     * True when an inbound peer message is strictly momentary and must never
     * be queued for stale replay on a much later registration.
     */
    fun isMomentaryMessage(
        path: String,
        body: ByteArray,
    ): Boolean =
        path == WearFindFamilyProtocol.RING_PATH ||
            path == WearFindFamilyProtocol.REQUEST_WATCH_LOCATION_PATH

    /**
     * True when a watch message asks the phone app to publish a fresh snapshot,
     * which the phone conduit host can satisfy by waking the app via
     * [ConduitSync.ACTION].
     */
    fun isSyncRequestMessage(path: String): Boolean =
        path.endsWith("/request-sync") || path == WearMapsProtocol.REQUEST_REGION_PATH

    /** True when [action]/[appId] address [expectedAppId]. Pure: unit-tested. */
    fun shouldHandle(
        action: String?,
        appId: String?,
        expectedAppId: String,
    ): Boolean = action == ACTION && !appId.isNullOrEmpty() && appId == expectedAppId

    /** Target package for [appId], preferring the last registered package. */
    fun targetPackage(
        appId: String,
        registeredPackages: Map<String, String>,
    ): String = registeredPackages[appId] ?: ConduitSync.defaultPackage(appId)
}

/**
 * Bounded, latest-wins cache of outbound conduit data items whose initial
 * [com.vayunmathur.library.wearlink.WearLinkNode.putData] returned false
 * (for example because the RFCOMM session was transiently disconnected).
 * Flushed back onto the outbound queue when the peer link reconnects so
 * cold-start and reconnect-boundary publishes are never silently dropped.
 */
internal class PendingOutboundDataCache(
    private val maxItems: Int = DEFAULT_MAX_ITEMS,
    private val maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
) {
    private val items = LinkedHashMap<String, ByteArray>()
    private var totalBytes: Long = 0L

    @Synchronized
    fun recordFailure(
        path: String,
        body: ByteArray,
    ) {
        if (maxItems <= 0 || body.size.toLong() > maxTotalBytes) return
        items.remove(path)?.let { prev -> totalBytes -= prev.size.toLong() }
        items[path] = body
        totalBytes += body.size.toLong()
        val iter = items.entries.iterator()
        while (iter.hasNext() && (items.size > maxItems || totalBytes > maxTotalBytes)) {
            val oldest = iter.next()
            if (oldest.key == path) break
            totalBytes -= oldest.value.size.toLong()
            iter.remove()
        }
    }

    @Synchronized
    fun recordSuccess(
        path: String,
        body: ByteArray,
    ) {
        val existing = items[path] ?: return
        if (existing === body || existing.contentEquals(body)) {
            items.remove(path)
            totalBytes -= existing.size.toLong()
        }
    }

    @Synchronized
    fun snapshot(): List<Pair<String, ByteArray>> = items.entries.map { it.key to it.value }

    @Synchronized
    fun clear() {
        items.clear()
        totalBytes = 0L
    }

    @Synchronized
    fun size(): Int = items.size

    companion object {
        const val DEFAULT_MAX_ITEMS = 64
        const val DEFAULT_MAX_TOTAL_BYTES: Long = 4L * 1024 * 1024
    }
}
