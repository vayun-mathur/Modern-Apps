package com.vayunmathur.web.domain

import kotlinx.serialization.Serializable
import java.util.Locale

/** W3C Web Bluetooth `BluetoothLEScanFilterInit`. */
@Serializable
data class WebBluetoothLeScanFilter(
    val services: List<String> = emptyList(),
    val name: String? = null,
    val namePrefix: String? = null,
    val manufacturerIds: List<Int> = emptyList(),
)

/** Pure immutable snapshot of a discovered or granted BLE device. */
@Serializable
data class WebBluetoothDeviceInfo(
    val id: String,
    val name: String? = null,
    val rssi: Int = 0,
    val advertisedServices: List<String> = emptyList(),
    val manufacturerIds: List<Int> = emptyList(),
)

/** Pure immutable snapshot of a BLE GATT service. */
@Serializable
data class WebBluetoothServiceInfo(
    val uuid: String,
    val isPrimary: Boolean = true,
)

/** W3C `BluetoothCharacteristicProperties` bitmask expansion. */
@Serializable
data class WebBluetoothCharacteristicProperties(
    val broadcast: Boolean = false,
    val read: Boolean = false,
    val writeWithoutResponse: Boolean = false,
    val write: Boolean = false,
    val notify: Boolean = false,
    val indicate: Boolean = false,
    val authenticatedSignedWrites: Boolean = false,
    val reliableWrite: Boolean = false,
    val writableAuxiliaries: Boolean = false,
)

/** Pure immutable snapshot of a BLE GATT characteristic. */
@Serializable
data class WebBluetoothCharacteristicInfo(
    val uuid: String,
    val serviceUuid: String,
    val properties: WebBluetoothCharacteristicProperties,
)

/**
 * Pure W3C Web Bluetooth UUID canonicalization, BLE scan filter matching, and
 * GATT characteristic property decoding.
 */
object WebBluetoothPolicy {

    const val BLUETOOTH_BASE_UUID_SUFFIX = "-0000-1000-8000-00805f9b34fb"
    const val CCCD_UUID = "00002902-0000-1000-8000-00805f9b34fb"

    private val FULL_UUID_REGEX = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
    private val HEX_SHORT_REGEX = Regex("^(?:0x)?([0-9a-f]{1,8})$")

    /** Standard Bluetooth SIG GATT service & characteristic aliases accepted by W3C Web Bluetooth. */
    private val STANDARD_ALIASES: Map<String, Int> = mapOf(
        // Standard GATT services
        "generic_access" to 0x1800,
        "generic_attribute" to 0x1801,
        "immediate_alert" to 0x1802,
        "link_loss" to 0x1803,
        "tx_power" to 0x1804,
        "current_time" to 0x1805,
        "health_thermometer" to 0x1809,
        "device_information" to 0x180A,
        "heart_rate" to 0x180D,
        "battery_service" to 0x180F,
        "blood_pressure" to 0x1810,
        "human_interface_device" to 0x1812,
        "cycling_speed_and_cadence" to 0x1816,
        "cycling_power" to 0x1818,
        "location_and_navigation" to 0x1819,
        "environmental_sensing" to 0x181A,
        "body_composition" to 0x181B,
        "weight_scale" to 0x181D,
        "fitness_machine" to 0x1826,
        // Standard GATT characteristics
        "gap.device_name" to 0x2A00,
        "gap.appearance" to 0x2A01,
        "battery_level" to 0x2A19,
        "temperature_measurement" to 0x2A1C,
        "manufacturer_name_string" to 0x2A29,
        "model_number_string" to 0x2A24,
        "serial_number_string" to 0x2A25,
        "hardware_revision_string" to 0x2A27,
        "firmware_revision_string" to 0x2A26,
        "software_revision_string" to 0x2A28,
        "heart_rate_measurement" to 0x2A37,
        "body_sensor_location" to 0x2A38,
        "heart_rate_control_point" to 0x2A39,
    )

    /**
     * Canonicalizes a W3C `BluetoothServiceUUID` / `BluetoothCharacteristicUUID` value
     * (standard alias, 16-bit/32-bit integer or hex string, or 128-bit UUID) into a
     * lowercase canonical 128-bit UUID string, or returns `null` if invalid.
     */
    fun canonicalizeUuid(raw: String?): String? {
        val trimmed = raw?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return null
        STANDARD_ALIASES[trimmed]?.let { return expandShortUuid(it) }
        if (FULL_UUID_REGEX.matches(trimmed)) return trimmed
        // Decimal integer string (e.g. JS number 0x180F -> "6159")
        trimmed.toLongOrNull()?.let { num ->
            if (num in 0L..0xFFFF_FFFFL) return expandShortUuid(num.toInt())
        }
        val hexMatch = HEX_SHORT_REGEX.matchEntire(trimmed)
        if (hexMatch != null) {
            val hex = hexMatch.groupValues[1]
            if (trimmed.startsWith("0x") || hex.length == 4 || hex.length == 8) {
                val parsed = hex.toLongOrNull(16) ?: return null
                return expandShortUuid(parsed.toInt())
            }
        }
        return null
    }

    /** Expands a 16-bit or 32-bit Bluetooth SIG UUID into the canonical 128-bit Bluetooth Base UUID. */
    fun expandShortUuid(shortUuid: Int): String =
        "%08x%s".format(Locale.ROOT, shortUuid.toLong() and 0xFFFF_FFFFL, BLUETOOTH_BASE_UUID_SUFFIX)

    /** Matches a discovered BLE device against one W3C `BluetoothLEScanFilterInit`. */
    fun matchesFilter(device: WebBluetoothDeviceInfo, filter: WebBluetoothLeScanFilter): Boolean {
        val hasAnyCriterion = filter.services.isNotEmpty() ||
            filter.name != null ||
            filter.namePrefix != null ||
            filter.manufacturerIds.isNotEmpty()
        if (!hasAnyCriterion) return false

        if (filter.name != null && device.name != filter.name) return false
        if (filter.namePrefix != null) {
            val devName = device.name ?: return false
            if (!devName.startsWith(filter.namePrefix)) return false
        }
        if (filter.services.isNotEmpty()) {
            val deviceServices = device.advertisedServices.mapNotNull(::canonicalizeUuid).toSet()
            val requiredServices = filter.services.mapNotNull(::canonicalizeUuid)
            if (requiredServices.isEmpty() || !deviceServices.containsAll(requiredServices)) return false
        }
        if (filter.manufacturerIds.isNotEmpty()) {
            if (!device.manufacturerIds.containsAll(filter.manufacturerIds)) return false
        }
        return true
    }

    /** Matches a discovered BLE device against `requestDevice({ filters, acceptAllDevices })`. */
    fun matchesRequest(
        device: WebBluetoothDeviceInfo,
        filters: List<WebBluetoothLeScanFilter>,
        acceptAllDevices: Boolean,
    ): Boolean {
        if (acceptAllDevices) return true
        if (filters.isEmpty()) return false
        return filters.any { matchesFilter(device, it) }
    }

    /** Collects the canonical set of GATT service UUIDs an origin is allowed to access on a device. */
    fun allowedServiceUuids(
        filters: List<WebBluetoothLeScanFilter>,
        optionalServices: List<String>,
    ): Set<String> = buildSet {
        filters.forEach { filter ->
            filter.services.mapNotNullTo(this, ::canonicalizeUuid)
        }
        optionalServices.mapNotNullTo(this, ::canonicalizeUuid)
    }

    /** Decodes an Android `BluetoothGattCharacteristic.properties` bitmask into W3C properties. */
    fun decodeCharacteristicProperties(mask: Int): WebBluetoothCharacteristicProperties =
        WebBluetoothCharacteristicProperties(
            broadcast = (mask and 0x01) != 0,
            read = (mask and 0x02) != 0,
            writeWithoutResponse = (mask and 0x04) != 0,
            write = (mask and 0x08) != 0,
            notify = (mask and 0x10) != 0,
            indicate = (mask and 0x20) != 0,
            authenticatedSignedWrites = (mask and 0x40) != 0,
            reliableWrite = (mask and 0x80) != 0,
            writableAuxiliaries = (mask and 0x100) != 0,
        )
}
