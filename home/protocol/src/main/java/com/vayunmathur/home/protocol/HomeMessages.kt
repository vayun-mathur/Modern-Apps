package com.vayunmathur.home.protocol

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.EOFException

/** One controllable endpoint on a device: a cluster set on one endpoint id. */
@Serializable
data class EndpointDto(
    val endpointId: Int,
    val clusterIds: List<Int> = emptyList(),
)

/** A room in the hub home. Clients group devices by [id]. */
@Serializable
data class RoomDto(
    val id: String,
    val name: String,
)

/**
 * One device as the hub reports it. [nodeId] is the Matter node id;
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
    val backend: String = "MATTER_NODE",
    val commissioningState: String = "OPERATIONAL",
    val fabricId: Long? = null,
    val vendorId: Int? = null,
    val productId: Int? = null,
    val deviceType: Int? = null,
)

/** One attribute value. Values are typed strings ("true", "128", "2150"). */
@Serializable
data class AttributeDto(
    val nodeId: Long,
    val endpointId: Int,
    val clusterId: Int,
    val attributeId: Int,
    val value: String,
)

/** Read-only health metadata reported by the hardware Matter hub. */
@Serializable
data class HubInfoDto(
    val firmwareVersion: String = "",
    val wifiSsid: String = "",
    val threadActive: Boolean = false,
    val threadChannel: Int? = null,
    val threadNetworkName: String = "",
)

/** Full hub state: the answer to a hello and the client's initial render. */
@Serializable
data class HubSnapshotDto(
    val hubId: String,
    val hubName: String,
    val rooms: List<RoomDto> = emptyList(),
    val devices: List<DeviceDto> = emptyList(),
    val attributes: List<AttributeDto> = emptyList(),
    val hubInfo: HubInfoDto? = null,
)

/**
 * Every message on a hub session. JSON, one message per length-prefixed
 * frame (see [HomeFraming]). Short `@SerialName` tags keep frames compact and
 * independent of Kotlin package names for the RW612 C firmware.
 */
@Serializable
sealed interface HomeMessage {
    /** Client to hub: open a session. Refused when [protocolVersion] differs. */
    @Serializable
    @SerialName("hello")
    data class Hello(
        val protocolVersion: Int,
        val clientName: String,
    ) : HomeMessage

    /** Hub to client: session accepted, with the hub's capabilities. */
    @Serializable
    @SerialName("hello_ack")
    data class HelloAck(
        val protocolVersion: Int,
        val hubId: String,
        val hubName: String,
        val capabilities: List<String> = emptyList(),
    ) : HomeMessage

    /** Hub to client: refusal (version mismatch or malformed hello). */
    @Serializable
    @SerialName("refused")
    data class Refused(
        val reason: String,
    ) : HomeMessage

    /** Hub to client: full state snapshot (after hello, and on resync). */
    @Serializable
    @SerialName("snapshot")
    data class Snapshot(
        val snapshot: HubSnapshotDto,
    ) : HomeMessage

    /** Either end may request a fresh full snapshot. */
    @Serializable
    @SerialName("request_snapshot")
    data object RequestSnapshot : HomeMessage

    /** Hub to client: one attribute changed. Clients fold it into the snapshot. */
    @Serializable
    @SerialName("state_changed")
    data class StateChanged(
        val attribute: AttributeDto,
    ) : HomeMessage

    /**
     * Client to hub: invoke [commandId] on one endpoint/cluster. [args] holds
     * command arguments as typed strings (for example level as "128").
     */
    @Serializable
    @SerialName("invoke_command")
    data class InvokeCommand(
        val requestId: Long,
        val nodeId: Long,
        val endpointId: Int,
        val clusterId: Int,
        val commandId: Int,
        val args: Map<String, String> = emptyMap(),
    ) : HomeMessage

    /** Hub to client: the outcome of an [InvokeCommand] or registry edit with the same id. */
    @Serializable
    @SerialName("command_result")
    data class CommandResult(
        val requestId: Long,
        val success: Boolean,
        val detail: String = "",
    ) : HomeMessage

    /** Client to hub: commission an already-discovered Matter node [nodeId]. */
    @Serializable
    @SerialName("commission_device")
    data class CommissionDevice(
        val requestId: Long,
        val nodeId: Long,
        val setupCode: String,
    ) : HomeMessage

    /**
     * Client to hub: commission a brand-new Matter-over-Thread or
     * Matter-over-Wi-Fi device using its QR payload (`MT:...`) or 11/21-digit
     * manual pairing code.
     */
    @Serializable
    @SerialName("commission_by_payload")
    data class CommissionByPayload(
        val requestId: Long,
        val payload: String,
        val wifiSsid: String = "",
        val wifiPsk: String = "",
        val name: String = "",
        val roomId: String? = null,
    ) : HomeMessage

    /** Hub to client: the outcome of a commissioning request with the same id. */
    @Serializable
    @SerialName("commission_result")
    data class CommissionResult(
        val requestId: Long,
        val success: Boolean,
        val detail: String = "",
        val nodeId: Long? = null,
    ) : HomeMessage

    /** Client to hub: rename one commissioned device. */
    @Serializable
    @SerialName("rename_device")
    data class RenameDevice(
        val requestId: Long,
        val nodeId: Long,
        val name: String,
    ) : HomeMessage

    /** Client to hub: assign a device to [roomId] (or null to unassign). */
    @Serializable
    @SerialName("assign_room")
    data class AssignRoom(
        val requestId: Long,
        val nodeId: Long,
        val roomId: String? = null,
    ) : HomeMessage

    /** Client to hub: remove/unpair a device from the hub's Matter fabric. */
    @Serializable
    @SerialName("remove_device")
    data class RemoveDevice(
        val requestId: Long,
        val nodeId: Long,
    ) : HomeMessage

    /** Client to hub: create or rename a room on the hub. */
    @Serializable
    @SerialName("upsert_room")
    data class UpsertRoom(
        val requestId: Long,
        val room: RoomDto,
    ) : HomeMessage

    /** Client to hub: delete a room (devices in it become unassigned). */
    @Serializable
    @SerialName("delete_room")
    data class DeleteRoom(
        val requestId: Long,
        val roomId: String,
    ) : HomeMessage

    /** Client to hub: open an enhanced commissioning window for multi-admin sharing. */
    @Serializable
    @SerialName("open_commissioning_window")
    data class OpenCommissioningWindow(
        val requestId: Long,
        val nodeId: Long,
    ) : HomeMessage

    /** Hub to client: one-time sharing payload returned for [OpenCommissioningWindow]. */
    @Serializable
    @SerialName("commissioning_window_result")
    data class CommissioningWindowResult(
        val requestId: Long,
        val success: Boolean,
        val manualCode: String = "",
        val qrCode: String = "",
        val detail: String = "",
    ) : HomeMessage

    /** Client to hub: change the hub's friendly name. */
    @Serializable
    @SerialName("rename_hub")
    data class RenameHub(
        val requestId: Long,
        val hubName: String,
    ) : HomeMessage

    /** Liveness: the receiver echoes [Pong] straight back. */
    @Serializable
    @SerialName("ping")
    data class Ping(
        val nonce: Long,
    ) : HomeMessage

    /** Liveness reply to [Ping]. */
    @Serializable
    @SerialName("pong")
    data class Pong(
        val nonce: Long,
    ) : HomeMessage

    /** Either end: polite close before hanging up. */
    @Serializable
    @SerialName("bye")
    data object Bye : HomeMessage
}

/** JSON codec for [HomeMessage]. One instance, shared by clients and hub. */
object HomeCodec {
    private const val MAX_JSON_DEPTH = 64

    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            classDiscriminator = "type"
        }

    fun encode(message: HomeMessage): ByteArray =
        json.encodeToString(HomeMessage.serializer(), message).encodeToByteArray()

    /** Decodes one frame body, or null when it is oversized, malformed, or not a known message. */
    fun decode(body: ByteArray): HomeMessage? {
        if (body.isEmpty() || body.size > HomeFraming.MAX_FRAME_BYTES) return null
        val text = body.decodeToString()
        if (!withinJsonDepth(text, MAX_JSON_DEPTH)) return null
        return try {
            json.decodeFromString(HomeMessage.serializer(), text)
        } catch (_: Exception) {
            null
        }
    }
}

/** Rejects deeply nested JSON before the recursive parser can overflow the stack. */
internal fun withinJsonDepth(
    text: String,
    maxDepth: Int,
): Boolean {
    var depth = 0
    var inString = false
    var escaped = false
    for (ch in text) {
        if (inString) {
            if (escaped) {
                escaped = false
            } else if (ch == '\\') {
                escaped = true
            } else if (ch == '"') {
                inString = false
            }
            continue
        }
        when (ch) {
            '"' -> inString = true
            '{', '[' -> {
                depth++
                if (depth > maxDepth) return false
            }
            '}', ']' -> if (depth > 0) depth--
        }
    }
    return true
}

/**
 * `int32be(len)` followed by the payload on a TCP stream, the framing idiom
 * `:cast:protocol` and `:sdk:controller` already use. A frame larger than
 * [MAX_FRAME_BYTES] is refused rather than allocated, so a corrupt length
 * prefix cannot ask for unbounded memory.
 */
object HomeFraming {
    const val MAX_FRAME_BYTES: Int = 1 shl 20
    private const val HEADER_BYTES: Int = 4
    private const val SHIFT_BYTE_3: Int = 24
    private const val SHIFT_BYTE_2: Int = 16
    private const val SHIFT_BYTE_1: Int = 8
    private const val HEADER_LAST_INDEX: Int = 3

    fun encode(body: ByteArray): ByteArray {
        require(body.size in 1..MAX_FRAME_BYTES) { "refusing to encode a ${body.size} byte home frame" }
        val out = ByteArray(HEADER_BYTES + body.size)
        out[0] = (body.size ushr SHIFT_BYTE_3).toByte()
        out[1] = (body.size ushr SHIFT_BYTE_2).toByte()
        out[2] = (body.size ushr SHIFT_BYTE_1).toByte()
        out[HEADER_LAST_INDEX] = body.size.toByte()
        body.copyInto(out, HEADER_BYTES)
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
            } catch (e: CancellationException) {
                throw e
            } catch (_: EOFException) {
                return null
            }
        require(length in 1..MAX_FRAME_BYTES) { "refusing a $length byte home frame" }
        return ByteArray(length).also(readFully)
    }
}
