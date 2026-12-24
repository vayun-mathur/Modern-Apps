package com.vayunmathur.web.domain

import kotlinx.serialization.Serializable

/** W3C WebSerial `SerialPortFilter` dictionary. */
@Serializable
data class WebSerialPortFilter(
    val usbVendorId: Int? = null,
    val usbProductId: Int? = null,
)

/** W3C WebSerial `SerialOptions` dictionary for `port.open(options)`. */
@Serializable
data class WebSerialOpenOptions(
    val baudRate: Int,
    val dataBits: Int = 8,
    val stopBits: Int = 1,
    val parity: String = "none",
    val bufferSize: Int = 255,
    val flowControl: String = "none",
)

/** W3C WebSerial `SerialOutputSignals` dictionary for `port.setSignals(signals)`. */
@Serializable
data class WebSerialOutputSignals(
    val dataTerminalReady: Boolean? = null,
    val requestToSend: Boolean? = null,
    val breakSignal: Boolean? = null,
)

/** W3C WebSerial `SerialInputSignals` dictionary returned by `port.getSignals()`. */
@Serializable
data class WebSerialInputSignals(
    val dataCarrierDetect: Boolean = false,
    val clearToSend: Boolean = false,
    val ringIndicator: Boolean = false,
    val dataSetReady: Boolean = false,
)

/** Pure immutable snapshot of a USB serial port exposed to JS. */
@Serializable
data class WebSerialPortInfo(
    val deviceKey: String,
    val deviceId: Int,
    val usbVendorId: Int,
    val usbProductId: Int,
    val manufacturerName: String? = null,
    val productName: String? = null,
    val serialNumber: String? = null,
    val driverName: String = "cdc-acm",
)

/** Supported USB-to-serial driver chips. */
enum class WebSerialDriverKind(val wireName: String) {
    CDC_ACM("cdc-acm"),
    CP210X("cp210x"),
    CH34X("ch34x"),
    FTDI("ftdi"),
    PL2303("pl2303"),
}

/** A single USB control transfer command produced by a pure serial driver encoder. */
data class WebSerialControlCommand(
    val requestType: Int,
    val request: Int,
    val value: Int,
    val index: Int,
    val data: ByteArray = ByteArray(0),
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WebSerialControlCommand) return false
        return requestType == other.requestType &&
            request == other.request &&
            value == other.value &&
            index == other.index &&
            data.contentEquals(other.data)
    }

    override fun hashCode(): Int {
        var result = requestType
        result = 31 * result + request
        result = 31 * result + value
        result = 31 * result + index
        result = 31 * result + data.contentHashCode()
        return result
    }
}

/** Resolved USB interface and bulk endpoint layout for a serial device. */
data class WebSerialEndpoints(
    val controlInterface: Int,
    val dataInterface: Int,
    val inEndpointNumber: Int,
    val inPacketSize: Int,
    val outEndpointNumber: Int,
    val outPacketSize: Int,
)

/**
 * Pure USB-to-serial driver detection, register encoding, modem-signal packing, and
 * W3C WebSerial filter matching for CDC-ACM, CP210x, CH340/CH341, FTDI, and PL2303.
 */
object WebSerialDrivers {

    const val VENDOR_SILABS = 0x10C4
    const val VENDOR_WCH = 0x1A86
    const val VENDOR_FTDI = 0x0403
    const val VENDOR_PROLIFIC = 0x067B

    const val USB_CLASS_CDC = 0x02
    const val USB_CLASS_CDC_DATA = 0x0A

    private val CH34X_PIDS = setOf(0x7523, 0x5523, 0x7522, 0x7584)
    private val FTDI_PIDS = setOf(0x6001, 0x6010, 0x6011, 0x6014, 0x6015)
    private val PL2303_PIDS = setOf(0x2303, 0x23A3, 0x23B3, 0x23C3, 0x23D3, 0x23E3, 0x23F3, 0x0609)

    private const val FTDI_BASE_CLOCK = 3_000_000
    private const val CH340_BASE_CLOCK = 48_000_000

    /** Detects the serial driver for [device], or returns `null` if it is not a supported serial adapter. */
    fun detectDriver(device: WebUsbDeviceInfo): WebSerialDriverKind? {
        val vid = device.vendorId and 0xFFFF
        val pid = device.productId and 0xFFFF
        val hasCdc = hasCdcAcmInterfaces(device)
        val hasBulkPair = findBulkPair(device) != null

        return when {
            vid == VENDOR_SILABS && hasBulkPair -> WebSerialDriverKind.CP210X
            vid == VENDOR_WCH && pid in CH34X_PIDS && hasBulkPair -> WebSerialDriverKind.CH34X
            vid == VENDOR_FTDI && (pid in FTDI_PIDS || hasBulkPair) -> WebSerialDriverKind.FTDI
            vid == VENDOR_PROLIFIC && (pid in PL2303_PIDS || hasBulkPair) -> WebSerialDriverKind.PL2303
            hasCdc -> WebSerialDriverKind.CDC_ACM
            else -> null
        }
    }

    /** Converts a USB device snapshot into a [WebSerialPortInfo] if it has a supported serial driver. */
    fun toPortInfo(device: WebUsbDeviceInfo): WebSerialPortInfo? {
        val driver = detectDriver(device) ?: return null
        return WebSerialPortInfo(
            deviceKey = device.deviceKey,
            deviceId = device.deviceId,
            usbVendorId = device.vendorId,
            usbProductId = device.productId,
            manufacturerName = device.manufacturerName,
            productName = device.productName,
            serialNumber = device.serialNumber,
            driverName = driver.wireName,
        )
    }

    /** Matches a serial port against W3C `navigator.serial.requestPort({ filters })`. */
    fun matchesFilters(port: WebSerialPortInfo, filters: List<WebSerialPortFilter>): Boolean {
        if (filters.isEmpty()) return true
        return filters.any { filter ->
            val vidOk = filter.usbVendorId == null || port.usbVendorId == (filter.usbVendorId and 0xFFFF)
            val pidOk = filter.usbProductId == null || port.usbProductId == (filter.usbProductId and 0xFFFF)
            vidOk && pidOk
        }
    }

    /** Validates W3C `SerialOptions`; returns an error message or `null` when valid. */
    fun validateOpenOptions(options: WebSerialOpenOptions): String? {
        if (options.baudRate <= 0) return "baudRate must be positive"
        if (options.dataBits != 7 && options.dataBits != 8) return "dataBits must be 7 or 8"
        if (options.stopBits != 1 && options.stopBits != 2) return "stopBits must be 1 or 2"
        val parity = options.parity.lowercase()
        if (parity !in setOf("none", "even", "odd")) return "Invalid parity: ${options.parity}"
        val flow = options.flowControl.lowercase()
        if (flow !in setOf("none", "hardware")) return "Invalid flowControl: ${options.flowControl}"
        if (options.bufferSize <= 0) return "bufferSize must be positive"
        return null
    }

    /** Locates control/data interfaces and bulk IN/OUT endpoints for [device] under [driver]. */
    fun findSerialEndpoints(device: WebUsbDeviceInfo, driver: WebSerialDriverKind): WebSerialEndpoints? {
        val interfaces = device.configurations.firstOrNull()?.interfaces.orEmpty()
        if (driver == WebSerialDriverKind.CDC_ACM) {
            val ctrlIface = interfaces.firstOrNull { iface ->
                iface.alternates.any { it.interfaceClass == USB_CLASS_CDC }
            }
            val dataIface = interfaces.firstOrNull { iface ->
                iface.alternates.any { it.interfaceClass == USB_CLASS_CDC_DATA } &&
                    findBulkEndpointsOnInterface(iface) != null
            } ?: interfaces.firstOrNull { findBulkEndpointsOnInterface(it) != null }
            val pair = dataIface?.let(::findBulkEndpointsOnInterface) ?: return null
            return WebSerialEndpoints(
                controlInterface = ctrlIface?.interfaceNumber ?: dataIface.interfaceNumber,
                dataInterface = dataIface.interfaceNumber,
                inEndpointNumber = pair.first.endpointNumber,
                inPacketSize = pair.first.packetSize.coerceAtLeast(64),
                outEndpointNumber = pair.second.endpointNumber,
                outPacketSize = pair.second.packetSize.coerceAtLeast(64),
            )
        }
        val dataIface = interfaces.firstOrNull { findBulkEndpointsOnInterface(it) != null } ?: return null
        val pair = findBulkEndpointsOnInterface(dataIface) ?: return null
        return WebSerialEndpoints(
            controlInterface = dataIface.interfaceNumber,
            dataInterface = dataIface.interfaceNumber,
            inEndpointNumber = pair.first.endpointNumber,
            inPacketSize = pair.first.packetSize.coerceAtLeast(64),
            outEndpointNumber = pair.second.endpointNumber,
            outPacketSize = pair.second.packetSize.coerceAtLeast(64),
        )
    }

    /** Encodes the 7-byte USB CDC-ACM / PL2303 `SET_LINE_CODING` payload. */
    fun encodeCdcLineCoding(options: WebSerialOpenOptions): ByteArray {
        val baud = options.baudRate
        val stopByte = if (options.stopBits == 2) 2 else 0
        val parityByte = when (options.parity.lowercase()) {
            "odd" -> 1
            "even" -> 2
            else -> 0
        }
        return byteArrayOf(
            (baud and 0xFF).toByte(),
            ((baud ushr 8) and 0xFF).toByte(),
            ((baud ushr 16) and 0xFF).toByte(),
            ((baud ushr 24) and 0xFF).toByte(),
            stopByte.toByte(),
            parityByte.toByte(),
            (options.dataBits and 0xFF).toByte(),
        )
    }

    /**
     * Computes `(wValue, wIndex)` for FTDI `SET_BAUD_RATE` (`req 0x03`) from the 3 MHz base clock.
     * Supports standard and non-standard baud rates (e.g. 9600, 115200, 460800, 921600, 1500000, 3000000).
     */
    fun computeFtdiBaudDivisor(baudRate: Int, portIndex: Int = 0): Pair<Int, Int> {
        val clamped = baudRate.coerceAtLeast(1)
        val encoded = when {
            clamped >= FTDI_BASE_CLOCK -> 0
            clamped >= 2_000_000 -> 1
            else -> {
                // Sub-integer divisor in eighths: divisor8 = round(24_000_000 / baudRate).
                val divisor8 = ((FTDI_BASE_CLOCK.toLong() * 8L + clamped / 2L) / clamped).toInt().coerceAtLeast(1)
                val integerPart = (divisor8 ushr 3).coerceAtMost(0x3FFF)
                val fracCode = when (divisor8 and 0x07) {
                    0 -> 0
                    1 -> 3 // 0.125
                    2 -> 2 // 0.25
                    3 -> 4 // 0.375
                    4 -> 1 // 0.5
                    5 -> 5 // 0.625
                    6 -> 6 // 0.75
                    else -> 7 // 0.875
                }
                integerPart or (fracCode shl 14)
            }
        }
        val wValue = encoded and 0xFFFF
        val wIndex = (((encoded ushr 16) and 0xFF) shl 8) or (portIndex and 0xFF)
        return wValue to wIndex
    }

    /**
     * Computes `(reg1312, reg0F2C)` register values for CH340/CH341 baud-rate programming
     * from the 48 MHz internal clock (prescaler factor + 8-bit divisor).
     */
    fun computeCh340BaudRegisters(baudRate: Int): Pair<Int, Int> {
        val clamped = baudRate.coerceAtLeast(50)
        // Factor table matching Linux ch341.c: factor = 0x10000 - (48MHz / (prescaler * baud)).
        val prescalers = intArrayOf(512, 64, 8, 1)
        var bestPrescalerIdx = 3
        var bestDivisor = 1
        var bestError = Long.MAX_VALUE
        for (idx in prescalers.indices) {
            val scale = prescalers[idx]
            val div = ((CH340_BASE_CLOCK.toLong() + (scale.toLong() * clamped) / 2L) / (scale.toLong() * clamped)).toInt()
            if (div in 2..256) {
                val actual = CH340_BASE_CLOCK.toLong() / (scale.toLong() * div)
                val err = kotlin.math.abs(actual - clamped)
                if (err < bestError) {
                    bestError = err
                    bestPrescalerIdx = idx
                    bestDivisor = div
                }
            }
        }
        val factorByte = (256 - bestDivisor) and 0xFF
        val prescalerVal = bestPrescalerIdx and 0x03
        val reg1312 = (factorByte shl 8) or 0x80 or prescalerVal
        val reg0F2C = if (bestPrescalerIdx >= 2) 0x0007 else 0x0000
        return reg1312 to reg0F2C
    }

    /** Builds the ordered USB control transfer sequence to initialize and configure [driver]. */
    fun buildOpenCommands(
        driver: WebSerialDriverKind,
        options: WebSerialOpenOptions,
        controlInterface: Int,
    ): List<WebSerialControlCommand> = when (driver) {
        WebSerialDriverKind.CDC_ACM -> listOf(
            WebSerialControlCommand(
                requestType = 0x21,
                request = 0x20,
                value = 0x0000,
                index = controlInterface,
                data = encodeCdcLineCoding(options),
            ),
            WebSerialControlCommand(
                requestType = 0x21,
                request = 0x22,
                value = 0x0003, // DTR | RTS enabled on open
                index = controlInterface,
            ),
        )
        WebSerialDriverKind.CP210X -> {
            val baud = options.baudRate
            val baudBytes = byteArrayOf(
                (baud and 0xFF).toByte(),
                ((baud ushr 8) and 0xFF).toByte(),
                ((baud ushr 16) and 0xFF).toByte(),
                ((baud ushr 24) and 0xFF).toByte(),
            )
            val parityBits = when (options.parity.lowercase()) {
                "odd" -> 0x0010
                "even" -> 0x0020
                else -> 0x0000
            }
            val stopBits = if (options.stopBits == 2) 0x0002 else 0x0000
            val lineCtl = ((options.dataBits and 0xFF) shl 8) or parityBits or stopBits
            listOf(
                WebSerialControlCommand(0x41, 0x00, 0x0001, controlInterface), // IFC_ENABLE
                WebSerialControlCommand(0x41, 0x1E, 0x0000, controlInterface, baudBytes), // SET_BAUDRATE
                WebSerialControlCommand(0x41, 0x03, lineCtl, controlInterface), // SET_LINE_CTL
                WebSerialControlCommand(0x41, 0x07, 0x0303, controlInterface), // DTR+RTS on
            )
        }
        WebSerialDriverKind.CH34X -> {
            val (reg1312, reg0F2C) = computeCh340BaudRegisters(options.baudRate)
            val lcr = buildCh340Lcr(options)
            listOf(
                WebSerialControlCommand(0x40, 0xA1, 0x0000, 0x0000), // serial init
                WebSerialControlCommand(0x40, 0x9A, 0x1312, reg1312), // baud divisor
                WebSerialControlCommand(0x40, 0x9A, 0x0F2C, reg0F2C), // baud offset
                WebSerialControlCommand(0x40, 0x9A, 0x2518, lcr), // LCR
                WebSerialControlCommand(0x40, 0xA4, 0xFF9F, 0x0000), // DTR+RTS active-low
            )
        }
        WebSerialDriverKind.FTDI -> {
            val portIdx = controlInterface + 1
            val (baudVal, baudIdx) = computeFtdiBaudDivisor(options.baudRate, portIdx)
            val parityBits = when (options.parity.lowercase()) {
                "odd" -> 0x0100
                "even" -> 0x0200
                else -> 0x0000
            }
            val stopBits = if (options.stopBits == 2) 0x1000 else 0x0000
            val dataConfig = (options.dataBits and 0xFF) or parityBits or stopBits
            val flowVal = if (options.flowControl.equals("hardware", ignoreCase = true)) 0x0100 else 0x0000
            listOf(
                WebSerialControlCommand(0x40, 0x00, 0x0000, portIdx), // SIO_RESET
                WebSerialControlCommand(0x40, 0x03, baudVal, baudIdx), // SET_BAUD_RATE
                WebSerialControlCommand(0x40, 0x04, dataConfig, portIdx), // SET_DATA
                WebSerialControlCommand(0x40, 0x02, 0x0000, flowVal or portIdx), // SET_FLOW_CTRL
                WebSerialControlCommand(0x40, 0x01, 0x0303, portIdx), // MODEM_CTRL DTR+RTS
            )
        }
        WebSerialDriverKind.PL2303 -> listOf(
            WebSerialControlCommand(0x40, 0x01, 0x0008, 0x0000), // flush RX
            WebSerialControlCommand(0x40, 0x01, 0x0009, 0x0000), // flush TX
            WebSerialControlCommand(0x21, 0x20, 0x0000, controlInterface, encodeCdcLineCoding(options)),
            WebSerialControlCommand(0x21, 0x22, 0x0003, controlInterface),
        )
    }

    /** Builds the USB control transfer sequence for `port.setSignals(signals)`. */
    fun buildSignalCommands(
        driver: WebSerialDriverKind,
        dtr: Boolean,
        rts: Boolean,
        breakSignal: Boolean?,
        controlInterface: Int,
    ): List<WebSerialControlCommand> {
        val cmds = mutableListOf<WebSerialControlCommand>()
        when (driver) {
            WebSerialDriverKind.CDC_ACM, WebSerialDriverKind.PL2303 -> {
                val mask = (if (dtr) 0x01 else 0x00) or (if (rts) 0x02 else 0x00)
                cmds += WebSerialControlCommand(0x21, 0x22, mask, controlInterface)
                if (breakSignal != null) {
                    cmds += WebSerialControlCommand(0x21, 0x23, if (breakSignal) 0xFFFF else 0x0000, controlInterface)
                }
            }
            WebSerialDriverKind.CP210X -> {
                val mhs = 0x0300 or (if (dtr) 0x0001 else 0x0000) or (if (rts) 0x0002 else 0x0000)
                cmds += WebSerialControlCommand(0x41, 0x07, mhs, controlInterface)
                if (breakSignal != null) {
                    cmds += WebSerialControlCommand(0x41, 0x05, if (breakSignal) 1 else 0, controlInterface)
                }
            }
            WebSerialDriverKind.CH34X -> {
                // CH340 modem control bits are active-low: bit 5 = DTR, bit 6 = RTS.
                val activeBits = (if (dtr) 0x20 else 0x00) or (if (rts) 0x40 else 0x00)
                val value = activeBits.inv() and 0xFF
                cmds += WebSerialControlCommand(0x40, 0xA4, value, 0x0000)
            }
            WebSerialDriverKind.FTDI -> {
                val portIdx = controlInterface + 1
                val modem = 0x0300 or (if (dtr) 0x0001 else 0x0000) or (if (rts) 0x0002 else 0x0000)
                cmds += WebSerialControlCommand(0x40, 0x01, modem, portIdx)
                if (breakSignal != null) {
                    val breakMask = if (breakSignal) 0x4008 else 0x0008
                    cmds += WebSerialControlCommand(0x40, 0x04, breakMask, portIdx)
                }
            }
        }
        return cmds
    }

    /** Builds the optional control command to cleanly disable the adapter on `port.close()`. */
    fun buildCloseCommands(driver: WebSerialDriverKind, controlInterface: Int): List<WebSerialControlCommand> =
        when (driver) {
            WebSerialDriverKind.CP210X -> listOf(WebSerialControlCommand(0x41, 0x00, 0x0000, controlInterface))
            WebSerialDriverKind.CDC_ACM, WebSerialDriverKind.PL2303 ->
                listOf(WebSerialControlCommand(0x21, 0x22, 0x0000, controlInterface))
            WebSerialDriverKind.FTDI -> listOf(WebSerialControlCommand(0x40, 0x01, 0x0300, controlInterface + 1))
            WebSerialDriverKind.CH34X -> listOf(WebSerialControlCommand(0x40, 0xA4, 0x00FF, 0x0000))
        }

    /** Decodes raw modem status bytes returned by a vendor GET_MODEM_STATUS control transfer. */
    fun decodeModemStatus(driver: WebSerialDriverKind, raw: ByteArray): WebSerialInputSignals {
        if (raw.isEmpty()) return WebSerialInputSignals()
        val b = raw[0].toInt() and 0xFF
        return when (driver) {
            WebSerialDriverKind.CP210X, WebSerialDriverKind.FTDI -> WebSerialInputSignals(
                clearToSend = (b and 0x10) != 0,
                dataSetReady = (b and 0x20) != 0,
                ringIndicator = (b and 0x40) != 0,
                dataCarrierDetect = (b and 0x80) != 0,
            )
            WebSerialDriverKind.CH34X -> {
                // CH340 status bits are active-low.
                val inv = b.inv() and 0xFF
                WebSerialInputSignals(
                    clearToSend = (inv and 0x01) != 0,
                    dataSetReady = (inv and 0x02) != 0,
                    ringIndicator = (inv and 0x04) != 0,
                    dataCarrierDetect = (inv and 0x08) != 0,
                )
            }
            WebSerialDriverKind.CDC_ACM, WebSerialDriverKind.PL2303 -> WebSerialInputSignals()
        }
    }

    /**
     * FTDI bulk-IN packets prepend a 2-byte modem status header at the start of every USB
     * packet (`packetSize`, typically 64 bytes). Strips those headers to yield raw serial payload.
     */
    fun stripFtdiStatusHeaders(raw: ByteArray, packetSize: Int = 64): ByteArray {
        val pkt = packetSize.coerceAtLeast(3)
        if (raw.size <= 2) return ByteArray(0)
        val out = ByteArray(raw.size)
        var outLen = 0
        var offset = 0
        while (offset < raw.size) {
            val end = minOf(offset + pkt, raw.size)
            val dataStart = offset + 2
            if (dataStart < end) {
                val count = end - dataStart
                raw.copyInto(out, outLen, dataStart, end)
                outLen += count
            }
            offset = end
        }
        return if (outLen == out.size) out else out.copyOf(outLen)
    }

    private fun buildCh340Lcr(options: WebSerialOpenOptions): Int {
        var lcr = 0xC0 // Enable RX & TX
        lcr = lcr or if (options.dataBits == 7) 0x02 else 0x03
        if (options.stopBits == 2) lcr = lcr or 0x04
        lcr = when (options.parity.lowercase()) {
            "odd" -> lcr or 0x08
            "even" -> lcr or 0x18
            else -> lcr
        }
        return lcr
    }

    private fun hasCdcAcmInterfaces(device: WebUsbDeviceInfo): Boolean {
        if (device.deviceClass == USB_CLASS_CDC) return findBulkPair(device) != null
        val interfaces = device.configurations.firstOrNull()?.interfaces.orEmpty()
        val hasCtrl = interfaces.any { iface -> iface.alternates.any { it.interfaceClass == USB_CLASS_CDC } }
        return hasCtrl && findBulkPair(device) != null
    }

    private fun findBulkPair(device: WebUsbDeviceInfo): Pair<WebUsbEndpointDescriptor, WebUsbEndpointDescriptor>? {
        val interfaces = device.configurations.firstOrNull()?.interfaces.orEmpty()
        return interfaces.firstNotNullOfOrNull(::findBulkEndpointsOnInterface)
    }

    private fun findBulkEndpointsOnInterface(
        iface: WebUsbInterfaceDescriptor,
    ): Pair<WebUsbEndpointDescriptor, WebUsbEndpointDescriptor>? {
        val eps = iface.alternates.firstOrNull()?.endpoints.orEmpty()
        val bulkIn = eps.firstOrNull { it.type == "bulk" && it.direction == "in" } ?: return null
        val bulkOut = eps.firstOrNull { it.type == "bulk" && it.direction == "out" } ?: return null
        return bulkIn to bulkOut
    }
}
