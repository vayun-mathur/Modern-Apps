package com.vayunmathur.home.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * BLE GATT Wi-Fi provisioning contract for the Wi-Fi-only hardware Matter hub.
 *
 * Mirrored byte-for-byte in `firmware/matter-hub/src/hub_ble_contract.h`.
 * On first boot (or after a factory reset) with no stored Wi-Fi credentials,
 * the hub advertises [SERVICE_UUID] under a name prefixed with
 * [ADVERTISED_NAME_PREFIX]. The phone client connects over GATT, reads
 * [CHAR_INFO_UUID], writes [HubWifiProvision] JSON to [CHAR_PROVISION_UUID],
 * and watches [CHAR_STATUS_UUID] notifications until the hub joins Wi-Fi and
 * starts advertising `_ma-home._tcp`.
 */
object HubBleContract {
    /** Primary GATT service advertised by an unprovisioned hub. */
    const val SERVICE_UUID = "7d3e0001-8c4a-4b1e-9a2d-5e6f7a8b9c0d"

    /** READ characteristic: UTF-8 JSON [HubBleInfo]. */
    const val CHAR_INFO_UUID = "7d3e0002-8c4a-4b1e-9a2d-5e6f7a8b9c0d"

    /** WRITE characteristic: UTF-8 JSON [HubWifiProvision]. */
    const val CHAR_PROVISION_UUID = "7d3e0003-8c4a-4b1e-9a2d-5e6f7a8b9c0d"

    /** READ + NOTIFY characteristic: UTF-8 JSON [HubProvisionStatus]. */
    const val CHAR_STATUS_UUID = "7d3e0004-8c4a-4b1e-9a2d-5e6f7a8b9c0d"

    /** Standard Bluetooth CCCD UUID used to enable notifications on [CHAR_STATUS_UUID]. */
    const val CCCD_UUID = "00002902-0000-1000-8000-00805f9b34fb"

    /** BLE local-name prefix advertised by unprovisioned hardware hubs. */
    const val ADVERTISED_NAME_PREFIX = "MA-Hub-"

    /** Provisioning status values carried in [HubProvisionStatus.state]. */
    const val STATE_IDLE = "IDLE"
    const val STATE_CONNECTING = "CONNECTING"
    const val STATE_CONNECTED = "CONNECTED"
    const val STATE_FAILED = "FAILED"

    /** Maximum Wi-Fi SSID length per IEEE 802.11. */
    const val MAX_SSID_BYTES = 32

    /** Maximum WPA2/WPA3 passphrase length. */
    const val MAX_PSK_BYTES = 64
}

/** Hub identity and state read from [HubBleContract.CHAR_INFO_UUID]. */
@Serializable
data class HubBleInfo(
    val hubId: String,
    val hubName: String = "Matter Hub",
    val firmwareVersion: String = "",
    val wifiState: String = HubBleContract.STATE_IDLE,
)

/** Credentials written to [HubBleContract.CHAR_PROVISION_UUID]. */
@Serializable
data class HubWifiProvision(
    val ssid: String,
    val psk: String = "",
    val hubName: String = "",
)

/** Live status notified by [HubBleContract.CHAR_STATUS_UUID]. */
@Serializable
data class HubProvisionStatus(
    val state: String,
    val hubId: String = "",
    val ip: String = "",
    val port: Int = HomeContract.DEFAULT_PORT,
    val detail: String = "",
)

/** JSON codec for the BLE provisioning characteristics. */
object HubBleCodec {
    private const val MAX_BLE_PAYLOAD_BYTES = 4096
    private const val MAX_JSON_DEPTH = 32

    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

    fun encodeInfo(info: HubBleInfo): ByteArray = json.encodeToString(HubBleInfo.serializer(), info).encodeToByteArray()

    fun decodeInfo(bytes: ByteArray): HubBleInfo? = decodeBounded(bytes, HubBleInfo.serializer())

    fun encodeProvision(request: HubWifiProvision): ByteArray =
        json.encodeToString(HubWifiProvision.serializer(), request).encodeToByteArray()

    fun decodeProvision(bytes: ByteArray): HubWifiProvision? =
        decodeBounded(bytes, HubWifiProvision.serializer())

    fun encodeStatus(status: HubProvisionStatus): ByteArray =
        json.encodeToString(HubProvisionStatus.serializer(), status).encodeToByteArray()

    fun decodeStatus(bytes: ByteArray): HubProvisionStatus? =
        decodeBounded(bytes, HubProvisionStatus.serializer())

    private fun <T> decodeBounded(
        bytes: ByteArray,
        serializer: kotlinx.serialization.KSerializer<T>,
    ): T? {
        if (bytes.isEmpty() || bytes.size > MAX_BLE_PAYLOAD_BYTES) return null
        val text = bytes.decodeToString()
        if (!withinJsonDepth(text, MAX_JSON_DEPTH)) return null
        return try {
            json.decodeFromString(serializer, text)
        } catch (_: Exception) {
            null
        }
    }
}
