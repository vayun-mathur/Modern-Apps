package com.vayunmathur.library.wearlink

import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/** A bonded peer candidate, as the platform Bluetooth stack reports it. */
data class BondedPeer(val address: String, val label: String)

/**
 * One connected byte stream. Behind this seam the Android implementation is
 * a BluetoothSocket; unit tests use in-memory pipes. All IO on these streams
 * is blocking and must run off the main thread (the node enforces that).
 */
interface WearLinkSocket : Closeable {
    val input: InputStream
    val output: OutputStream
    val peerLabel: String
}

interface WearLinkServerSocket : Closeable {
    /** Blocking accept; throws/returns via close from another thread. */
    fun accept(): WearLinkSocket
}

/**
 * Platform Bluetooth seam. Implementations must only ever talk to bonded
 * devices (no discovery): the Wear OS companion is bonded by the system.
 */
interface WearLinkTransport {
    /** True when a Bluetooth adapter exists and is powered on. */
    fun isAvailable(): Boolean

    /** Currently bonded devices; empty when permission is missing. */
    fun bondedPeers(): List<BondedPeer>

    /** Blocking RFCOMM connect to [peer] for [serviceUuid]. */
    fun connect(peer: BondedPeer, serviceUuid: UUID): WearLinkSocket

    /** Blocking-accept RFCOMM server for [serviceUuid]. */
    fun listen(serviceUuid: UUID, serviceName: String): WearLinkServerSocket

    /**
     * True when SDP proves [peer] offers [serviceUuid]. The phone dials
     * only peers that pass this proof; fakes answer from their fixture set.
     */
    fun hasService(peer: BondedPeer, serviceUuid: UUID): Boolean =
        serviceProof(peer, serviceUuid) == ServiceProof.PROVEN

    /**
     * SDP proof state for [peer]/[serviceUuid]. [ServiceProof.UNKNOWN]
     * means SDP gave no definitive answer (timeout, refusal, peer asleep):
     * that is not proof of absence, so callers must retry later and must
     * not drop a previously proven address over it. The default is
     * conservative: only an explicit [hasService] true is proof.
     */
    fun serviceProof(peer: BondedPeer, serviceUuid: UUID): ServiceProof = ServiceProof.UNKNOWN
}

/** Definitive SDP outcomes for a bonded peer; see [WearLinkTransport.serviceProof]. */
enum class ServiceProof {
    /** SDP answered and offers the service. */
    PROVEN,

    /** SDP answered and does not offer the service. */
    ABSENT,

    /** SDP gave no definitive answer; retry later. */
    UNKNOWN,
}
