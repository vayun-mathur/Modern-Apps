package com.vayunmathur.wallet.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AamvaParserTest {
    @Test
    fun `parses ANSI AAMVA v08 PDF417 US driver license payload`() {
        val raw =
            "@\n\u001E\rANSI 636014080002DL00410288ZC03290015DL" +
                "DAQD1234567\n" +
                "DCSSMITH\n" +
                "DACJANE\n" +
                "DADMARIE\n" +
                "DBB05141990\n" +
                "DBA05142030\n" +
                "DBD05142022\n" +
                "DBC2\n" +
                "DAG123 MARKET ST\n" +
                "DAISAN FRANCISCO\n" +
                "DAJCA\n" +
                "DAK941050000\n" +
                "DCGUSA\n" +
                "DCAC\n" +
                "DCBCORR LENSES\n" +
                "DCDNONE\n"

        assertTrue(AamvaParser.looksLikeAamva(raw))
        val parsed = assertNotNull(AamvaParser.parse(raw))
        assertEquals(8, parsed.aamvaVersion)
        assertEquals("D1234567", parsed.licenseNumber)
        assertEquals("Jane Marie Smith", parsed.fullName)
        assertEquals("1990-05-14", parsed.dateOfBirth)
        assertEquals("2030-05-14", parsed.expiryDate)
        assertEquals("2022-05-14", parsed.issueDate)
        assertEquals(PersonSex.F, parsed.sex)
        assertEquals("123 MARKET ST, SAN FRANCISCO, CA 94105", parsed.address)
        assertEquals("CA", parsed.regionOrState)
        assertEquals("US", parsed.issuingCountryCode)
        assertEquals(DriversLicenseClass.CLASS_C, parsed.licenseClass)
        assertEquals("CORR LENSES", parsed.restrictions)
        assertEquals("", parsed.endorsements)

        val typed = parsed.toDriversLicenseFields()
        assertEquals("D1234567", typed.licenseNumber)
        assertEquals("Jane Marie Smith", typed.fullName)
        assertEquals(DriversLicenseClass.CLASS_C, typed.licenseClass)
    }

    @Test
    fun `parses ANSI AAMVA v09 Canadian PDF417 payload with YYYYMMDD dates and X sex`() {
        val raw =
            "@\n\u001E\rANSI 636012090001DL00310200DL" +
                "DAQON99887766\n" +
                "DCSTREMBLAY\n" +
                "DACALEX\n" +
                "DADNONE\n" +
                "DBB19881123\n" +
                "DBA20291123\n" +
                "DBD20241123\n" +
                "DBC9\n" +
                "DAG45 KING ST W\n" +
                "DAITORONTO\n" +
                "DAJON\n" +
                "DAKM5H 1A1\n" +
                "DCGCAN\n" +
                "DCAA\n" +
                "DCBNONE\n" +
                "DCDH\n"

        val parsed = assertNotNull(AamvaParser.parse(raw))
        assertEquals(9, parsed.aamvaVersion)
        assertEquals("ON99887766", parsed.licenseNumber)
        assertEquals("Alex Tremblay", parsed.fullName)
        assertEquals("1988-11-23", parsed.dateOfBirth)
        assertEquals("2029-11-23", parsed.expiryDate)
        assertEquals("2024-11-23", parsed.issueDate)
        assertEquals(PersonSex.X, parsed.sex)
        assertEquals("ON", parsed.regionOrState)
        assertEquals("CA", parsed.issuingCountryCode)
        assertEquals(DriversLicenseClass.CLASS_A, parsed.licenseClass)
        assertEquals("H", parsed.endorsements)
        assertEquals("", parsed.restrictions)
    }

    @Test
    fun `parses ANSI AAMVA v10 PDF417 payload with male sex and motorcycle class`() {
        val raw =
            "@\n\u001E\rANSI 636001100001DL00310210DL" +
                "DAQTX776655\n" +
                "DCSPATEL\n" +
                "DACARJUN\n" +
                "DBB08191995\n" +
                "DBA08192031\n" +
                "DBD08192025\n" +
                "DBC1\n" +
                "DAG500 CONGRESS AVE\n" +
                "DAIAUSTIN\n" +
                "DAJTX\n" +
                "DAK78701\n" +
                "DCGUSA\n" +
                "DCAM\n" +
                "DCBA\n" +
                "DCDM\n"

        val parsed = assertNotNull(AamvaParser.parse(raw))
        assertEquals(10, parsed.aamvaVersion)
        assertEquals("TX776655", parsed.licenseNumber)
        assertEquals("Arjun Patel", parsed.fullName)
        assertEquals("1995-08-19", parsed.dateOfBirth)
        assertEquals(PersonSex.M, parsed.sex)
        assertEquals(DriversLicenseClass.A_MOTORCYCLE, parsed.licenseClass)
        assertEquals("M", parsed.endorsements)
        assertEquals("A", parsed.restrictions)
    }

    @Test
    fun `rejects non-AAMVA barcodes cleanly`() {
        val bcbp = "M1SMITH/JANE          EABC123 SFOJFKUA 0402 225Y014A0025 100"
        assertFalse(AamvaParser.looksLikeAamva(bcbp))
        assertNull(AamvaParser.parse(bcbp))
        assertNull(AamvaParser.parse("https://example.invalid/pass/123"))
        assertNull(AamvaParser.parse("4006381333931"))
        assertNull(AamvaParser.parse(""))
        assertNull(AamvaParser.parse("@\nANSI 636014080001"))
    }
}
