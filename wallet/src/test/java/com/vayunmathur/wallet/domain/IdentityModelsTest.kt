package com.vayunmathur.wallet.domain

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IdentityModelsTest {
    @Test
    fun `round-trips typed JSON for all 9 IdentityDocumentTypes`() {
        val samples = travelSamples() + govSamples() + allNineInsuranceAndOrgSamples()
        assertEquals(IdentityDocumentType.entries.size, samples.size)
        samples.forEach { sample ->
            val encoded = IdentityCodec.encode(sample)
            val decoded = assertNotNull(IdentityCodec.decode(encoded), "decode failed for ${sample.documentType}")
            assertEquals(sample, decoded)
        }
        assertNull(IdentityCodec.decode("{corrupt"))
        assertNull(IdentityCodec.decode(""))
    }

    private fun travelSamples(): List<IdentityFields> =
        listOf(
            IdentityFields.Passport(
                fullName = "Ada Lovelace",
                issuingCountryCode = "GB",
                nationalityCode = "GB",
                passportNumber = "533401299",
                dateOfBirth = "1990-12-10",
                sex = PersonSex.F,
                issueDate = "2020-01-15",
                expiryDate = "2030-01-15",
                placeOfBirth = "London",
                issuingAuthority = "HMPO",
                mrzLine1 = "P<GBRLOVELACE<<ADA<<<<<<<<<<<<<<<<<<<<<<<<<<",
                mrzLine2 = "5334012991GBR9012103F3001157<<<<<<<<<<<<<<04",
            ),
            IdentityFields.VisaResidence(
                kind = VisaResidenceKind.RESIDENCE_PERMIT,
                fullName = "Kenji Sato",
                issuingCountryCode = "JP",
                documentNumber = "AB12345678CD",
                entries = VisaEntries.MULTIPLE,
                validFrom = "2025-04-01",
                expiryDate = "2028-04-01",
            ),
            IdentityFields.TrustedTraveler(
                program = TrustedTravelerProgram.ABTC_APEC,
                fullName = "Mei Lin",
                travelerNumber = "APEC-99881122",
                issuingCountryCode = "SG",
                expiryDate = "2029-09-30",
            ),
        )

    private fun govSamples(): List<IdentityFields> =
        listOf(
            IdentityFields.DriversLicense(
                fullName = "Lukas Weber",
                issuingCountryCode = "DE",
                regionOrState = "Bavaria",
                licenseNumber = "B072RRE2I55",
                dateOfBirth = "1988-03-20",
                sex = PersonSex.M,
                address = "Maximilianstr. 10, Munich",
                licenseClass = DriversLicenseClass.B_CAR,
                endorsements = "BE",
                restrictions = "01.01",
                issueDate = "2021-06-01",
                expiryDate = "2036-06-01",
            ),
            IdentityFields.NationalId(
                fullName = "Amira Al Mansoori",
                issuingCountryCode = "AE",
                idNumber = "784-1992-1234567-1",
                dateOfBirth = "1992-07-04",
                sex = PersonSex.F,
                issueDate = "2023-02-01",
                expiryDate = "2028-02-01",
                issuingAuthority = "ICP",
                mrzLine1 = "ILARE1234567890<<<<<<<<<<<<<<<",
                mrzLine2 = "9207043F2802016ARE<<<<<<<<<<<2",
                mrzLine3 = "AL<MANSOORI<<AMIRA<<<<<<<<<<<<",
            ),
            IdentityFields.TaxSocialId(
                countryCode = "IN",
                kind = TaxSocialIdKind.PAN,
                fullName = "Priya Sharma",
                idNumber = "ABCDE1234F",
            ),
        )

    private fun allNineInsuranceAndOrgSamples(): List<IdentityFields> =
        listOf(
            IdentityFields.HealthInsurance(
                coverageKind = HealthCoverageKind.EHIC_GHIC,
                insurerName = "Techniker Krankenkasse",
                planName = "Standard",
                policyholderName = "Lukas Weber",
                memberId = "DE-80276883110000123456",
                groupNumber = "GRP-901",
                supportPhone = "+49 40 4606625300",
                effectiveDate = "2024-01-01",
                expiryDate = "2029-12-31",
            ),
            IdentityFields.VehicleInsuranceReg(
                kind = VehicleDocKind.AUTO_INSURANCE,
                insurerOrAgency = "Allianz",
                policyOrRegNumber = "POL-9944221",
                vinOrChassis = "WBA3A5C55DF358881",
                licensePlate = "M-LW 2026",
                vehicleYear = "2024",
                vehicleMakeModel = "BMW i4",
                effectiveDate = "2026-01-01",
                expiryDate = "2027-01-01",
            ),
            IdentityFields.OrgId(
                kind = OrgIdKind.STUDENT_ID,
                organizationName = "ETH Zurich",
                fullName = "Sofia Rossi",
                idNumber = "21-944-102",
                departmentOrRole = "Computer Science",
                issueDate = "2025-09-15",
                expiryDate = "2027-09-15",
                barcodeFormat = WalletBarcodeFormat.CODE_128.storageCode,
                barcodeValue = "ETH21944102",
            ),
        )

    @Test
    fun `computes passport 6-month travel-validity warning accurately`() {
        val today = LocalDate.of(2026, 8, 12)
        // Already expired -> expired, not "expires within 6 months" warning
        assertTrue(IdentityRules.isExpiredOnDate("2026-08-11", today))
        assertFalse(IdentityRules.isPassportExpiringWithinSixMonths("2026-08-11", today))
        // Expires today -> within 6 months
        assertFalse(IdentityRules.isExpiredOnDate("2026-08-12", today))
        assertTrue(IdentityRules.isPassportExpiringWithinSixMonths("2026-08-12", today))
        // Expires in 5 months -> warning
        assertTrue(IdentityRules.isPassportExpiringWithinSixMonths("2027-01-10", today))
        // Exact 6-month boundary -> warning
        assertTrue(IdentityRules.isPassportExpiringWithinSixMonths("2027-02-12", today))
        // 6 months + 1 day -> safe
        assertFalse(IdentityRules.isPassportExpiringWithinSixMonths("2027-02-13", today))
        // Blank or invalid -> safe
        assertFalse(IdentityRules.isPassportExpiringWithinSixMonths("", today))
    }

    @Test
    fun `validates 17-char ISO VIN while allowing non-ISO regional chassis numbers`() {
        assertEquals(VinValidation.EMPTY, IdentityRules.validateVin(""))
        assertEquals(VinValidation.VALID_ISO_17, IdentityRules.validateVin("WBA3A5C55DF358881"))
        assertEquals(VinValidation.VALID_ISO_17, IdentityRules.validateVin("1hgcm82633a004352"))
        // Illegal characters I, O, Q in a 17-char string
        assertEquals(VinValidation.INVALID_ISO_17_CHARS, IdentityRules.validateVin("1HGCM82633I004352"))
        assertEquals(VinValidation.INVALID_ISO_17_CHARS, IdentityRules.validateVin("1HGCM82633O004352"))
        assertEquals(VinValidation.INVALID_ISO_17_CHARS, IdentityRules.validateVin("1HGCM82633Q004352"))
        // Non-17-char Japanese / regional chassis numbers are allowed without hard-blocking
        assertEquals(VinValidation.NON_STANDARD_CHASSIS, IdentityRules.validateVin("JZX100-0012345"))

        assertTrue(IdentityRules.isValidVehicleYear(""))
        assertTrue(IdentityRules.isValidVehicleYear("2024"))
        assertFalse(IdentityRules.isValidVehicleYear("24"))
        assertFalse(IdentityRules.isValidVehicleYear("1800"))
    }

    @Test
    fun `masks sensitive numbers internationally and searches ISO countries and currencies`() {
        assertEquals("", IdentityRules.maskSensitiveNumber(""))
        assertEquals("••••", IdentityRules.maskSensitiveNumber("1234"))
        assertEquals("•••", IdentityRules.maskSensitiveNumber("987"))
        assertEquals("••••6789", IdentityRules.maskSensitiveNumber("123456789"))
        assertEquals("••••234F", IdentityRules.maskSensitiveNumber("ABCDE1234F"))
        assertEquals("••••5671", IdentityRules.maskSensitiveNumber("784 1992 1234 5671"))

        assertEquals("United Arab Emirates (AE)", IsoCountries.displayName("ae"))
        val aeSearch = IsoCountries.search("ae")
        assertEquals("AE", aeSearch.first().code)
        assertTrue(IsoCountries.search("japan").any { it.code == "JP" })
        assertTrue(IsoCountries.search("germany").any { it.code == "DE" })
        assertTrue(IsoCountries.search("zzz-no-match").isEmpty())

        assertTrue(IsoCurrencies.isValidNumericAmount(""))
        assertTrue(IsoCurrencies.isValidNumericAmount("45"))
        assertTrue(IsoCurrencies.isValidNumericAmount("45.50"))
        assertFalse(IsoCurrencies.isValidNumericAmount("45.555"))
        assertFalse(IsoCurrencies.isValidNumericAmount("abc"))
        assertEquals("EUR 25.00", IsoCurrencies.formatBalance("eur", "25.00"))
    }
}
