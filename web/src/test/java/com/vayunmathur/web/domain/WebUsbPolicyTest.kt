package com.vayunmathur.web.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WebUsbPolicyTest {

    private val pixelAdbAndFastboot = WebUsbDeviceInfo(
        deviceKey = "6353:20199:s:PIXEL9",
        deviceId = 10,
        deviceName = "/dev/bus/usb/001/002",
        vendorId = 0x18D1,
        productId = 0x4EE7,
        deviceClass = 0x00,
        deviceSubclass = 0x00,
        deviceProtocol = 0x00,
        manufacturerName = "Google",
        productName = "Pixel 9",
        serialNumber = "PIXEL9",
        configurations = listOf(
            WebUsbConfigurationDescriptor(
                configurationValue = 1,
                interfaces = listOf(
                    WebUsbInterfaceDescriptor(
                        interfaceNumber = 0,
                        alternates = listOf(
                            WebUsbAlternateDescriptor(
                                alternateSetting = 0,
                                interfaceClass = 0xFF,
                                interfaceSubclass = 0x42,
                                interfaceProtocol = 0x01,
                                endpoints = listOf(
                                    WebUsbEndpointDescriptor(1, "in", "bulk", 512, 0x81),
                                    WebUsbEndpointDescriptor(1, "out", "bulk", 512, 0x01),
                                ),
                            ),
                        ),
                    ),
                    WebUsbInterfaceDescriptor(
                        interfaceNumber = 1,
                        alternates = listOf(
                            WebUsbAlternateDescriptor(
                                alternateSetting = 0,
                                interfaceClass = 0xFF,
                                interfaceSubclass = 0x42,
                                interfaceProtocol = 0x03,
                            ),
                        ),
                    ),
                ),
            ),
        ),
    )

    private val cdcSerialDevice = WebUsbDeviceInfo(
        deviceKey = "1240:60000:p:/dev/bus/usb/001/004",
        deviceId = 11,
        deviceName = "/dev/bus/usb/001/004",
        vendorId = 0x04D8,
        productId = 0xEA60,
        deviceClass = 0x02,
        deviceSubclass = 0x00,
        deviceProtocol = 0x00,
        productName = "ESP32 Bridge",
        serialNumber = null,
    )

    @Test
    fun `secure context origin gating allows https and loopback http only`() {
        assertTrue(WebUsbPolicy.isWebUsbAllowedOrigin("https://flash.android.com/welcome"))
        assertTrue(WebUsbPolicy.isWebUsbAllowedOrigin("https://grapheneos.org:8443/install/web"))
        assertTrue(WebUsbPolicy.isWebUsbAllowedOrigin("http://localhost"))
        assertTrue(WebUsbPolicy.isWebUsbAllowedOrigin("http://localhost:8080/flash"))
        assertTrue(WebUsbPolicy.isWebUsbAllowedOrigin("http://dev.localhost:3000"))
        assertTrue(WebUsbPolicy.isWebUsbAllowedOrigin("http://127.0.0.1"))
        assertTrue(WebUsbPolicy.isWebUsbAllowedOrigin("http://127.0.0.1:9000/app"))
        assertTrue(WebUsbPolicy.isWebUsbAllowedOrigin("http://[::1]"))
        assertTrue(WebUsbPolicy.isWebUsbAllowedOrigin("http://[::1]:5173/"))

        assertEquals("https://flash.android.com", WebUsbPolicy.normalizeWebUsbOrigin("https://FLASH.ANDROID.COM:443/x"))
        assertEquals("http://localhost", WebUsbPolicy.normalizeWebUsbOrigin("http://localhost:80/a"))
        assertEquals("http://[::1]:8000", WebUsbPolicy.normalizeWebUsbOrigin("http://[::1]:8000/a"))

        // Rejected origins: plain remote http, LAN IPs, file, about, data, javascript, blank.
        assertFalse(WebUsbPolicy.isWebUsbAllowedOrigin("http://example.com"))
        assertFalse(WebUsbPolicy.isWebUsbAllowedOrigin("http://192.168.1.10/flash"))
        assertFalse(WebUsbPolicy.isWebUsbAllowedOrigin("file:///sdcard/index.html"))
        assertFalse(WebUsbPolicy.isWebUsbAllowedOrigin("about:blank"))
        assertFalse(WebUsbPolicy.isWebUsbAllowedOrigin("data:text/html,<h1>hi</h1>"))
        assertFalse(WebUsbPolicy.isWebUsbAllowedOrigin("javascript:alert(1)"))
        assertFalse(WebUsbPolicy.isWebUsbAllowedOrigin(""))
        assertFalse(WebUsbPolicy.isWebUsbAllowedOrigin(null))
        assertNull(WebUsbPolicy.normalizeWebUsbOrigin("http://example.com"))
    }

    @Test
    fun `device filter matching checks vendor product serial device class and interface class`() {
        // Vendor + product matching.
        assertTrue(
            WebUsbPolicy.matchesWebUsbFilter(
                pixelAdbAndFastboot,
                WebUsbDeviceFilter(vendorId = 0x18D1, productId = 0x4EE7),
            ),
        )
        assertFalse(
            WebUsbPolicy.matchesWebUsbFilter(
                pixelAdbAndFastboot,
                WebUsbDeviceFilter(vendorId = 0x18D1, productId = 0x4EE0),
            ),
        )

        // Serial number matching.
        assertTrue(
            WebUsbPolicy.matchesWebUsbFilter(
                pixelAdbAndFastboot,
                WebUsbDeviceFilter(serialNumber = "PIXEL9"),
            ),
        )
        assertFalse(
            WebUsbPolicy.matchesWebUsbFilter(
                pixelAdbAndFastboot,
                WebUsbDeviceFilter(serialNumber = "OTHER"),
            ),
        )
        assertFalse(
            WebUsbPolicy.matchesWebUsbFilter(
                cdcSerialDevice,
                WebUsbDeviceFilter(serialNumber = "ANY"),
            ),
        )

        // Interface class/subclass/protocol matching (ADB & Fastboot on composite device with deviceClass=0).
        assertTrue(
            WebUsbPolicy.matchesWebUsbFilter(
                pixelAdbAndFastboot,
                WebUsbDeviceFilter(classCode = 0xFF, subclassCode = 0x42, protocolCode = 0x01),
            ),
        )
        assertTrue(
            WebUsbPolicy.matchesWebUsbFilter(
                pixelAdbAndFastboot,
                WebUsbDeviceFilter(classCode = 0xFF, subclassCode = 0x42, protocolCode = 0x03),
            ),
        )
        assertFalse(
            WebUsbPolicy.matchesWebUsbFilter(
                pixelAdbAndFastboot,
                WebUsbDeviceFilter(classCode = 0xFF, subclassCode = 0x42, protocolCode = 0x99),
            ),
        )

        // Device-level class matching (CDC ACM).
        assertTrue(
            WebUsbPolicy.matchesWebUsbFilter(
                cdcSerialDevice,
                WebUsbDeviceFilter(classCode = 0x02),
            ),
        )
        assertFalse(
            WebUsbPolicy.matchesWebUsbFilter(
                cdcSerialDevice,
                WebUsbDeviceFilter(classCode = 0xFF),
            ),
        )
    }

    @Test
    fun `empty filters match all devices and exclusion filters exclude matches`() {
        assertTrue(WebUsbPolicy.matchesWebUsbRequest(pixelAdbAndFastboot, emptyList()))
        assertTrue(WebUsbPolicy.matchesWebUsbRequest(cdcSerialDevice, emptyList()))
        assertFalse(
            WebUsbPolicy.matchesWebUsbRequest(
                pixelAdbAndFastboot,
                filters = emptyList(),
                exclusionFilters = listOf(WebUsbDeviceFilter(vendorId = 0x18D1)),
            ),
        )
        assertTrue(
            WebUsbPolicy.matchesWebUsbRequest(
                cdcSerialDevice,
                filters = emptyList(),
                exclusionFilters = listOf(WebUsbDeviceFilter(vendorId = 0x18D1)),
            ),
        )
    }

    @Test
    fun `packControlRequestType covers every direction requestType and recipient combination`() {
        val directions = mapOf("out" to 0x00, "in" to 0x80)
        val types = mapOf("standard" to 0x00, "class" to 0x20, "vendor" to 0x40)
        val recipients = mapOf("device" to 0x00, "interface" to 0x01, "endpoint" to 0x02, "other" to 0x03)

        for ((dir, dirBits) in directions) {
            for ((type, typeBits) in types) {
                for ((rec, recBits) in recipients) {
                    val expected = dirBits or typeBits or recBits
                    assertEquals(
                        expected,
                        WebUsbPolicy.packControlRequestType(dir, type, rec),
                        "dir=$dir type=$type recipient=$rec",
                    )
                }
            }
        }

        // Known spec spot-checks: GET_DESCRIPTOR (in, standard, device) = 0x80, CLEAR_FEATURE endpoint = 0x02.
        assertEquals(0x80, WebUsbPolicy.packControlRequestType("in", "standard", "device"))
        assertEquals(0x02, WebUsbPolicy.packControlRequestType("out", "standard", "endpoint"))
        assertEquals(0xC1, WebUsbPolicy.packControlRequestType("in", "vendor", "interface"))
        assertEquals(0x21, WebUsbPolicy.packControlRequestType("out", "class", "interface"))

        assertFailsWith<IllegalArgumentException> {
            WebUsbPolicy.packControlRequestType("both", "standard", "device")
        }
        assertFailsWith<IllegalArgumentException> {
            WebUsbPolicy.packControlRequestType("in", "reserved", "device")
        }
        assertFailsWith<IllegalArgumentException> {
            WebUsbPolicy.packControlRequestType("in", "standard", "bus")
        }
    }

    @Test
    fun `endpoint descriptor and version helpers decode USB bytes accurately`() {
        assertEquals(1, WebUsbPolicy.parseEndpointNumber(0x81))
        assertEquals("in", WebUsbPolicy.parseEndpointDirection(0x81))
        assertEquals(2, WebUsbPolicy.parseEndpointNumber(0x02))
        assertEquals("out", WebUsbPolicy.parseEndpointDirection(0x02))

        assertEquals("control", WebUsbPolicy.parseEndpointType(0x00))
        assertEquals("isochronous", WebUsbPolicy.parseEndpointType(0x01))
        assertEquals("bulk", WebUsbPolicy.parseEndpointType(0x02))
        assertEquals("interrupt", WebUsbPolicy.parseEndpointType(0x03))

        assertEquals(0x81, WebUsbPolicy.packEndpointAddress("in", 1))
        assertEquals(0x02, WebUsbPolicy.packEndpointAddress("out", 2))
        assertFailsWith<IllegalArgumentException> { WebUsbPolicy.packEndpointAddress("in", 16) }

        assertEquals(Triple(2, 0, 0), WebUsbPolicy.parseUsbVersion("2.0"))
        assertEquals(Triple(2, 1, 0), WebUsbPolicy.parseUsbVersion("2.10"))
        assertEquals(Triple(3, 2, 1), WebUsbPolicy.parseUsbVersion("3.21"))

        assertEquals(Triple(2, 1, 0), WebUsbPolicy.parseBcdVersion(0x0210))
        assertEquals(Triple(12, 3, 4), WebUsbPolicy.parseBcdVersion(0x1234))

        val rawDesc = ByteArray(18).apply {
            this[2] = 0x10; this[3] = 0x02 // bcdUSB = 0x0210 -> 2.1.0
            this[12] = 0x45; this[13] = 0x01 // bcdDevice = 0x0145 -> 1.4.5
        }
        val versions = WebUsbPolicy.parseRawDeviceVersions(rawDesc)
        assertEquals(Triple(2, 1, 0) to Triple(1, 4, 5), versions)
        assertEquals("18D1:4EE7", WebUsbPolicy.formatVidPid(0x18D1, 0x4EE7))
    }
}
