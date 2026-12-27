package com.vayunmathur.shop.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ShipmentCarrierTest {
    @Test
    fun detect_recognizesEverySupportedCarrier() {
        assertEquals(ShipmentCarrier.UPS, ShipmentCarrier.detect("1Z999AA10123456784"))
        assertEquals(ShipmentCarrier.UPS, ShipmentCarrier.detect("1z 999-aa1-0123-4567-84"))

        assertEquals(ShipmentCarrier.USPS, ShipmentCarrier.detect("9400111899223333444455"))
        assertEquals(ShipmentCarrier.USPS, ShipmentCarrier.detect("9205590175547700000000"))
        assertEquals(ShipmentCarrier.USPS, ShipmentCarrier.detect("9300120111405209354600"))
        assertEquals(ShipmentCarrier.USPS, ShipmentCarrier.detect("420941079400111899223333444455"))
        assertEquals(ShipmentCarrier.USPS, ShipmentCarrier.detect("70123456789012345678"))
        assertEquals(ShipmentCarrier.USPS, ShipmentCarrier.detect("EA123456789US"))

        assertEquals(ShipmentCarrier.FEDEX, ShipmentCarrier.detect("123456789012"))
        assertEquals(ShipmentCarrier.FEDEX, ShipmentCarrier.detect("123456789012345"))
        assertEquals(ShipmentCarrier.FEDEX, ShipmentCarrier.detect("02020702138121500000"))
        assertEquals(ShipmentCarrier.FEDEX, ShipmentCarrier.detect("9612804123456789012345"))

        assertEquals(ShipmentCarrier.DHL_EXPRESS, ShipmentCarrier.detect("1234567890"))
        assertEquals(ShipmentCarrier.DHL_EXPRESS, ShipmentCarrier.detect("JD014600006753829100"))

        assertEquals(ShipmentCarrier.DHL_ECOMMERCE, ShipmentCarrier.detect("GM295117344000123456"))
        assertEquals(ShipmentCarrier.DHL_ECOMMERCE, ShipmentCarrier.detect("JJD000225107123456789"))
        assertEquals(ShipmentCarrier.DHL_ECOMMERCE, ShipmentCarrier.detect("9274890123456789012345"))
        assertEquals(ShipmentCarrier.DHL_ECOMMERCE, ShipmentCarrier.detect("420902109274890123456789012345"))

        assertEquals(ShipmentCarrier.AMAZON_LOGISTICS, ShipmentCarrier.detect("TBA123456789012"))
        assertEquals(ShipmentCarrier.AMAZON_LOGISTICS, ShipmentCarrier.detect("TBM123456789012345"))

        assertEquals(ShipmentCarrier.ONTRAC, ShipmentCarrier.detect("1LS723456789012"))
        assertEquals(ShipmentCarrier.ONTRAC, ShipmentCarrier.detect("LX12345678"))
        assertEquals(ShipmentCarrier.ONTRAC, ShipmentCarrier.detect("D10012345678901"))
        assertEquals(ShipmentCarrier.ONTRAC, ShipmentCarrier.detect("C10999911320231"))

        assertEquals(ShipmentCarrier.ROYAL_MAIL, ShipmentCarrier.detect("AB123456789GB"))
        assertEquals(ShipmentCarrier.ROYAL_MAIL, ShipmentCarrier.detect("TQ12345678901234"))

        assertEquals(ShipmentCarrier.CANADA_POST, ShipmentCarrier.detect("1234567890123456"))
        assertEquals(ShipmentCarrier.CANADA_POST, ShipmentCarrier.detect("EE123456789CA"))

        assertEquals(ShipmentCarrier.DPD, ShipmentCarrier.detect("01501234567890"))

        assertEquals(ShipmentCarrier.GLS, ShipmentCarrier.detect("41001234567"))
        assertEquals(ShipmentCarrier.GLS, ShipmentCarrier.detect("Z87R42M1"))
    }

    @Test
    fun detect_fallsBackToOtherForInvalidOrCustomInputs() {
        assertEquals(ShipmentCarrier.OTHER, ShipmentCarrier.detect(""))
        assertEquals(ShipmentCarrier.OTHER, ShipmentCarrier.detect("   "))
        assertEquals(ShipmentCarrier.OTHER, ShipmentCarrier.detect("1Z123"))
        assertEquals(ShipmentCarrier.OTHER, ShipmentCarrier.detect("CUSTOM-ORDER-42"))
        assertEquals(ShipmentCarrier.OTHER, ShipmentCarrier.detect("https://track.example.com/pkg/123"))
        assertEquals(ShipmentCarrier.OTHER, ShipmentCarrier.detect("12345"))
    }

    @Test
    fun trackingUrl_generatesValidatedHttpsUrlsForEveryCarrier() {
        val samples =
            mapOf(
                ShipmentCarrier.UPS to "1Z 999 AA1 01 2345 6784",
                ShipmentCarrier.USPS to "9400 1118 9922 3333 4444 55",
                ShipmentCarrier.FEDEX to "1234-5678-9012",
                ShipmentCarrier.DHL_EXPRESS to "1234567890",
                ShipmentCarrier.DHL_ECOMMERCE to "GM295117344000123456",
                ShipmentCarrier.AMAZON_LOGISTICS to "TBA123456789012",
                ShipmentCarrier.ONTRAC to "D10012345678901",
                ShipmentCarrier.ROYAL_MAIL to "AB123456789GB",
                ShipmentCarrier.CANADA_POST to "1234567890123456",
                ShipmentCarrier.DPD to "01501234567890",
                ShipmentCarrier.GLS to "41001234567",
            )
        for ((carrier, raw) in samples) {
            val url = ShipmentCarrier.trackingUrl(carrier, raw)
            assertNotNull(url, "expected URL for $carrier")
            assertTrue(url.startsWith("https://"), "expected https URL for $carrier: $url")
            assertEquals(url, MerchantUrls.httpsUrl(url), "URL must pass MerchantUrls.httpsUrl: $url")
            assertTrue(
                url.contains(ShipmentCarrier.normalizeTrackingNumber(raw)),
                "expected normalized code in $url",
            )
        }
    }

    @Test
    fun trackingUrl_encodesSpecialCharsAndRejectsUnsafeCustomUrls() {
        val encoded = ShipmentCarrier.trackingUrl(ShipmentCarrier.UPS, "1Z999/../../evil?a=1")
        assertNotNull(encoded)
        assertTrue(encoded.startsWith("https://www.ups.com/track?tracknum="))
        assertFalse(encoded.contains("evil?a=1"))

        assertEquals(
            "https://track.example.com/pkg/42",
            ShipmentCarrier.trackingUrl(
                ShipmentCarrier.OTHER,
                "CUSTOM-42",
                customUrl = "https://track.example.com/pkg/42",
            ),
        )
        assertEquals(
            "https://track.example.com/direct",
            ShipmentCarrier.trackingUrl(ShipmentCarrier.OTHER, "https://track.example.com/direct"),
        )
        assertNull(ShipmentCarrier.trackingUrl(ShipmentCarrier.OTHER, "CUSTOM-42"))
        assertNull(
            ShipmentCarrier.trackingUrl(
                ShipmentCarrier.OTHER,
                "CUSTOM-42",
                customUrl = "http://track.example.com/42",
            ),
        )
        assertNull(
            ShipmentCarrier.trackingUrl(
                ShipmentCarrier.OTHER,
                "CUSTOM-42",
                customUrl = "javascript:alert(1)",
            ),
        )
        assertNull(
            ShipmentCarrier.trackingUrl(
                ShipmentCarrier.OTHER,
                "CUSTOM-42",
                customUrl = "https://127.0.0.1/track",
            ),
        )
        assertNull(ShipmentCarrier.trackingUrl(ShipmentCarrier.UPS, "   "))
    }

    @Test
    fun customUrlValidationAndEnumParsing() {
        assertTrue(ShipmentCarrier.isValidOptionalCustomUrl(""))
        assertTrue(ShipmentCarrier.isValidOptionalCustomUrl("   "))
        assertTrue(ShipmentCarrier.isValidOptionalCustomUrl("https://track.example.com/123"))
        assertFalse(ShipmentCarrier.isValidOptionalCustomUrl("http://track.example.com/123"))
        assertFalse(ShipmentCarrier.isValidOptionalCustomUrl("https://localhost/123"))
        assertFalse(ShipmentCarrier.isValidOptionalCustomUrl("not a url"))

        for (carrier in ShipmentCarrier.entries) {
            assertEquals(carrier, ShipmentCarrier.fromId(carrier.id))
        }
        assertEquals(ShipmentCarrier.OTHER, ShipmentCarrier.fromId(null))
        assertEquals(ShipmentCarrier.OTHER, ShipmentCarrier.fromId("unknown_carrier"))

        for (status in ManualShipmentStatus.entries) {
            assertEquals(status, ManualShipmentStatus.fromWire(status.wireValue))
        }
        assertEquals(ManualShipmentStatus.IN_TRANSIT, ManualShipmentStatus.fromWire(null))
        assertEquals(ManualShipmentStatus.IN_TRANSIT, ManualShipmentStatus.fromWire("unknown"))
    }
}
