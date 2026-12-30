package com.vayunmathur.library.network

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StripeCardValidationTest {
    private companion object {
        const val NOW_YEAR = 2026
        const val NOW_MONTH = 6
    }

    @Test
    fun cleanNumberStripsSpacesAndDashesAndRejectsInvalid() {
        assertEquals("4242424242424242", StripeCardValidation.cleanNumber("4242 4242-4242 4242"))
        assertEquals("378282246310005", StripeCardValidation.cleanNumber("3782 822463 10005"))
        assertNull(StripeCardValidation.cleanNumber(""))
        assertNull(StripeCardValidation.cleanNumber("   ---  "))
        assertNull(StripeCardValidation.cleanNumber("4242 4242 4242 424a"))
        assertNull(StripeCardValidation.cleanNumber("12345678901234567890"))
    }

    @Test
    fun passesLuhnChecksLengthAndChecksum() {
        assertTrue(StripeCardValidation.passesLuhn("4242424242424242"))
        assertTrue(StripeCardValidation.passesLuhn("378282246310005"))
        assertTrue(StripeCardValidation.passesLuhn("5555555555554444"))
        assertFalse(StripeCardValidation.passesLuhn("4242424242424243"))
        assertFalse(StripeCardValidation.passesLuhn("424242424242")) // 12 digits: too short
        assertFalse(StripeCardValidation.passesLuhn("42424242424242424242")) // 20 digits: too long
        assertFalse(StripeCardValidation.passesLuhn("4242 4242 4242 4242")) // spaces not stripped
    }

    @Test
    fun detectBrandCoversAllCardNetworks() {
        assertEquals(StripeCardBrand.VISA, StripeCardValidation.detectBrand("4242424242424242"))
        assertEquals(StripeCardBrand.MASTERCARD, StripeCardValidation.detectBrand("5555555555554444"))
        assertEquals(StripeCardBrand.MASTERCARD, StripeCardValidation.detectBrand("2221000000000009"))
        assertEquals(StripeCardBrand.AMEX, StripeCardValidation.detectBrand("3782 822463 10005"))
        assertEquals(StripeCardBrand.AMEX, StripeCardValidation.detectBrand("340000000000009"))
        assertEquals(StripeCardBrand.DISCOVER, StripeCardValidation.detectBrand("6011111111111117"))
        assertEquals(StripeCardBrand.DISCOVER, StripeCardValidation.detectBrand("6500000000000000"))
        assertEquals(StripeCardBrand.DISCOVER, StripeCardValidation.detectBrand("6221260000000000"))
        assertEquals(StripeCardBrand.DINERS, StripeCardValidation.detectBrand("30569309025904"))
        assertEquals(StripeCardBrand.DINERS, StripeCardValidation.detectBrand("36000000000000"))
        assertEquals(StripeCardBrand.JCB, StripeCardValidation.detectBrand("3530111333300000"))
        assertEquals(StripeCardBrand.UNIONPAY, StripeCardValidation.detectBrand("6200000000000000"))
        assertEquals(StripeCardBrand.UNKNOWN, StripeCardValidation.detectBrand("9999999999999999"))
        assertEquals(StripeCardBrand.UNKNOWN, StripeCardValidation.detectBrand(""))
    }

    @Test
    fun formatCardNumberUsesAmexAndFourDigitGrouping() {
        assertEquals("4242 4242 4242 4242", StripeCardValidation.formatCardNumber("4242424242424242"))
        assertEquals("4242 4242 4242 4242 123", StripeCardValidation.formatCardNumber("424242424242424212345"))
        assertEquals("3782 822463 10005", StripeCardValidation.formatCardNumber("37828224631000599"))
        assertEquals("3412 345678", StripeCardValidation.formatCardNumber("3412-345678"))
        assertEquals("", StripeCardValidation.formatCardNumber("abc"))
    }

    @Test
    fun parseExpiryAndIsExpiredHandleShortAndLongYears() {
        assertEquals(5 to 2028, StripeCardValidation.parseExpiry("05/28"))
        assertEquals(12 to 2030, StripeCardValidation.parseExpiry("12/2030"))
        assertEquals(1 to 2026, StripeCardValidation.parseExpiry("1/26"))
        assertNull(StripeCardValidation.parseExpiry("00/28"))
        assertNull(StripeCardValidation.parseExpiry("13/28"))
        assertNull(StripeCardValidation.parseExpiry("05/1999"))
        assertNull(StripeCardValidation.parseExpiry("05/2101"))
        assertNull(StripeCardValidation.parseExpiry("05/202"))
        assertNull(StripeCardValidation.parseExpiry("0528"))

        assertTrue(StripeCardValidation.isExpired(5, 2026, NOW_YEAR, NOW_MONTH))
        assertTrue(StripeCardValidation.isExpired(12, 2025, NOW_YEAR, NOW_MONTH))
        assertFalse(StripeCardValidation.isExpired(6, 2026, NOW_YEAR, NOW_MONTH))
        assertFalse(StripeCardValidation.isExpired(7, 2026, NOW_YEAR, NOW_MONTH))
        assertFalse(StripeCardValidation.isExpired(1, 2027, NOW_YEAR, NOW_MONTH))
    }

    @Test
    fun fieldErrorHelpersReturnNullForBlankAndExpectedCodesForErrors() {
        assertNull(StripeCardValidation.numberError(""))
        assertNull(StripeCardValidation.numberError("   "))
        assertNull(StripeCardValidation.numberError("4242 4242 4242 4242"))
        assertEquals(StripeCardValidation.numberError("4242abcd"), StripeCardValidationError.NON_DIGITS)
        assertEquals(StripeCardValidation.numberError("4242 4242 4242 4243"), StripeCardValidationError.INVALID_NUMBER)

        assertNull(StripeCardValidation.expiryError("", NOW_YEAR, NOW_MONTH))
        assertNull(StripeCardValidation.expiryError("06/26", NOW_YEAR, NOW_MONTH))
        assertEquals(
            StripeCardValidationError.INVALID_EXPIRY,
            StripeCardValidation.expiryError("99/28", NOW_YEAR, NOW_MONTH),
        )
        assertEquals(
            StripeCardValidationError.EXPIRED,
            StripeCardValidation.expiryError("05/26", NOW_YEAR, NOW_MONTH),
        )

        assertNull(StripeCardValidation.cvcError(""))
        assertNull(StripeCardValidation.cvcError("123", StripeCardBrand.VISA))
        assertNull(StripeCardValidation.cvcError("1234", StripeCardBrand.AMEX))
        assertNull(StripeCardValidation.cvcError("123", StripeCardBrand.UNKNOWN))
        assertNull(StripeCardValidation.cvcError("1234", StripeCardBrand.UNKNOWN))
        assertEquals(StripeCardValidationError.INVALID_CVC, StripeCardValidation.cvcError("123", StripeCardBrand.AMEX))
        assertEquals(StripeCardValidationError.INVALID_CVC, StripeCardValidation.cvcError("1234", StripeCardBrand.VISA))
        assertEquals(StripeCardValidationError.INVALID_CVC, StripeCardValidation.cvcError("12a"))
    }

    @Test
    fun validateBuildsCleanCardInputAndRejectsInvalidFields() {
        val valid =
            StripeCardValidation.validate(
                numberRaw = "4242 4242 4242 4242",
                expiryRaw = "12/28",
                cvcRaw = " 123 ",
                postalCodeRaw = " 94107 ",
                nowYear = NOW_YEAR,
                nowMonth = NOW_MONTH,
            )
        assertNotNull(valid)
        assertEquals("4242424242424242", valid.number)
        assertEquals(12, valid.expMonth)
        assertEquals(2028, valid.expYear)
        assertEquals("123", valid.cvc)
        assertEquals("94107", valid.postalCode)

        val validAmexNoPostal =
            StripeCardValidation.validate(
                numberRaw = "3782 822463 10005",
                expiryRaw = "06/26",
                cvcRaw = "1234",
                postalCodeRaw = "   ",
                nowYear = NOW_YEAR,
                nowMonth = NOW_MONTH,
            )
        assertNotNull(validAmexNoPostal)
        assertNull(validAmexNoPostal.postalCode)

        assertNull(
            StripeCardValidation.validate(
                numberRaw = "3782 822463 10005",
                expiryRaw = "06/26",
                cvcRaw = "123",
                nowYear = NOW_YEAR,
                nowMonth = NOW_MONTH,
            ),
        )
        assertNull(
            StripeCardValidation.validate(
                numberRaw = "4242424242424242",
                expiryRaw = "05/26",
                cvcRaw = "123",
                nowYear = NOW_YEAR,
                nowMonth = NOW_MONTH,
            ),
        )
    }

    @Test
    fun cardInputToStringRedactsAllSensitiveFields() {
        val withPostal = StripeCardInput("4242424242424242", 12, 2028, "789", "94107")
        val rendered = withPostal.toString()
        assertFalse(rendered.contains("4242"))
        assertFalse(rendered.contains("789"))
        assertFalse(rendered.contains("94107"))
        assertTrue(rendered.contains("number=[REDACTED]"))
        assertTrue(rendered.contains("cvc=[REDACTED]"))
        assertTrue(rendered.contains("postalCode=[REDACTED]"))

        val withoutPostal = StripeCardInput("4242424242424242", 12, 2028, "789", null)
        assertTrue(withoutPostal.toString().contains("postalCode=null"))
    }

    @Test
    fun redactCardDigitsMasksLongDigitRunsAndPreservesShortNumbers() {
        assertEquals(
            "Card [REDACTED] was declined.",
            StripeCardValidation.redactCardDigits("Card 4242 4242 4242 4242 was declined."),
        )
        assertEquals(
            "Invalid number [REDACTED] and [REDACTED]",
            StripeCardValidation.redactCardDigits("Invalid number 4242-4242-4242-4242 and 378282246310005"),
        )
        assertEquals(
            "Error code 40212345678 on port 443",
            StripeCardValidation.redactCardDigits("Error code 40212345678 on port 443"),
        )
    }
}
