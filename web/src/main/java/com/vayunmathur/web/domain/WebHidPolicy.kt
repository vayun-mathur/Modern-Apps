package com.vayunmathur.web.domain

import kotlinx.serialization.Serializable

/** W3C WebHID `HIDDeviceFilter` dictionary. */
@Serializable
data class WebHidDeviceFilter(
    val vendorId: Int? = null,
    val productId: Int? = null,
    val usagePage: Int? = null,
    val usage: Int? = null,
)

/** Minimal W3C `HIDReportItem` descriptor extracted from a HID report descriptor. */
@Serializable
data class WebHidReportItem(
    val isAbsolute: Boolean = true,
    val isArray: Boolean = false,
    val isBufferedBytes: Boolean = false,
    val isConstant: Boolean = false,
    val isLinear: Boolean = true,
    val isRange: Boolean = false,
    val isVolatile: Boolean = false,
    val hasNull: Boolean = false,
    val hasPreferredState: Boolean = true,
    val wrap: Boolean = false,
    val usages: List<Int> = emptyList(),
    val usageMinimum: Int = 0,
    val usageMaximum: Int = 0,
    val reportSize: Int = 0,
    val reportCount: Int = 0,
    val logicalMinimum: Int = 0,
    val logicalMaximum: Int = 0,
)

/** W3C `HIDReportInfo` grouping report items under a `reportId`. */
@Serializable
data class WebHidReportInfo(
    val reportId: Int = 0,
    val items: List<WebHidReportItem> = emptyList(),
)

/** W3C `HIDCollectionInfo` top-level collection parsed from a HID report descriptor. */
@Serializable
data class WebHidCollectionInfo(
    val usagePage: Int,
    val usage: Int,
    val type: Int = 1,
    val children: List<WebHidCollectionInfo> = emptyList(),
    val inputReports: List<WebHidReportInfo> = emptyList(),
    val outputReports: List<WebHidReportInfo> = emptyList(),
    val featureReports: List<WebHidReportInfo> = emptyList(),
)

/** Pure immutable snapshot of a USB HID interface exposed as a W3C `HIDDevice`. */
@Serializable
data class WebHidDeviceInfo(
    val deviceKey: String,
    val deviceId: Int,
    val vendorId: Int,
    val productId: Int,
    val productName: String = "",
    val manufacturerName: String? = null,
    val interfaceNumber: Int,
    val inEndpointNumber: Int? = null,
    val inPacketSize: Int = 64,
    val outEndpointNumber: Int? = null,
    val outPacketSize: Int = 64,
    val opened: Boolean = false,
    val collections: List<WebHidCollectionInfo> = emptyList(),
)

/**
 * Pure W3C WebHID policy, USB HID interface discovery, HID Report Descriptor parser,
 * and `GET_REPORT`/`SET_REPORT` control-transfer helpers.
 */
object WebHidPolicy {

    const val USB_CLASS_HID = 0x03

    const val HID_REQ_GET_REPORT = 0x01
    const val HID_REQ_SET_REPORT = 0x09
    const val HID_REQ_GET_DESCRIPTOR = 0x06
    const val HID_DESC_REPORT = 0x2200

    const val REPORT_TYPE_INPUT = 1
    const val REPORT_TYPE_OUTPUT = 2
    const val REPORT_TYPE_FEATURE = 3

    /** Extracts one [WebHidDeviceInfo] per HID-class interface on [device]. */
    fun extractHidDevices(device: WebUsbDeviceInfo): List<WebHidDeviceInfo> {
        val interfaces = device.configurations.firstOrNull()?.interfaces.orEmpty()
        return interfaces.mapNotNull { iface ->
            val alt = iface.alternates.firstOrNull { it.interfaceClass == USB_CLASS_HID } ?: return@mapNotNull null
            val inEp = alt.endpoints.firstOrNull { it.direction == "in" && it.type == "interrupt" }
            val outEp = alt.endpoints.firstOrNull { it.direction == "out" && it.type == "interrupt" }
            WebHidDeviceInfo(
                deviceKey = "${device.deviceKey}:hid:${iface.interfaceNumber}",
                deviceId = device.deviceId,
                vendorId = device.vendorId,
                productId = device.productId,
                productName = device.productName.orEmpty(),
                manufacturerName = device.manufacturerName,
                interfaceNumber = iface.interfaceNumber,
                inEndpointNumber = inEp?.endpointNumber,
                inPacketSize = inEp?.packetSize?.coerceAtLeast(1) ?: 64,
                outEndpointNumber = outEp?.endpointNumber,
                outPacketSize = outEp?.packetSize?.coerceAtLeast(1) ?: 64,
            )
        }
    }

    /** Matches a HID device against a single W3C `HIDDeviceFilter`. */
    fun matchesFilter(device: WebHidDeviceInfo, filter: WebHidDeviceFilter): Boolean {
        if (filter.vendorId != null && device.vendorId != (filter.vendorId and 0xFFFF)) return false
        if (filter.productId != null && device.productId != (filter.productId and 0xFFFF)) return false
        if (filter.usagePage != null || filter.usage != null) {
            if (device.collections.isEmpty()) return false
            val matchesCollection = device.collections.any { col ->
                val pageOk = filter.usagePage == null || col.usagePage == filter.usagePage
                val usageOk = filter.usage == null || col.usage == filter.usage
                pageOk && usageOk
            }
            if (!matchesCollection) return false
        }
        return true
    }

    /** Matches a HID device against W3C `navigator.hid.requestDevice({ filters, exclusionFilters })`. */
    fun matchesRequest(
        device: WebHidDeviceInfo,
        filters: List<WebHidDeviceFilter>,
        exclusionFilters: List<WebHidDeviceFilter> = emptyList(),
    ): Boolean {
        val included = filters.isEmpty() || filters.any { matchesFilter(device, it) }
        if (!included) return false
        return exclusionFilters.none { matchesFilter(device, it) }
    }

    /** Encodes `wValue` for USB HID class `GET_REPORT` / `SET_REPORT` control transfers. */
    fun packReportValue(reportType: Int, reportId: Int): Int =
        ((reportType and 0xFF) shl 8) or (reportId and 0xFF)

    /**
     * Prepends [reportId] when non-zero per USB HID report framing rules;
     * when `reportId == 0`, the raw [data] payload is transmitted directly.
     */
    fun frameReportPayload(reportId: Int, data: ByteArray): ByteArray {
        val id = reportId and 0xFF
        if (id == 0) return data
        return ByteArray(data.size + 1).apply {
            this[0] = id.toByte()
            data.copyInto(this, destinationOffset = 1)
        }
    }

    /**
     * Splits a raw interrupt-IN HID packet into `(reportId, payload)`.
     * Devices whose report descriptor uses numbered reports (`hasReportIds == true`) carry the
     * report ID in byte 0; unnumbered devices report `reportId = 0` with the full packet.
     */
    fun splitInputReport(raw: ByteArray, hasReportIds: Boolean): Pair<Int, ByteArray> {
        if (!hasReportIds || raw.isEmpty()) return 0 to raw
        val id = raw[0].toInt() and 0xFF
        return id to raw.copyOfRange(1, raw.size)
    }

    /** Whether any parsed collection declares a non-zero report ID. */
    fun usesNumberedReports(collections: List<WebHidCollectionInfo>): Boolean =
        collections.any { col ->
            col.inputReports.any { it.reportId != 0 } ||
                col.outputReports.any { it.reportId != 0 } ||
                col.featureReports.any { it.reportId != 0 }
        }

    /**
     * Pure minimal USB HID Report Descriptor parser (USB HID 1.11 §6.2.2).
     * Extracts top-level collections (`usagePage`, `usage`, `type`) and their input/output/feature
     * reports keyed by `reportId`. Tolerates truncated or vendor-specific descriptors gracefully.
     */
    fun parseReportDescriptor(raw: ByteArray): List<WebHidCollectionInfo> {
        if (raw.isEmpty()) return emptyList()
        var usagePage = 0
        var reportId = 0
        var reportSize = 0
        var reportCount = 0
        var logicalMin = 0
        var logicalMax = 0
        val localUsages = mutableListOf<Int>()
        var usageMin = 0
        var usageMax = 0

        data class MutableCollection(
            val usagePage: Int,
            val usage: Int,
            val type: Int,
            val inputs: MutableMap<Int, MutableList<WebHidReportItem>> = LinkedHashMap(),
            val outputs: MutableMap<Int, MutableList<WebHidReportItem>> = LinkedHashMap(),
            val features: MutableMap<Int, MutableList<WebHidReportItem>> = LinkedHashMap(),
        )

        val topCollections = mutableListOf<MutableCollection>()
        var depth = 0
        var currentTop: MutableCollection? = null

        var pos = 0
        while (pos < raw.size) {
            val prefix = raw[pos].toInt() and 0xFF
            pos++
            if (prefix == 0xFE) {
                // Long item: next byte is length, followed by tag byte + payload.
                if (pos >= raw.size) break
                val longLen = raw[pos].toInt() and 0xFF
                pos += 2 + longLen
                continue
            }
            val sizeCode = prefix and 0x03
            val dataLen = if (sizeCode == 3) 4 else sizeCode
            if (pos + dataLen > raw.size) break
            var unsignedVal = 0
            for (i in 0 until dataLen) {
                unsignedVal = unsignedVal or ((raw[pos + i].toInt() and 0xFF) shl (8 * i))
            }
            val signedVal = signExtend(unsignedVal, dataLen)
            pos += dataLen

            val itemType = (prefix ushr 2) and 0x03
            val itemTag = (prefix ushr 4) and 0x0F

            when (itemType) {
                0 -> { // Main items
                    when (itemTag) {
                        0x0A -> { // Collection
                            if (depth == 0) {
                                val usage = localUsages.firstOrNull() ?: usageMin
                                val col = MutableCollection(usagePage, usage, unsignedVal)
                                topCollections += col
                                currentTop = col
                            }
                            depth++
                        }
                        0x0C -> { // End Collection
                            if (depth > 0) depth--
                            if (depth == 0) currentTop = null
                        }
                        0x08, 0x09, 0x0B -> { // Input, Output, Feature
                            val item = WebHidReportItem(
                                isConstant = (unsignedVal and 0x01) != 0,
                                isArray = (unsignedVal and 0x02) == 0,
                                isAbsolute = (unsignedVal and 0x04) == 0,
                                wrap = (unsignedVal and 0x08) != 0,
                                isLinear = (unsignedVal and 0x10) == 0,
                                hasPreferredState = (unsignedVal and 0x20) == 0,
                                hasNull = (unsignedVal and 0x40) != 0,
                                isVolatile = itemTag != 0x08 && (unsignedVal and 0x80) != 0,
                                isBufferedBytes = (unsignedVal and 0x100) != 0,
                                isRange = usageMin != 0 || usageMax != 0,
                                usages = localUsages.toList(),
                                usageMinimum = usageMin,
                                usageMaximum = usageMax,
                                reportSize = reportSize,
                                reportCount = reportCount,
                                logicalMinimum = logicalMin,
                                logicalMaximum = logicalMax,
                            )
                            val target = currentTop?.let {
                                when (itemTag) {
                                    0x08 -> it.inputs
                                    0x09 -> it.outputs
                                    else -> it.features
                                }
                            }
                            target?.getOrPut(reportId) { mutableListOf() }?.add(item)
                        }
                    }
                    localUsages.clear()
                    usageMin = 0
                    usageMax = 0
                }
                1 -> { // Global items
                    when (itemTag) {
                        0x00 -> usagePage = unsignedVal
                        0x01 -> logicalMin = signedVal
                        0x02 -> logicalMax = signedVal
                        0x07 -> reportSize = unsignedVal
                        0x08 -> reportId = unsignedVal and 0xFF
                        0x09 -> reportCount = unsignedVal
                    }
                }
                2 -> { // Local items
                    when (itemTag) {
                        0x00 -> localUsages += unsignedVal
                        0x01 -> usageMin = unsignedVal
                        0x02 -> usageMax = unsignedVal
                    }
                }
            }
        }

        return topCollections.map { col ->
            WebHidCollectionInfo(
                usagePage = col.usagePage,
                usage = col.usage,
                type = col.type,
                inputReports = col.inputs.map { (id, items) -> WebHidReportInfo(id, items) },
                outputReports = col.outputs.map { (id, items) -> WebHidReportInfo(id, items) },
                featureReports = col.features.map { (id, items) -> WebHidReportInfo(id, items) },
            )
        }
    }

    private fun signExtend(value: Int, byteCount: Int): Int = when (byteCount) {
        1 -> value.toByte().toInt()
        2 -> value.toShort().toInt()
        else -> value
    }
}
