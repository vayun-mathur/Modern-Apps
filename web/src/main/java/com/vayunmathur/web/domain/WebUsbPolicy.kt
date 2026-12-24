package com.vayunmathur.web.domain

import kotlinx.serialization.Serializable
import java.net.URI
import java.util.Locale

/** W3C WebUSB `USBDeviceFilter` dictionary used to match attached devices. */
@Serializable
data class WebUsbDeviceFilter(
    val vendorId: Int? = null,
    val productId: Int? = null,
    val classCode: Int? = null,
    val subclassCode: Int? = null,
    val protocolCode: Int? = null,
    val serialNumber: String? = null,
)

/** Pure descriptor of a USB endpoint exposed as W3C `USBEndpoint`. */
@Serializable
data class WebUsbEndpointDescriptor(
    val endpointNumber: Int,
    val direction: String,
    val type: String,
    val packetSize: Int,
    val address: Int = 0,
)

/** Pure descriptor of a USB alternate interface exposed as W3C `USBAlternateInterface`. */
@Serializable
data class WebUsbAlternateDescriptor(
    val alternateSetting: Int,
    val interfaceClass: Int,
    val interfaceSubclass: Int,
    val interfaceProtocol: Int,
    val interfaceName: String? = null,
    val endpoints: List<WebUsbEndpointDescriptor> = emptyList(),
)

/** Pure descriptor of a USB interface exposed as W3C `USBInterface`. */
@Serializable
data class WebUsbInterfaceDescriptor(
    val interfaceNumber: Int,
    val alternates: List<WebUsbAlternateDescriptor> = emptyList(),
    val selectedAlternateSetting: Int = 0,
    val claimed: Boolean = false,
)

/** Pure descriptor of a USB configuration exposed as W3C `USBConfiguration`. */
@Serializable
data class WebUsbConfigurationDescriptor(
    val configurationValue: Int,
    val configurationName: String? = null,
    val interfaces: List<WebUsbInterfaceDescriptor> = emptyList(),
)

/** Pure immutable snapshot of a USB device and its descriptor tree. */
@Serializable
data class WebUsbDeviceInfo(
    val deviceKey: String,
    val deviceId: Int,
    val deviceName: String,
    val vendorId: Int,
    val productId: Int,
    val deviceClass: Int = 0,
    val deviceSubclass: Int = 0,
    val deviceProtocol: Int = 0,
    val usbVersionMajor: Int = 2,
    val usbVersionMinor: Int = 0,
    val usbVersionSubminor: Int = 0,
    val deviceVersionMajor: Int = 0,
    val deviceVersionMinor: Int = 0,
    val deviceVersionSubminor: Int = 0,
    val manufacturerName: String? = null,
    val productName: String? = null,
    val serialNumber: String? = null,
    val configurations: List<WebUsbConfigurationDescriptor> = emptyList(),
    val activeConfigurationValue: Int? = null,
    val opened: Boolean = false,
)

/**
 * Pure W3C WebUSB security policy, filter matching, and USB descriptor helpers.
 * No Android or Compose dependencies.
 */
object WebUsbPolicy {

    const val ENDPOINT_DIR_MASK = 0x80
    const val ENDPOINT_DIR_IN = 0x80
    const val ENDPOINT_DIR_OUT = 0x00
    const val ENDPOINT_NUMBER_MASK = 0x0F

    const val ENDPOINT_XFER_MASK = 0x03
    const val XFER_CONTROL = 0
    const val XFER_ISOC = 1
    const val XFER_BULK = 2
    const val XFER_INT = 3

    const val REQUEST_CLEAR_FEATURE = 0x01
    const val FEATURE_ENDPOINT_HALT = 0x0000

    private const val DEFAULT_HTTPS_PORT = 443
    private const val DEFAULT_HTTP_PORT = 80

    /**
     * Validates and normalizes [url] to a canonical secure WebUSB origin (`scheme://host[:port]`),
     * or returns `null` if [url] is not a WebUSB-eligible secure context.
     *
     * Allows `https://...` and loopback `http://localhost`, subdomains of `.localhost`,
     * `http://127.0.0.1`, and `http://[::1]` (with optional port). Rejects remote plain `http://`,
     * `file://`, `about:`, `data:`, `blob:`, and malformed URLs.
     */
    fun normalizeWebUsbOrigin(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
        val rawHost = uri.host?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() } ?: return null
        val port = uri.port

        val allowed = when (scheme) {
            "https" -> true
            "http" -> isLoopbackHost(rawHost)
            else -> false
        }
        if (!allowed) return null

        val hostPart = if (rawHost.contains(':') && !rawHost.startsWith('[')) "[$rawHost]" else rawHost
        val includePort = when {
            port < 0 -> false
            scheme == "https" && port == DEFAULT_HTTPS_PORT -> false
            scheme == "http" && port == DEFAULT_HTTP_PORT -> false
            else -> true
        }
        return if (includePort) "$scheme://$hostPart:$port" else "$scheme://$hostPart"
    }

    /** Whether [url] is a secure context permitted to access `navigator.usb`. */
    fun isWebUsbAllowedOrigin(url: String?): Boolean = normalizeWebUsbOrigin(url) != null

    private fun isLoopbackHost(host: String): Boolean {
        val unbracketed = host.removePrefix("[").removeSuffix("]")
        return unbracketed == "localhost" ||
            unbracketed.endsWith(".localhost") ||
            unbracketed == "127.0.0.1" ||
            unbracketed == "::1" ||
            unbracketed == "0:0:0:0:0:0:0:1"
    }

    /**
     * Builds a stable permission key for a USB device.
     * Devices with a non-blank serial number keep the same key across USB port replugs;
     * serial-less devices fall back to VID:PID + OS device path.
     */
    fun buildDeviceKey(
        vendorId: Int,
        productId: Int,
        serialNumber: String?,
        deviceName: String,
    ): String {
        val vid = vendorId and 0xFFFF
        val pid = productId and 0xFFFF
        val serial = serialNumber?.trim()?.takeIf { it.isNotEmpty() }
        return if (serial != null) {
            "$vid:$pid:s:$serial"
        } else {
            "$vid:$pid:p:$deviceName"
        }
    }

    /**
     * Matches [device] against a single W3C `USBDeviceFilter` per W3C WebUSB §6.1:
     * - `vendorId`, `productId`, `serialNumber` match the device directly when present.
     * - `classCode` (with optional `subclassCode` and `protocolCode`) matches EITHER the device
     *   descriptor OR any alternate interface descriptor across any configuration.
     */
    fun matchesWebUsbFilter(
        device: WebUsbDeviceInfo,
        filter: WebUsbDeviceFilter,
    ): Boolean {
        if (filter.vendorId != null && device.vendorId != filter.vendorId) return false
        if (filter.productId != null && device.productId != filter.productId) return false
        if (filter.serialNumber != null && device.serialNumber != filter.serialNumber) return false

        if (filter.classCode != null) {
            val deviceMatches = device.deviceClass == filter.classCode &&
                (filter.subclassCode == null || device.deviceSubclass == filter.subclassCode) &&
                (filter.protocolCode == null || device.deviceProtocol == filter.protocolCode)
            if (deviceMatches) return true

            val interfaceMatches = device.configurations.any { config ->
                config.interfaces.any { iface ->
                    iface.alternates.any { alt ->
                        alt.interfaceClass == filter.classCode &&
                            (filter.subclassCode == null || alt.interfaceSubclass == filter.subclassCode) &&
                            (filter.protocolCode == null || alt.interfaceProtocol == filter.protocolCode)
                    }
                }
            }
            if (!interfaceMatches) return false
        }
        return true
    }

    /**
     * Matches [device] against W3C `requestDevice({ filters, exclusionFilters })`:
     * an empty [filters] list matches all devices; any matching exclusion filter disqualifies it.
     */
    fun matchesWebUsbRequest(
        device: WebUsbDeviceInfo,
        filters: List<WebUsbDeviceFilter>,
        exclusionFilters: List<WebUsbDeviceFilter> = emptyList(),
    ): Boolean {
        val included = filters.isEmpty() || filters.any { matchesWebUsbFilter(device, it) }
        if (!included) return false
        return exclusionFilters.none { matchesWebUsbFilter(device, it) }
    }

    /**
     * Packs the USB 2.0 `bmRequestType` byte for `controlTransferIn` / `controlTransferOut`.
     *
     * Bit 7: direction (`"in"` = `0x80`, `"out"` = `0x00`)
     * Bits 6..5: requestType (`"standard"` = `0x00`, `"class"` = `0x20`, `"vendor"` = `0x40`)
     * Bits 4..0: recipient (`"device"` = `0x00`, `"interface"` = `0x01`, `"endpoint"` = `0x02`, `"other"` = `0x03`)
     */
    fun packControlRequestType(
        direction: String,
        requestType: String,
        recipient: String,
    ): Int {
        val dirBit = when (direction.lowercase(Locale.ROOT)) {
            "in" -> ENDPOINT_DIR_IN
            "out" -> ENDPOINT_DIR_OUT
            else -> throw IllegalArgumentException("Invalid USB direction: $direction")
        }
        val typeBits = when (requestType.lowercase(Locale.ROOT)) {
            "standard" -> 0x00
            "class" -> 0x20
            "vendor" -> 0x40
            else -> throw IllegalArgumentException("Invalid USB requestType: $requestType")
        }
        val recipientBits = when (recipient.lowercase(Locale.ROOT)) {
            "device" -> 0x00
            "interface" -> 0x01
            "endpoint" -> 0x02
            "other" -> 0x03
            else -> throw IllegalArgumentException("Invalid USB recipient: $recipient")
        }
        return dirBit or typeBits or recipientBits
    }

    /** Packs a USB endpoint address (`wIndex` for `CLEAR_FEATURE(ENDPOINT_HALT)`). */
    fun packEndpointAddress(direction: String, endpointNumber: Int): Int {
        require(endpointNumber in 0..ENDPOINT_NUMBER_MASK) {
            "Invalid USB endpointNumber: $endpointNumber"
        }
        val dirBit = when (direction.lowercase(Locale.ROOT)) {
            "in" -> ENDPOINT_DIR_IN
            "out" -> ENDPOINT_DIR_OUT
            else -> throw IllegalArgumentException("Invalid USB direction: $direction")
        }
        return dirBit or (endpointNumber and ENDPOINT_NUMBER_MASK)
    }

    /** Extracts the 4-bit endpoint number from a raw USB endpoint address byte. */
    fun parseEndpointNumber(address: Int): Int = address and ENDPOINT_NUMBER_MASK

    /** Extracts the W3C direction (`"in"` or `"out"`) from a raw USB endpoint address byte. */
    fun parseEndpointDirection(address: Int): String =
        if ((address and ENDPOINT_DIR_MASK) != 0) "in" else "out"

    /** Maps a raw USB endpoint `bmAttributes` byte to W3C `USBEndpointType`. */
    fun parseEndpointType(attributes: Int): String = when (attributes and ENDPOINT_XFER_MASK) {
        XFER_CONTROL -> "control"
        XFER_ISOC -> "isochronous"
        XFER_BULK -> "bulk"
        XFER_INT -> "interrupt"
        else -> "bulk"
    }

    /** Parses an Android `UsbDevice.version` string (e.g. `"2.0"`, `"2.10"`, `"3.1"`) into `(major, minor, subminor)`. */
    fun parseUsbVersion(version: String?): Triple<Int, Int, Int> {
        if (version.isNullOrBlank()) return Triple(2, 0, 0)
        val parts = version.trim().split('.')
        val major = parts.getOrNull(0)?.toIntOrNull() ?: return Triple(2, 0, 0)
        val frac = parts.getOrNull(1).orEmpty()
        return when (frac.length) {
            0 -> Triple(major, 0, 0)
            1 -> Triple(major, frac.toIntOrNull() ?: 0, 0)
            else -> Triple(
                major,
                frac[0].digitToIntOrNull() ?: 0,
                frac[1].digitToIntOrNull() ?: 0,
            )
        }
    }

    /** Decodes a 16-bit USB BCD version (`0xJJMN`, e.g. `0x0210` -> `(2, 1, 0)`). */
    fun parseBcdVersion(bcd: Int): Triple<Int, Int, Int> {
        val majorTens = (bcd ushr 12) and 0xF
        val majorOnes = (bcd ushr 8) and 0xF
        val minor = (bcd ushr 4) and 0xF
        val subminor = bcd and 0xF
        return Triple(majorTens * 10 + majorOnes, minor, subminor)
    }

    /** Extracts `(bcdUSB, bcdDevice)` from a raw 18-byte USB device descriptor when available. */
    fun parseRawDeviceVersions(rawDescriptors: ByteArray?): Pair<Triple<Int, Int, Int>, Triple<Int, Int, Int>>? {
        if (rawDescriptors == null || rawDescriptors.size < 14) return null
        val bcdUsb = (rawDescriptors[2].toInt() and 0xFF) or ((rawDescriptors[3].toInt() and 0xFF) shl 8)
        val bcdDevice = (rawDescriptors[12].toInt() and 0xFF) or ((rawDescriptors[13].toInt() and 0xFF) shl 8)
        return parseBcdVersion(bcdUsb) to parseBcdVersion(bcdDevice)
    }

    /** Formats a device's USB Vendor ID and Product ID as uppercase hex `VID:PID`. */
    fun formatVidPid(vendorId: Int, productId: Int): String =
        "%04X:%04X".format(Locale.ROOT, vendorId and 0xFFFF, productId and 0xFFFF)
}
