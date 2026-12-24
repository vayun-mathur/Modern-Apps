package com.vayunmathur.web.domain

import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WebHardwarePoliciesTest {

    @Test
    fun `WebHidPolicy parses HID report descriptor collections and matches filters`() {
        // Minimal HID Report Descriptor: Usage Page (Generic Desktop 0x01), Usage (Gamepad 0x05),
        // Collection (Application 0x01), Report ID (0x01), Report Size 8, Report Count 4, Input (Data,Var,Abs), End Collection
        val desc = byteArrayOf(
            0x05, 0x01, // Usage Page (Generic Desktop)
            0x09, 0x05, // Usage (Gamepad)
            0xA1.toByte(), 0x01, // Collection (Application)
            0x85.toByte(), 0x01, // Report ID (1)
            0x75, 0x08, // Report Size (8)
            0x95.toByte(), 0x04, // Report Count (4)
            0x81.toByte(), 0x02, // Input (Data, Var, Abs)
            0xC0.toByte(), // End Collection
        )
        val collections = WebHidPolicy.parseReportDescriptor(desc)
        assertEquals(1, collections.size)
        assertEquals(0x01, collections[0].usagePage)
        assertEquals(0x05, collections[0].usage)
        assertEquals(1, collections[0].inputReports.single().reportId)
        assertTrue(WebHidPolicy.usesNumberedReports(collections))

        val dev = WebHidDeviceInfo(
            deviceKey = "1:2:hid:0",
            deviceId = 1,
            vendorId = 0x054C,
            productId = 0x0CE6,
            productName = "DualSense",
            interfaceNumber = 0,
            collections = collections,
        )
        assertTrue(WebHidPolicy.matchesRequest(dev, listOf(WebHidDeviceFilter(usagePage = 0x01, usage = 0x05))))
        assertFalse(WebHidPolicy.matchesRequest(dev, listOf(WebHidDeviceFilter(usagePage = 0xFF00))))
        assertFalse(
            WebHidPolicy.matchesRequest(
                dev,
                filters = listOf(WebHidDeviceFilter(vendorId = 0x054C)),
                exclusionFilters = listOf(WebHidDeviceFilter(productId = 0x0CE6)),
            ),
        )

        val framed = WebHidPolicy.frameReportPayload(2, byteArrayOf(0xAA.toByte(), 0xBB.toByte()))
        assertContentEquals(byteArrayOf(0x02, 0xAA.toByte(), 0xBB.toByte()), framed)
        val (rid, payload) = WebHidPolicy.splitInputReport(framed, hasReportIds = true)
        assertEquals(2, rid)
        assertContentEquals(byteArrayOf(0xAA.toByte(), 0xBB.toByte()), payload)
    }

    @Test
    fun `WebBluetoothPolicy canonicalizes 16-bit, 32-bit, alias, and 128-bit UUIDs`() {
        assertEquals(
            "0000180f-0000-1000-8000-00805f9b34fb",
            WebBluetoothPolicy.canonicalizeUuid("battery_service"),
        )
        assertEquals(
            "0000180f-0000-1000-8000-00805f9b34fb",
            WebBluetoothPolicy.canonicalizeUuid("0x180F"),
        )
        assertEquals(
            "0000180f-0000-1000-8000-00805f9b34fb",
            WebBluetoothPolicy.canonicalizeUuid("6159"), // decimal 0x180F from JS number
        )
        assertEquals(
            "00002a37-0000-1000-8000-00805f9b34fb",
            WebBluetoothPolicy.canonicalizeUuid("heart_rate_measurement"),
        )
        assertEquals(
            "12345678-9abc-def0-1234-56789abcdef0",
            WebBluetoothPolicy.canonicalizeUuid("12345678-9ABC-DEF0-1234-56789ABCDEF0"),
        )
        assertNull(WebBluetoothPolicy.canonicalizeUuid("not-a-uuid"))
    }

    @Test
    fun `WebBluetoothPolicy matches scan filters and computes allowed services`() {
        val dev = WebBluetoothDeviceInfo(
            id = "AA:BB:CC:DD:EE:FF",
            name = "Polar H10",
            rssi = -52,
            advertisedServices = listOf("0000180d-0000-1000-8000-00805f9b34fb"),
            manufacturerIds = listOf(0x006B),
        )
        val filter = WebBluetoothLeScanFilter(services = listOf("heart_rate"), namePrefix = "Polar")
        assertTrue(WebBluetoothPolicy.matchesRequest(dev, listOf(filter), acceptAllDevices = false))
        assertFalse(
            WebBluetoothPolicy.matchesRequest(
                dev,
                listOf(WebBluetoothLeScanFilter(services = listOf("battery_service"))),
                acceptAllDevices = false,
            ),
        )
        assertTrue(WebBluetoothPolicy.matchesRequest(dev, emptyList(), acceptAllDevices = true))

        val allowed = WebBluetoothPolicy.allowedServiceUuids(listOf(filter), listOf("battery_service"))
        assertEquals(
            setOf(
                "0000180d-0000-1000-8000-00805f9b34fb",
                "0000180f-0000-1000-8000-00805f9b34fb",
            ),
            allowed,
        )
    }

    @Test
    fun `WebNfcCodec round-trips text, url, mime, empty, and external NDEF records`() {
        val msg = WebNfcMessage(
            records = listOf(
                WebNfcRecord(
                    recordType = "text",
                    encoding = "utf-8",
                    lang = "en",
                    dataBase64 = Base64.getEncoder().encodeToString("Hello NFC".toByteArray()),
                ),
                WebNfcRecord(
                    recordType = "url",
                    dataBase64 = Base64.getEncoder().encodeToString("https://example.com/tag".toByteArray()),
                ),
                WebNfcRecord(
                    recordType = "mime",
                    mediaType = "application/json",
                    id = "rec-3",
                    dataBase64 = Base64.getEncoder().encodeToString("{\"ok\":true}".toByteArray()),
                ),
                WebNfcRecord(recordType = "empty"),
                WebNfcRecord(
                    recordType = "example.com:custom",
                    dataBase64 = Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3)),
                ),
            ),
        )
        val encoded = WebNfcCodec.encodeMessage(msg)
        val decoded = WebNfcCodec.decodeMessage(encoded)

        assertEquals(5, decoded.records.size)
        assertEquals("text", decoded.records[0].recordType)
        assertEquals("en", decoded.records[0].lang)
        assertEquals("Hello NFC", String(Base64.getDecoder().decode(decoded.records[0].dataBase64!!)))

        assertEquals("url", decoded.records[1].recordType)
        assertEquals("https://example.com/tag", String(Base64.getDecoder().decode(decoded.records[1].dataBase64!!)))

        assertEquals("mime", decoded.records[2].recordType)
        assertEquals("application/json", decoded.records[2].mediaType)
        assertEquals("rec-3", decoded.records[2].id)
        assertEquals("{\"ok\":true}", String(Base64.getDecoder().decode(decoded.records[2].dataBase64!!)))

        assertEquals("empty", decoded.records[3].recordType)
        assertEquals("example.com:custom", decoded.records[4].recordType)
        assertContentEquals(byteArrayOf(1, 2, 3), Base64.getDecoder().decode(decoded.records[4].dataBase64!!))

        assertEquals("04:a1:ff", WebNfcCodec.formatSerialNumber(byteArrayOf(0x04, 0xA1.toByte(), 0xFF.toByte())))
    }

    @Test
    fun `WebMidiPolicy validates outgoing MIDI messages and enforces SysEx policy`() {
        val noteOn = byteArrayOf(0x90.toByte(), 0x3C, 0x7F)
        val sysex = byteArrayOf(0xF0.toByte(), 0x7E, 0x7F, 0x06, 0x01, 0xF7.toByte())
        val unterminatedSysex = byteArrayOf(0xF0.toByte(), 0x7E, 0x7F)
        val runningStatus = byteArrayOf(0x3C, 0x7F)

        assertNull(WebMidiPolicy.validateOutgoingMessage(noteOn, sysexEnabled = false))
        assertEquals("InvalidAccessError", WebMidiPolicy.validateOutgoingMessage(sysex, sysexEnabled = false))
        assertNull(WebMidiPolicy.validateOutgoingMessage(sysex, sysexEnabled = true))
        assertEquals("TypeError", WebMidiPolicy.validateOutgoingMessage(unterminatedSysex, sysexEnabled = true))
        assertEquals("TypeError", WebMidiPolicy.validateOutgoingMessage(runningStatus, sysexEnabled = true))
        assertEquals("TypeError", WebMidiPolicy.validateOutgoingMessage(ByteArray(0), sysexEnabled = true))
    }
}
