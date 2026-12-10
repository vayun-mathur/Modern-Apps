package com.vayunmathur.home.domain

import com.vayunmathur.home.protocol.AttributeDto
import com.vayunmathur.home.protocol.ClusterId
import com.vayunmathur.home.protocol.ColorAttribute
import com.vayunmathur.home.protocol.DeviceDto
import com.vayunmathur.home.protocol.DoorLockAttribute
import com.vayunmathur.home.protocol.EndpointDto
import com.vayunmathur.home.protocol.LevelAttribute
import com.vayunmathur.home.protocol.OnOffAttribute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Pairing payload, Wi-Fi provisioning, color-temp, sensor formatting, and BLE permission tests. */
class MatterCommissioningTest {
    @Test
    fun manualCodeValidation() {
        assertTrue(isValidManualCode("34970112332"))
        assertTrue(isValidManualCode("3497 0112 332"))
        assertTrue(isValidManualCode("349701123323497011233"))
        assertFalse(isValidManualCode("20202021"))
        assertFalse(isValidManualCode("3497011233"))
        assertFalse(isValidManualCode("3497011233A"))
        assertFalse(isValidManualCode(""))
        // Non-ASCII Unicode digits must be rejected (hub firmware requires ASCII '0'..'9').
        assertFalse(isValidManualCode("\u0663\u0664\u0669\u0667\u0660\u0661\u0661\u0662\u0663\u0663\u0662"))
        assertTrue(isValidManualCode(" 3497-0112-332\n\t"))
        assertEquals("34970112332", normalizeManualCode("3497-0112-332\r\n"))
    }

    @Test
    fun qrPayloadValidation() {
        assertTrue(MatterCommissioning.isValidQrPayload("MT:Y.K9042C00KA0648G00"))
        assertTrue(MatterCommissioning.isValidPayload("MT:Y.K9042C00KA0648G00"))
        assertTrue(MatterCommissioning.isValidPayload("3497-0112-332"))
        assertFalse(MatterCommissioning.isValidQrPayload("MT:SHORT"))
        assertFalse(MatterCommissioning.isValidQrPayload("HTTP:Y.K9042C00KA0648G00"))
        assertFalse(MatterCommissioning.isValidQrPayload("MT:invalid_lowercase_chars"))
        assertEquals(
            "MT:Y.K9042C00KA0648G00",
            MatterCommissioning.normalizePayload("  MT:Y.K9042C00KA0648G00  "),
        )
        assertEquals("34970112332", MatterCommissioning.normalizePayload("3497-0112-332"))
    }

    @Test
    fun wifiCredentialValidation() {
        assertNull(MatterCommissioning.validateWifiCredentials("HomeWiFi", "supersecret"))
        assertNull(MatterCommissioning.validateWifiCredentials("OpenGuest", ""))
        assertEquals(
            WifiValidationError.EMPTY_SSID,
            MatterCommissioning.validateWifiCredentials("", "supersecret"),
        )
        assertEquals(
            WifiValidationError.SSID_TOO_LONG,
            MatterCommissioning.validateWifiCredentials("a".repeat(33), "supersecret"),
        )
        assertEquals(
            WifiValidationError.PSK_TOO_SHORT,
            MatterCommissioning.validateWifiCredentials("HomeWiFi", "short"),
        )
        assertEquals(
            WifiValidationError.PSK_TOO_LONG,
            MatterCommissioning.validateWifiCredentials("HomeWiFi", "p".repeat(65)),
        )
    }

    @Test
    fun colorTempAndSensorFormatting() {
        assertEquals(153, ColorTempScale.clampMireds(100f))
        assertEquals(500, ColorTempScale.clampMireds(600f))
        assertEquals(2000, ColorTempScale.miredsToKelvin(500))
        assertEquals(6536, ColorTempScale.miredsToKelvin(153))

        assertEquals("21.5°C", formatTemperatureC("2150"))
        assertEquals("21.5°C", formatTemperatureC(" 2150 "))
        assertEquals("21.6°C", formatTemperatureC("2159"))
        assertEquals("-0.5°C", formatTemperatureC("-50"))
        assertEquals("22.3°C", formatTemperatureC("22.34"))
        assertNull(formatTemperatureC("-32768"))
        assertNull(formatTemperatureC("1e30"))
        assertNull(formatTemperatureC("-1e30"))
        assertNull(formatTemperatureC("bad"))
        assertNull(formatTemperatureC("NaN"))
        assertNull(formatTemperatureC("Infinity"))
        assertNull(formatTemperatureC("-Infinity"))

        assertEquals("48%", formatHumidityPercent("4820"))
        assertEquals("55%", formatHumidityPercent("55"))
        assertEquals("100%", formatHumidityPercent(Int.MAX_VALUE.toString()))
        assertNull(formatHumidityPercent("-1"))
        assertNull(formatHumidityPercent("65535"))
        assertNull(formatHumidityPercent("bad"))

        assertEquals(true, parseOccupancy("true"))
        assertEquals(true, parseOccupancy("TRUE"))
        assertEquals(false, parseOccupancy("false"))
        assertEquals(true, parseOccupancy("1"))
        assertEquals(true, parseOccupancy("3"))
        assertEquals(false, parseOccupancy("0"))
        assertEquals(false, parseOccupancy("2"))
        assertNull(parseOccupancy("bad"))
        assertNull(parseOccupancy("-1"))
    }

    @Test
    fun endpointAndAttributeResolvePerClusterAcrossMultiEndpointDevice() {
        val device =
            DeviceDto(
                nodeId = 42L,
                name = "Combo Light & Lock",
                endpoints =
                    listOf(
                        EndpointDto(0, emptyList()),
                        EndpointDto(1, listOf(ClusterId.ON_OFF)),
                        EndpointDto(2, listOf(ClusterId.LEVEL_CONTROL, ClusterId.COLOR_CONTROL)),
                        EndpointDto(3, listOf(ClusterId.DOOR_LOCK)),
                    ),
            )
        assertEquals(1, endpointForCluster(device.endpoints, ClusterId.ON_OFF))
        assertEquals(2, endpointForCluster(device.endpoints, ClusterId.LEVEL_CONTROL))
        assertEquals(2, endpointForCluster(device.endpoints, ClusterId.COLOR_CONTROL))
        assertEquals(3, endpointForCluster(device.endpoints, ClusterId.DOOR_LOCK))
        // Fallback skips Root Node endpoint 0 when a cluster is unlisted.
        assertEquals(1, endpointForCluster(device.endpoints, ClusterId.THERMOSTAT))

        val attributes =
            listOf(
                AttributeDto(42L, 0, ClusterId.ON_OFF, OnOffAttribute.ON_OFF, "false"),
                AttributeDto(42L, 1, ClusterId.ON_OFF, OnOffAttribute.ON_OFF, "1"),
                AttributeDto(42L, 1, ClusterId.LEVEL_CONTROL, LevelAttribute.CURRENT_LEVEL, "10"),
                AttributeDto(42L, 2, ClusterId.LEVEL_CONTROL, LevelAttribute.CURRENT_LEVEL, "200"),
                AttributeDto(42L, 2, ClusterId.COLOR_CONTROL, ColorAttribute.COLOR_TEMPERATURE_MIREDS, "300"),
                AttributeDto(42L, 3, ClusterId.DOOR_LOCK, DoorLockAttribute.LOCK_STATE, "1"),
            )
        assertEquals("1", attributeForCluster(attributes, device, ClusterId.ON_OFF, OnOffAttribute.ON_OFF))
        assertEquals(true, parseOnOff("1"))
        assertEquals(
            "200",
            attributeForCluster(attributes, device, ClusterId.LEVEL_CONTROL, LevelAttribute.CURRENT_LEVEL),
        )
        assertEquals(
            "300",
            attributeForCluster(attributes, device, ClusterId.COLOR_CONTROL, ColorAttribute.COLOR_TEMPERATURE_MIREDS),
        )
        assertEquals("1", attributeForCluster(attributes, device, ClusterId.DOOR_LOCK, DoorLockAttribute.LOCK_STATE))
    }

    @Test
    fun blePermissionGateStartsAtApi31() {
        assertFalse(BleProvisionAccess.requiresRuntimeGrant(30))
        assertTrue(BleProvisionAccess.requiresRuntimeGrant(31))
        assertTrue("android.permission.BLUETOOTH_SCAN" in BleProvisionAccess.PERMISSIONS)
        assertTrue("android.permission.BLUETOOTH_CONNECT" in BleProvisionAccess.PERMISSIONS)
    }
}
