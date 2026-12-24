package com.vayunmathur.web.domain

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WebSerialDriversTest {

    private fun bulkPairConfig(ctrlClass: Int = 0xFF, dataClass: Int = 0xFF): List<WebUsbConfigurationDescriptor> =
        listOf(
            WebUsbConfigurationDescriptor(
                configurationValue = 1,
                interfaces = listOf(
                    WebUsbInterfaceDescriptor(
                        interfaceNumber = 0,
                        alternates = listOf(
                            WebUsbAlternateDescriptor(
                                alternateSetting = 0,
                                interfaceClass = ctrlClass,
                                interfaceSubclass = 2,
                                interfaceProtocol = 1,
                                endpoints = if (ctrlClass == WebSerialDrivers.USB_CLASS_CDC) {
                                    listOf(WebUsbEndpointDescriptor(1, "in", "interrupt", 16, 0x81))
                                } else {
                                    listOf(
                                        WebUsbEndpointDescriptor(1, "in", "bulk", 64, 0x81),
                                        WebUsbEndpointDescriptor(2, "out", "bulk", 64, 0x02),
                                    )
                                },
                            ),
                        ),
                    ),
                    WebUsbInterfaceDescriptor(
                        interfaceNumber = 1,
                        alternates = listOf(
                            WebUsbAlternateDescriptor(
                                alternateSetting = 0,
                                interfaceClass = dataClass,
                                interfaceSubclass = 0,
                                interfaceProtocol = 0,
                                endpoints = listOf(
                                    WebUsbEndpointDescriptor(3, "in", "bulk", 64, 0x83),
                                    WebUsbEndpointDescriptor(4, "out", "bulk", 64, 0x04),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )

    private fun makeDevice(vid: Int, pid: Int, ctrlClass: Int = 0xFF, dataClass: Int = 0xFF) = WebUsbDeviceInfo(
        deviceKey = "$vid:$pid:s:SER01",
        deviceId = 10,
        deviceName = "/dev/bus/usb/001/002",
        vendorId = vid,
        productId = pid,
        configurations = bulkPairConfig(ctrlClass, dataClass),
    )

    @Test
    fun `detects all five USB serial adapter driver families`() {
        assertEquals(WebSerialDriverKind.CP210X, WebSerialDrivers.detectDriver(makeDevice(0x10C4, 0xEA60)))
        assertEquals(WebSerialDriverKind.CH34X, WebSerialDrivers.detectDriver(makeDevice(0x1A86, 0x7523)))
        assertEquals(WebSerialDriverKind.FTDI, WebSerialDrivers.detectDriver(makeDevice(0x0403, 0x6001)))
        assertEquals(WebSerialDriverKind.PL2303, WebSerialDrivers.detectDriver(makeDevice(0x067B, 0x2303)))
        assertEquals(
            WebSerialDriverKind.CDC_ACM,
            WebSerialDrivers.detectDriver(
                makeDevice(0x2341, 0x0043, WebSerialDrivers.USB_CLASS_CDC, WebSerialDrivers.USB_CLASS_CDC_DATA),
            ),
        )
        assertNull(WebSerialDrivers.detectDriver(makeDevice(0x1234, 0x5678, 0x03, 0x03)))
    }

    @Test
    fun `encodes CDC-ACM line coding bytes in little-endian`() {
        val bytes = WebSerialDrivers.encodeCdcLineCoding(
            WebSerialOpenOptions(baudRate = 115200, dataBits = 8, stopBits = 2, parity = "even"),
        )
        assertEquals(7, bytes.size)
        val decodedBaud = (bytes[0].toInt() and 0xFF) or
            ((bytes[1].toInt() and 0xFF) shl 8) or
            ((bytes[2].toInt() and 0xFF) shl 16) or
            ((bytes[3].toInt() and 0xFF) shl 24)
        assertEquals(115200, decodedBaud)
        assertEquals(2, bytes[4].toInt()) // 2 stop bits
        assertEquals(2, bytes[5].toInt()) // even parity
        assertEquals(8, bytes[6].toInt()) // 8 data bits
    }

    @Test
    fun `computes accurate FTDI and CH340 baud rate register encodings`() {
        val (ftdiVal115200, ftdiIdx115200) = WebSerialDrivers.computeFtdiBaudDivisor(115200, portIndex = 1)
        assertEquals(26, ftdiVal115200 and 0x3FFF) // 3_000_000 / 115200 = 26.04 -> integer 26
        assertEquals(1, ftdiIdx115200 and 0xFF)

        val (ftdiVal3M, _) = WebSerialDrivers.computeFtdiBaudDivisor(3_000_000)
        assertEquals(0, ftdiVal3M)

        val (chReg1312, chReg0F2C) = WebSerialDrivers.computeCh340BaudRegisters(115200)
        assertTrue((chReg1312 and 0x80) != 0)
        assertEquals(0x0007, chReg0F2C)
        val prescaler = chReg1312 and 0x03
        val factor = (chReg1312 ushr 8) and 0xFF
        val divisor = 256 - factor
        val scale = intArrayOf(512, 64, 8, 1)[prescaler]
        val actualBaud = 48_000_000L / (scale.toLong() * divisor)
        assertTrue(kotlin.math.abs(actualBaud - 115200L) < 2000L)
    }

    @Test
    fun `builds open and DTR-RTS signal commands for ESP32 auto-reset across drivers`() {
        val opts = WebSerialOpenOptions(baudRate = 115200)
        for (driver in WebSerialDriverKind.entries) {
            val openCmds = WebSerialDrivers.buildOpenCommands(driver, opts, controlInterface = 0)
            assertTrue(openCmds.isNotEmpty(), "Expected open commands for $driver")

            val sigCmds = WebSerialDrivers.buildSignalCommands(driver, dtr = false, rts = true, breakSignal = null, controlInterface = 0)
            assertEquals(1, sigCmds.size)
        }
        // Verify CH340 active-low DTR=false, RTS=true -> bit 6 active (0x40), inverted = 0xBF
        val chSig = WebSerialDrivers.buildSignalCommands(WebSerialDriverKind.CH34X, dtr = false, rts = true, breakSignal = null, controlInterface = 0).single()
        assertEquals(0xA4, chSig.request)
        assertEquals(0xBF, chSig.value)
    }

    @Test
    fun `strips FTDI 2-byte modem status headers per 64-byte USB packet`() {
        val raw = ByteArray(68) { idx -> idx.toByte() }
        val stripped = WebSerialDrivers.stripFtdiStatusHeaders(raw, packetSize = 64)
        assertEquals(64, stripped.size) // 62 from first packet + 2 from second packet
        assertEquals(2.toByte(), stripped[0])
        assertEquals(63.toByte(), stripped[61])
        assertEquals(66.toByte(), stripped[62])
        assertEquals(67.toByte(), stripped[63])
        assertContentEquals(ByteArray(0), WebSerialDrivers.stripFtdiStatusHeaders(byteArrayOf(0x01, 0x60), 64))
    }

    @Test
    fun `decodes modem status and matches port filters`() {
        val cpSig = WebSerialDrivers.decodeModemStatus(WebSerialDriverKind.CP210X, byteArrayOf(0x90.toByte()))
        assertTrue(cpSig.clearToSend)
        assertTrue(cpSig.dataCarrierDetect)
        assertFalse(cpSig.dataSetReady)

        val chSig = WebSerialDrivers.decodeModemStatus(WebSerialDriverKind.CH34X, byteArrayOf(0xFE.toByte()))
        assertTrue(chSig.clearToSend)
        assertFalse(chSig.dataSetReady)

        val port = assertNotNull(WebSerialDrivers.toPortInfo(makeDevice(0x10C4, 0xEA60)))
        assertTrue(WebSerialDrivers.matchesFilters(port, emptyList()))
        assertTrue(WebSerialDrivers.matchesFilters(port, listOf(WebSerialPortFilter(usbVendorId = 0x10C4))))
        assertTrue(WebSerialDrivers.matchesFilters(port, listOf(WebSerialPortFilter(0x10C4, 0xEA60))))
        assertFalse(WebSerialDrivers.matchesFilters(port, listOf(WebSerialPortFilter(0x0403))))
    }

    @Test
    fun `validates serial open options`() {
        assertNull(WebSerialDrivers.validateOpenOptions(WebSerialOpenOptions(baudRate = 9600)))
        assertNotNull(WebSerialDrivers.validateOpenOptions(WebSerialOpenOptions(baudRate = 0)))
        assertNotNull(WebSerialDrivers.validateOpenOptions(WebSerialOpenOptions(baudRate = 9600, dataBits = 6)))
        assertNotNull(WebSerialDrivers.validateOpenOptions(WebSerialOpenOptions(baudRate = 9600, stopBits = 3)))
        assertNotNull(WebSerialDrivers.validateOpenOptions(WebSerialOpenOptions(baudRate = 9600, parity = "mark")))
    }
}
