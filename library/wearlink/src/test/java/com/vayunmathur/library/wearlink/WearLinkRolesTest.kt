package com.vayunmathur.library.wearlink

import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WearLinkRolesTest {
    private class FakeTransport(
        private val peers: List<BondedPeer>,
        private val withService: Set<String>,
        private val unknown: Set<String> = emptySet(),
    ) : WearLinkTransport {
        var connectCalls = 0
        var listenCalls = 0
        val proofCallsByAddress = mutableMapOf<String, Int>()

        override fun isAvailable(): Boolean = true

        override fun bondedPeers(): List<BondedPeer> = peers

        override fun connect(
            peer: BondedPeer,
            serviceUuid: UUID,
        ): WearLinkSocket {
            connectCalls++
            throw IllegalStateException("selection must not dial")
        }

        override fun listen(
            serviceUuid: UUID,
            serviceName: String,
        ): WearLinkServerSocket {
            listenCalls++
            throw IllegalStateException("selection must not listen")
        }

        override fun serviceProof(
            peer: BondedPeer,
            serviceUuid: UUID,
        ): ServiceProof {
            proofCallsByAddress[peer.address] = (proofCallsByAddress[peer.address] ?: 0) + 1
            return when {
                serviceUuid != WearLinkProtocol.SERVICE_UUID -> ServiceProof.ABSENT
                peer.address in unknown -> ServiceProof.UNKNOWN
                peer.address in withService -> ServiceProof.PROVEN
                else -> ServiceProof.ABSENT
            }
        }
    }

    @Test
    fun `watch listens and never dials, phone dials and never listens`() {
        assertTrue(WearLinkRolePolicy.listens(WearLinkRole.WATCH))
        assertFalse(WearLinkRolePolicy.dials(WearLinkRole.WATCH))
        assertFalse(WearLinkRolePolicy.acceptsInitiation(WearLinkRole.WATCH, isInitiator = true))
        assertTrue(WearLinkRolePolicy.acceptsInitiation(WearLinkRole.WATCH, isInitiator = false))

        assertTrue(WearLinkRolePolicy.dials(WearLinkRole.PHONE))
        assertFalse(WearLinkRolePolicy.listens(WearLinkRole.PHONE))
        assertTrue(WearLinkRolePolicy.acceptsInitiation(WearLinkRole.PHONE, isInitiator = true))
        assertFalse(WearLinkRolePolicy.acceptsInitiation(WearLinkRole.PHONE, isInitiator = false))

        // Each role expects exactly its counterpart on the other end.
        assertEquals(WearLinkRole.WATCH, WearLinkRolePolicy.expectedPeerRole(WearLinkRole.PHONE))
        assertEquals(WearLinkRole.PHONE, WearLinkRolePolicy.expectedPeerRole(WearLinkRole.WATCH))
    }

    @Test
    fun `selection requires SDP service proof and never dials or listens`() {
        val phone = BondedPeer("AA:01", "other phone")
        val headset = BondedPeer("AA:02", "headset")
        val watch = BondedPeer("AA:03", "watch")
        val transport = FakeTransport(listOf(phone, headset, watch), setOf(watch.address))
        val selector = PairedWatchSelector(transport, InMemoryPeerAddressCache(), WearLinkProtocol.SERVICE_UUID)

        assertEquals(listOf(watch), selector.selectPeers())
        assertEquals(0, transport.connectCalls)
        assertEquals(0, transport.listenCalls)
    }

    @Test
    fun `cached watch is used only while SDP still proves it`() {
        val other = BondedPeer("AA:01", "other watch-like")
        val watch = BondedPeer("AA:03", "watch")
        val cache = InMemoryPeerAddressCache()
        cache.put(watch.address)

        // Cached and still proven: it is the only candidate.
        val proven =
            PairedWatchSelector(
                FakeTransport(listOf(other, watch), setOf(other.address, watch.address)),
                cache,
                WearLinkProtocol.SERVICE_UUID,
            )
        assertEquals(listOf(watch), proven.selectPeers())

        // Cached but no longer proven: cache drops, all proven devices qualify.
        val stale =
            PairedWatchSelector(
                FakeTransport(listOf(other, watch), setOf(other.address)),
                cache,
                WearLinkProtocol.SERVICE_UUID,
            )
        assertEquals(listOf(other), stale.selectPeers())
        assertEquals(null, cache.get())
    }

    @Test
    fun `proven watch is cached on connect and forgotten on failure`() {
        val watch = BondedPeer("AA:03", "watch")
        val other = BondedPeer("AA:04", "other")
        val cache = InMemoryPeerAddressCache()
        val selector =
            PairedWatchSelector(
                FakeTransport(listOf(watch), setOf(watch.address)),
                cache,
                WearLinkProtocol.SERVICE_UUID,
            )
        selector.onConnected(watch)
        assertEquals(watch.address, cache.get())
        // A failure for a different device keeps the proven cache.
        selector.onConnectFailure(other)
        assertEquals(watch.address, cache.get())
        // A failure for the cached watch itself drops it for re-verification.
        selector.onConnectFailure(watch)
        assertEquals(null, cache.get())
    }

    @Test
    fun `reconnect backoff doubles to its ceiling and resets`() {
        // The state machine both loops share: calm, bounded retries.
        val backoff = WearLinkBackoff()
        assertEquals(1_000L, backoff.nextDelayMillis())
        assertEquals(2_000L, backoff.nextDelayMillis())
        assertEquals(4_000L, backoff.nextDelayMillis())
        assertEquals(8_000L, backoff.nextDelayMillis())
        assertEquals(16_000L, backoff.nextDelayMillis())
        assertEquals(30_000L, backoff.nextDelayMillis())
        assertEquals(30_000L, backoff.nextDelayMillis())
        backoff.reset()
        assertEquals(1_000L, backoff.nextDelayMillis())
    }

    @Test
    fun `inconclusive SDP keeps the proven cache, definitive absence drops it`() {
        val watch = BondedPeer("AA:03", "watch")
        val cache = InMemoryPeerAddressCache()
        cache.put(watch.address)

        // SDP gives no answer (watch asleep / fetch timed out): the proven
        // address survives for the next retry — regression test for the
        // link never connecting after the roles change.
        val inconclusive =
            PairedWatchSelector(
                FakeTransport(listOf(watch), emptySet(), unknown = setOf(watch.address)),
                cache,
                WearLinkProtocol.SERVICE_UUID,
            )
        assertEquals(emptyList(), inconclusive.selectPeers())
        assertEquals(watch.address, cache.get())

        // SDP definitively answers without the service: cache drops.
        val absent =
            PairedWatchSelector(
                FakeTransport(listOf(watch), emptySet()),
                cache,
                WearLinkProtocol.SERVICE_UUID,
            )
        assertEquals(emptyList(), absent.selectPeers())
        assertEquals(null, cache.get())
    }

    @Test
    fun `empty SDP cache at first discovery still finds the watch once SDP answers`() {
        val headset = BondedPeer("AA:02", "headset")
        val watch = BondedPeer("AA:03", "watch")
        val cache = InMemoryPeerAddressCache()

        // First rounds: SDP has not answered for anyone yet (cached SDP
        // records start empty), so nothing is dialled and nothing is lost.
        val early =
            PairedWatchSelector(
                FakeTransport(listOf(headset, watch), emptySet(), unknown = setOf(headset.address, watch.address)),
                cache,
                WearLinkProtocol.SERVICE_UUID,
            )
        assertEquals(emptyList(), early.selectPeers())

        // Once SDP answers, only the watch is selected and then cached.
        val selector =
            PairedWatchSelector(
                FakeTransport(listOf(headset, watch), setOf(watch.address)),
                cache,
                WearLinkProtocol.SERVICE_UUID,
            )
        assertEquals(listOf(watch), selector.selectPeers())
        selector.onConnected(watch)
        assertEquals(watch.address, cache.get())
    }

    @Test
    fun `role wire values round trip`() {
        assertEquals(WearLinkRole.PHONE, WearLinkRole.fromWire("phone"))
        assertEquals(WearLinkRole.WATCH, WearLinkRole.fromWire("watch"))
        assertEquals(null, WearLinkRole.fromWire("tablet"))
        assertEquals(null, WearLinkRole.fromWire(null))
    }

    @Test
    fun `cached watch is not double-probed when SDP returns UNKNOWN or ABSENT`() {
        val watch = BondedPeer("AA:03", "watch")
        val other = BondedPeer("AA:04", "other")
        val cache = InMemoryPeerAddressCache()
        cache.put(watch.address)

        val unknownTransport =
            FakeTransport(
                listOf(watch, other),
                emptySet(),
                unknown = setOf(watch.address),
            )
        assertEquals(
            emptyList(),
            PairedWatchSelector(unknownTransport, cache, WearLinkProtocol.SERVICE_UUID).selectPeers(),
        )
        assertEquals(1, unknownTransport.proofCallsByAddress[watch.address])
        assertEquals(1, unknownTransport.proofCallsByAddress[other.address])

        val absentTransport =
            FakeTransport(
                listOf(watch, other),
                setOf(other.address),
            )
        assertEquals(
            listOf(other),
            PairedWatchSelector(absentTransport, cache, WearLinkProtocol.SERVICE_UUID).selectPeers(),
        )
        assertEquals(1, absentTransport.proofCallsByAddress[watch.address])
        assertEquals(1, absentTransport.proofCallsByAddress[other.address])
    }

    @Test
    fun `null EXTRA_UUID classifies as UNKNOWN and only non-null list without service is ABSENT`() {
        val serviceUuid = WearLinkProtocol.SERVICE_UUID
        val otherUuid = UUID.fromString("00001101-0000-1000-8000-00805f9b34fb")
        assertEquals(
            ServiceProof.UNKNOWN,
            AndroidBluetoothTransport.classifySdpUuids(null, serviceUuid),
        )
        assertEquals(
            ServiceProof.ABSENT,
            AndroidBluetoothTransport.classifySdpUuids(emptyList(), serviceUuid),
        )
        assertEquals(
            ServiceProof.ABSENT,
            AndroidBluetoothTransport.classifySdpUuids(listOf(otherUuid), serviceUuid),
        )
        assertEquals(
            ServiceProof.PROVEN,
            AndroidBluetoothTransport.classifySdpUuids(listOf(otherUuid, serviceUuid), serviceUuid),
        )
    }
}
