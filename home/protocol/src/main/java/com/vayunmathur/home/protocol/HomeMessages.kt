package com.vayunmathur.home.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One controllable endpoint on a device: a cluster set on one endpoint id. */
@Serializable
data class EndpointDto(
    val endpointId: Int,
    val clusterIds: List<Int> = emptyList(),
)

/** A room in the hub home. Phones group devices by [id]. */
@Serializable
data class RoomDto(
    val id: String,
    val name: String,
)

/**
 * One device as the hub reports it. [nodeId] is the Matter-shaped node id;
 * attribute values ride separately in [AttributeDto] so a state change does
 * not resend the whole registry.
 */
@Serializable
data class DeviceDto(
    val nodeId: Long,
    val name: String,
    val roomId: String? = null,
    val endpoints: List<EndpointDto> = emptyList(),
    val reachable: Boolean = true,
    // Matter node record, carried so phones show the same lifecycle the
    // TV does. Defaults keep older snapshots decoding identically.
    val backend: String = "HUB_STATE",
    val commissioningState: String = "OPERATIONAL",
    val fabricId: Long? = null,
    val vendorId: Int? = null,
    val productId: Int? = null,
    val deviceType: Int? = null,
)

/** One attribute value. Values are typed strings ("true", "128", "21.5"). */
@Serializable
data class AttributeDto(
    val nodeId: Long,
    val endpointId: Int,
    val clusterId: Int,
    val attributeId: Int,
    val value: String,
)

/** Full hub state: the answer to a hello and the phone's initial render. */
@Serializable
data class HubSnapshotDto(
    val hubId: String,
    val hubName: String,
    val rooms: List<RoomDto> = emptyList(),
    val devices: List<DeviceDto> = emptyList(),
    val attributes: List<AttributeDto> = emptyList(),
)

/**
 * Every message on a hub session. JSON, one message per length-prefixed
 * frame (see [HomeFraming]). Sealed so both ends exhaustively handle the set.
 */
@Serializable
sealed interface HomeMessage {
    /** Phone to hub: open a session. Refused when [protocolVersion] differs. */
    @Serializable
    data class Hello(
        val protocolVersion: Int,
        val clientName: String,
    ) : HomeMessage

    /** Hub to phone: session accepted, with the hub's capabilities. */
    @Serializable
    data class HelloAck(
        val protocolVersion: Int,
        val hubId: String,
        val hubName: String,
        val capabilities: List<String> = emptyList(),
    ) : HomeMessage

    /** Hub to phone: refusal (version mismatch or malformed hello). */
    @Serializable
    data class Refused(
        val reason: String,
    ) : HomeMessage

    /** Hub to phone: full state snapshot (after hello, and on resync). */
    @Serializable
    data class Snapshot(
        val snapshot: HubSnapshotDto,
    ) : HomeMessage

    /** Either end may request a fresh full snapshot. */
    @Serializable
    data object RequestSnapshot : HomeMessage

    /** Hub to phone: one attribute changed. Phones fold it into the snapshot. */
    @Serializable
    data class StateChanged(
        val attribute: AttributeDto,
    ) : HomeMessage

    /**
     * Phone to hub: invoke [commandId] on one endpoint/cluster. [args] holds
     * command arguments as typed strings (for example level as "128").
     */
    @Serializable
    data class InvokeCommand(
        val requestId: Long,
        val nodeId: Long,
        val endpointId: Int,
        val clusterId: Int,
        val commandId: Int,
        val args: Map<String, String> = emptyMap(),
    ) : HomeMessage

    /** Hub to phone: the outcome of an [InvokeCommand] with the same id. */
    @Serializable
    data class CommandResult(
        val requestId: Long,
        val success: Boolean,
        val detail: String = "",
    ) : HomeMessage

    /**
     * Phone to hub: commission the discovered Matter node [nodeId] with
     * the manual pairing [setupCode] the user entered on the phone. The
     * code is used for this attempt only and is never persisted or logged
     * by either end.
     */
    @Serializable
    data class CommissionDevice(
        val requestId: Long,
        val nodeId: Long,
        val setupCode: String,
    ) : HomeMessage

    /** Hub to phone: the outcome of a [CommissionDevice] with the same id. */
    @Serializable
    data class CommissionResult(
        val requestId: Long,
        val success: Boolean,
        val detail: String = "",
    ) : HomeMessage

    /** Liveness: the receiver echoes [Pong] straight back. */
    @Serializable
    data class Ping(
        val nonce: Long,
    ) : HomeMessage

    /** Liveness reply to [Ping]. */
    @Serializable
    data class Pong(
        val nonce: Long,
    ) : HomeMessage

    /** Either end: polite close before hanging up. */
    @Serializable
    data object Bye : HomeMessage
}

/** JSON codec for [HomeMessage]. One instance, shared by both ends. */
object HomeCodec {
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            classDiscriminator = "type"
        }

    fun encode(message: HomeMessage): ByteArray =
        json.encodeToString(HomeMessage.serializer(), message).encodeToByteArray()

    /** Decodes one frame body, or null when it is not a known message. */
    fun decode(body: ByteArray): HomeMessage? =
        try {
            json.decodeFromString(HomeMessage.serializer(), body.decodeToString())
        } catch (_: Exception) {
            null
        }
}

/**
 * `int32be(len)` followed by the payload on a TCP stream, the framing idiom
 * `:cast:protocol` and `:sdk:controller` already use. A frame larger than
 * [MAX_FRAME_BYTES] is refused rather than allocated, so a corrupt length
 * prefix cannot ask for unbounded memory.
 */
object HomeFraming {
    const val MAX_FRAME_BYTES: Int = 1 shl 20

    fun encode(body: ByteArray): ByteArray {
        val out = ByteArray(4 + body.size)
        out[0] = (body.size ushr 24).toByte()
        out[1] = (body.size ushr 16).toByte()
        out[2] = (body.size ushr 8).toByte()
        out[3] = body.size.toByte()
        body.copyInto(out, 4)
        return out
    }

    /**
     * One frame's body from [readInt]/[readFully] primitives, or null at a
     * clean end of stream. Throws on an out-of-bound length: the stream
     * cannot be resynchronised after one.
     */
    fun read(
        readInt: () -> Int,
        readFully: (ByteArray) -> Unit,
    ): ByteArray? {
        val length =
            try {
                readInt()
            } catch (_: Exception) {
                return null
            }
        require(length in 1..MAX_FRAME_BYTES) { "refusing a $length byte home frame" }
        return ByteArray(length).also(readFully)
    }
}
