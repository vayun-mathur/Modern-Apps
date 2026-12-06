package com.vayunmathur.library.wearlink

import java.util.UUID

/**
 * Fixed conduit role for one device. The watch advertises the WearLink
 * RFCOMM service by listening for it; the phone is the only side that ever
 * dials, and only to its paired watch. Roles are carried in the handshake
 * so a phone can never pair with a phone, nor a watch with a watch.
 */
enum class WearLinkRole(
    val wire: String,
) {
    PHONE("phone"),
    WATCH("watch"),
    ;

    companion object {
        fun fromWire(wire: String?): WearLinkRole? = entries.firstOrNull { it.wire == wire }
    }
}

/** Which half of the link each role owns: the watch listens, the phone dials. */
object WearLinkRolePolicy {
    fun listens(role: WearLinkRole): Boolean = role == WearLinkRole.WATCH

    fun dials(role: WearLinkRole): Boolean = role == WearLinkRole.PHONE

    fun expectedPeerRole(own: WearLinkRole): WearLinkRole =
        if (own == WearLinkRole.PHONE) WearLinkRole.WATCH else WearLinkRole.PHONE

    /** True when [role] may take part in a session in the given capacity. */
    fun acceptsInitiation(
        role: WearLinkRole,
        isInitiator: Boolean,
    ): Boolean = if (isInitiator) dials(role) else listens(role)
}

/** Proven paired-watch address, remembered across restarts by the phone. */
interface PeerAddressCache {
    fun get(): String?

    fun put(address: String)

    fun clear()
}

/** In-memory [PeerAddressCache] for tests and short-lived nodes. */
class InMemoryPeerAddressCache : PeerAddressCache {
    @Volatile private var address: String? = null

    override fun get(): String? = address

    override fun put(address: String) {
        this.address = address
    }

    override fun clear() {
        address = null
    }
}

/**
 * Phone-side paired-watch selection. Candidates come only from the bonded
 * set, and a bonded device counts as the watch only when SDP proves it
 * offers the WearLink service UUID — no blind dial of every bonded device,
 * and no rotation across devices that do not run the service.
 *
 * A cached address wins only while it still passes the same SDP proof;
 * the first candidate that fails drops the cache so a stale address is
 * re-verified from the bonded set instead of being dialled forever.
 */
class PairedWatchSelector(
    private val transport: WearLinkTransport,
    private val cache: PeerAddressCache?,
    private val serviceUuid: UUID,
) {
    /** Ordered candidates: the re-verified cached watch first, else every SDP-verified bonded device. */
    fun selectPeers(): List<BondedPeer> {
        val bonded = transport.bondedPeers()
        val cachedAddress = cache?.get()
        if (cachedAddress != null) {
            val cached = bonded.firstOrNull { it.address == cachedAddress }
            if (cached != null && transport.hasService(cached, serviceUuid)) return listOf(cached)
            cache.clear()
        }
        return bonded.filter { transport.hasService(it, serviceUuid) }
    }

    /** Record [peer] as the proven watch after a completed handshake. */
    fun onConnected(peer: BondedPeer) {
        cache?.put(peer.address)
    }

    /** Forget the cached watch when the proven address stops working. */
    fun onConnectFailure(peer: BondedPeer) {
        if (cache?.get() == peer.address) cache.clear()
    }
}
