package com.vayunmathur.wallet.domain

import com.vayunmathur.wallet.data.LoyaltyCardDraft
import com.vayunmathur.wallet.data.PassBuilders
import com.vayunmathur.wallet.ui.encodeBarcodeMatrix
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WalletLoyaltyAndQueryTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val encodeFields: (List<PassField>) -> String = {
        json.encodeToString(ListSerializer(PassField.serializer()), it)
    }

    @Test
    fun `validates and encodes all ten supported barcode formats`() {
        val validSamples =
            mapOf(
                WalletBarcodeFormat.QR to "https://example.invalid/member/42",
                WalletBarcodeFormat.AZTEC to "M1SMITH/JANE          EABC123 SFOJFKUA 0402 225Y014A0025 100",
                WalletBarcodeFormat.PDF417 to "PDF417-TICKET-9921",
                WalletBarcodeFormat.CODE_128 to "LOYALTY-128-9988",
                WalletBarcodeFormat.CODE_39 to "MEMBER-42",
                WalletBarcodeFormat.EAN_13 to "4006381333931",
                WalletBarcodeFormat.EAN_8 to "96385074",
                WalletBarcodeFormat.UPC_A to "036000291452",
                WalletBarcodeFormat.CODABAR to "A123456B",
                WalletBarcodeFormat.ITF to "12345678",
            )
        validSamples.forEach { (format, payload) ->
            assertNull(format.validate(payload), "expected valid $format for $payload")
            val matrix = assertNotNull(encodeBarcodeMatrix(format.storageCode, payload), "encode failed for $format")
            assertTrue(matrix.width > 0 && matrix.height > 0)
        }

        assertEquals(BarcodeValidationError.BAD_CHECK_DIGIT, WalletBarcodeFormat.EAN_13.validate("4006381333932"))
        assertEquals(BarcodeValidationError.WRONG_LENGTH, WalletBarcodeFormat.EAN_8.validate("12345"))
        assertEquals(BarcodeValidationError.DIGITS_ONLY, WalletBarcodeFormat.UPC_A.validate("03600029145X"))
        assertEquals(BarcodeValidationError.EVEN_DIGITS_REQUIRED, WalletBarcodeFormat.ITF.validate("12345"))
        assertEquals(BarcodeValidationError.UNSUPPORTED_CHARACTERS, WalletBarcodeFormat.CODE_39.validate("BAD@CHAR"))
    }

    @Test
    fun `builds loyalty card, BCBP pass preserving raw barcode, and duplicate`() {
        val loyalty =
            PassBuilders.fromLoyaltyDraft(
                draft =
                    LoyaltyCardDraft(
                        storeName = "Corner Market",
                        cardNumber = "4006381333931",
                        format = WalletBarcodeFormat.EAN_13,
                        accentRgb = "rgb(16, 128, 72)",
                        balance = "$45.00",
                        expiryDateInput = "2027-12-31",
                        notes = "Family account",
                    ),
                existing = null,
                encodeFields = encodeFields,
                nowMs = FIXED_NOW_MS,
            )
        assertEquals(PassSource.LOYALTY_CARD.name, loyalty.source)
        assertEquals("4006381333931", loyalty.barcodeMessage)
        assertEquals("2027-12-31T23:59:59Z", loyalty.expirationDate)
        assertEquals("$45.00", loyalty.balance)

        val rawBcbp = "M1SMITH/JANE          EABC123 SFOJFKUA 0402 225Y014A0025 100"
        val parsed = assertNotNull(BcbpParser.parse(rawBcbp, LocalDate.of(2026, 8, 12)))
        val boarding =
            PassBuilders.fromBcbp(
                boardingPass = parsed,
                format = WalletBarcodeFormat.AZTEC,
                catalog = AviationCatalog.EMPTY,
                encodeFields = encodeFields,
                nowMs = FIXED_NOW_MS,
            )
        assertEquals(rawBcbp, boarding.barcodeMessage)
        assertEquals(PassSource.BCBP_BOARDING_PASS.name, boarding.source)
        assertEquals(PassKind.BOARDING_PASS.name, boarding.kind)

        val dup = PassBuilders.duplicate(loyalty, "Copy", "", FIXED_NOW_MS + 10L)
        assertNotEquals(loyalty.id, dup.id)
        assertTrue(dup.logoText.endsWith("(Copy)"))
        assertFalse(dup.isPinned)
    }

    @Test
    fun `filters by search tokens, category chips, hide expired, and pins first`() {
        val items =
            listOf(
                PassQueryItem(
                    "bp-soon",
                    "BOARDING_PASS",
                    false,
                    "2026-08-13T08:00:00Z",
                    "2026-08-14T08:00:00Z",
                    "UA 402 SFO JFK",
                ),
                PassQueryItem("loyalty-pin", "STORE_CARD", true, "", "", "Corner Market 4006381333931"),
                PassQueryItem(
                    "coupon-exp",
                    "COUPON",
                    false,
                    "2026-01-01T00:00:00Z",
                    "2026-01-02T00:00:00Z",
                    "Coffee 20%",
                ),
            )
        assertEquals(
            listOf("loyalty-pin", "bp-soon", "coupon-exp"),
            filterAndOrderPasses(items, "", PassFilter.ALL, hideExpired = false, nowMs = FIXED_NOW_MS),
        )
        assertEquals(
            listOf("loyalty-pin", "bp-soon"),
            filterAndOrderPasses(items, "", PassFilter.ALL, hideExpired = true, nowMs = FIXED_NOW_MS),
        )
        assertEquals(
            listOf("coupon-exp"),
            filterAndOrderPasses(items, "", PassFilter.EXPIRED, hideExpired = true, nowMs = FIXED_NOW_MS),
        )
        assertEquals(
            listOf("bp-soon"),
            filterAndOrderPasses(items, "jfk 402", PassFilter.ALL, hideExpired = false, nowMs = FIXED_NOW_MS),
        )
        assertEquals(
            listOf("loyalty-pin"),
            filterAndOrderPasses(items, "", PassFilter.STORE_CARD, hideExpired = false, nowMs = FIXED_NOW_MS),
        )
    }

    @Test
    fun `computes deterministic countdown badges and user expiry dates`() {
        assertEquals(
            PassCountdown.Expired,
            computePassCountdown("2026-01-01T00:00:00Z", "2026-01-02T00:00:00Z", FIXED_NOW_MS),
        )
        assertEquals(PassCountdown.Today, computePassCountdown("2026-08-12T18:00:00Z", "", FIXED_NOW_MS))
        assertEquals(PassCountdown.Tomorrow, computePassCountdown("2026-08-13T09:00:00Z", "", FIXED_NOW_MS))
        assertEquals(PassCountdown.InDays(5), computePassCountdown("2026-08-17T09:00:00Z", "", FIXED_NOW_MS))
        assertNull(computePassCountdown("", "", FIXED_NOW_MS))

        assertEquals("2027-05-01T23:59:59Z", parseUserExpiryDate("2027-05-01"))
        assertEquals("", parseUserExpiryDate("   "))
        assertNull(parseUserExpiryDate("not-a-date"))
        assertEquals("2027-05-01", isoToDateInput("2027-05-01T23:59:59Z"))
    }

    @Test
    fun `parses structured live flight status, OpenSky ADS-B fallback, and corrupt cache`() {
        val structuredJson =
            """
            {
              "flightCode": "UA 402",
              "status": "delayed",
              "departure": {"scheduled": "08:30", "estimated": "08:55", "terminal": "3", "gate": "F14"},
              "arrival": {"scheduled": "17:05", "estimated": "17:28", "terminal": "7", "gate": "B22"},
              "aircraft": "77W",
              "delayMinutes": 25
            }
            """.trimIndent()
        val parsed = assertNotNull(FlightStatusParser.parseStructuredStatus(structuredJson, "UA 402", FIXED_NOW_MS))
        assertEquals(FlightPhase.DELAYED, parsed.phase)
        assertEquals("F14", parsed.departureGate)
        assertEquals("3", parsed.departureTerminal)
        assertEquals(25, parsed.delayMinutes)

        val encoded = FlightStatusParser.encode(parsed)
        assertEquals(parsed, FlightStatusParser.decode(encoded))
        assertNull(FlightStatusParser.decode("{corrupt"))

        val openSkyJson =
            """{"time":1786500000,"states":[["a1b2c3","UAL402  ","United States",1786500000,1786500000,-100.0,39.0,10972.8,false]]}"""
        val callsigns = FlightStatusParser.candidateCallsigns("UA", "0402")
        assertTrue("UAL402" in callsigns)
        val live = assertNotNull(FlightStatusParser.parseOpenSkyStates(openSkyJson, "UA 402", callsigns, FIXED_NOW_MS))
        assertEquals(FlightPhase.DEPARTED, live.phase)
        assertEquals(36_000, live.altitudeFeet)

        assertNull(FlightStatusParser.parseStructuredStatus("""{"status":"unknown"}""", "UA 402", FIXED_NOW_MS))
    }

    private companion object {
        // 2026-08-12T06:40:00Z
        const val FIXED_NOW_MS = 1_786_500_000_000L
    }
}
