package com.vayunmathur.home.domain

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
        assertEquals("34970112332", normalizeManualCode("3497-0112-332"))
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
        assertEquals("-0.5°C", formatTemperatureC("-50"))
        assertEquals("22.3°C", formatTemperatureC("22.34"))
        assertNull(formatTemperatureC("bad"))

        assertEquals("48%", formatHumidityPercent("4820"))
        assertEquals("55%", formatHumidityPercent("55"))
        assertNull(formatHumidityPercent("bad"))
    }

    @Test
    fun blePermissionGateStartsAtApi31() {
        assertFalse(BleProvisionAccess.requiresRuntimeGrant(30))
        assertTrue(BleProvisionAccess.requiresRuntimeGrant(31))
        assertTrue("android.permission.BLUETOOTH_SCAN" in BleProvisionAccess.PERMISSIONS)
        assertTrue("android.permission.BLUETOOTH_CONNECT" in BleProvisionAccess.PERMISSIONS)
    }
}
