package com.vayunmathur.wallet.domain

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BcbpParserTest {
    private val refDate = LocalDate.of(2026, 8, 12)

    @Test
    fun `parses single leg BCBP M1 mandatory fields`() {
        val raw = "M1SMITH/JANE MS       EABC123 SFOJFKUA 0402 225Y014A0025 100"
        assertTrue(BcbpParser.looksLikeBcbp(raw))
        val parsed = assertNotNull(BcbpParser.parse(raw, refDate))
        assertEquals(raw, parsed.raw)
        assertEquals("Jane Smith", parsed.passengerDisplayName)
        assertTrue(parsed.electronicTicket)
        assertEquals(1, parsed.legs.size)
        val leg = parsed.primaryLeg
        assertEquals("ABC123", leg.pnr)
        assertEquals("SFO", leg.originIata)
        assertEquals("JFK", leg.destinationIata)
        assertEquals("UA", leg.operatingCarrier)
        assertEquals("402", leg.flightNumber)
        assertEquals("UA 402", leg.fullFlightCode)
        assertEquals(225, leg.julianDay)
        assertEquals(LocalDate.of(2026, 8, 13), leg.flightDate)
        assertEquals("Economy", leg.cabinClass)
        assertEquals("14A", leg.seatNumber)
        assertEquals("25", leg.checkInSequence)
    }

    @Test
    fun `parses multi leg BCBP M2 with distinct seats and cabins`() {
        val leg1 = "M2DOE/JOHN            EXYZ789 SFOORDUA 0120 225C003D0011 100"
        val leg2 = "XYZ789 ORDJFKUA 0888 225F001A0004 100"
        val raw = leg1 + leg2
        val parsed = assertNotNull(BcbpParser.parse(raw, refDate))
        assertEquals("John Doe", parsed.passengerDisplayName)
        assertEquals(2, parsed.legs.size)
        assertEquals("SFO", parsed.legs[0].originIata)
        assertEquals("ORD", parsed.legs[0].destinationIata)
        assertEquals("Business", parsed.legs[0].cabinClass)
        assertEquals("3D", parsed.legs[0].seatNumber)
        assertEquals("ORD", parsed.legs[1].originIata)
        assertEquals("JFK", parsed.legs[1].destinationIata)
        assertEquals("First", parsed.legs[1].cabinClass)
        assertEquals("1A", parsed.legs[1].seatNumber)
    }

    @Test
    fun `parses conditional unique issue date and repeated frequent flyer fields`() {
        // Unique conditional (length 0x0B = 11): desc '0', checkin 'W', issue 'W', YDDD '6355' (2026 day 355), doc 'B', issuer 'UA '
        val uniqueBlock = ">60B0WW6355BUA "
        // Repeated conditional (length 0x2A = 42):
        // 0..2 airlineNum "016", 3..12 serial "1234567890", 13 selectee "0", 14 docVer "1",
        // 15..17 marketing "UA ", 18..20 ffAirline "UA ", 21..36 ffNum "FF99887766      ",
        // 37 idAd " ", 38..40 baggage "2PC", 41 fastTrack "Y"
        val repFields = "016123456789001UA UA FF99887766       2PCY"
        val repBlock = "2A$repFields"
        val varBlock = uniqueBlock + repBlock
        val varHex = "%02X".format(java.util.Locale.US, varBlock.length)
        // Flight day 005 (Jan 5) issued on Dec 21 (day 355) of 2026 -> resolves to Jan 5, 2027!
        val raw = "M1VAYUN/TEST          EPNR999 DXBSFOEK 0225 005W022K0108 1$varHex$varBlock"
        val decRef = LocalDate.of(2026, 12, 22)
        val parsed = assertNotNull(BcbpParser.parse(raw, decRef))
        val leg = parsed.primaryLeg
        assertEquals(LocalDate.of(2027, 1, 5), leg.flightDate)
        assertEquals("Premium Economy", leg.cabinClass)
        assertEquals("016-1234567890", leg.eTicketNumber)
        assertEquals("UA", leg.marketingCarrier)
        assertEquals("UA", leg.frequentFlyerAirline)
        assertEquals("FF99887766", leg.frequentFlyerNumber)
        assertEquals("2PC", leg.baggageAllowance)
        assertTrue(leg.fastTrack)
    }

    @Test
    fun `resolves year boundary Julian dates without conditional issue date`() {
        val lateDec = LocalDate.of(2026, 12, 27)
        assertEquals(LocalDate.of(2027, 1, 5), BcbpParser.resolveJulianFlightDate(5, lateDec))

        val earlyJan = LocalDate.of(2027, 1, 3)
        assertEquals(LocalDate.of(2026, 12, 26), BcbpParser.resolveJulianFlightDate(360, earlyJan))

        // Day 366 only valid on leap year (2028)
        assertEquals(LocalDate.of(2028, 12, 31), BcbpParser.resolveJulianFlightDate(366, LocalDate.of(2028, 12, 30)))
        assertNull(BcbpParser.resolveJulianFlightDate(0, refDate))
        assertNull(BcbpParser.resolveJulianFlightDate(367, refDate))
    }

    @Test
    fun `rejects malformed BCBP strings cleanly`() {
        assertFalse(BcbpParser.looksLikeBcbp("4006381333931"))
        assertNull(BcbpParser.parse("4006381333931", refDate))
        assertNull(BcbpParser.parse("M0SMITH/JANE          EABC123 SFOJFKUA 0402 225Y014A0025 100", refDate))
        assertNull(BcbpParser.parse("X1SMITH/JANE          EABC123 SFOJFKUA 0402 225Y014A0025 100", refDate))
        assertNull(BcbpParser.parse("M1                    EABC123 SFOJFKUA 0402 225Y014A0025 100", refDate))
        assertNull(BcbpParser.parse("M1SMITH/JANE          EABC123 123JFKUA 0402 225Y014A0025 100", refDate))
    }

    @Test
    fun `aviation catalog parses TSVs and computes route distance and UTC offset`() {
        val airportsTsv =
            """
            iata	name	city	countryCode	lat	lon
            SFO	San Francisco International Airport	San Francisco	US	37.619	-122.375
            JFK	John F. Kennedy International Airport	New York	US	40.640	-73.779
            DXB	Dubai International Airport	Dubai	AE	25.253	55.365
            """.trimIndent()
        val airlinesTsv = "iata\tname\nUA\tUnited Airlines\nEK\tEmirates"
        val aircraftTsv = "iata\tname\n77W\tBoeing 777-300ER"
        val catalog =
            AviationCatalog(
                airports = AviationCatalog.parseAirportsTsv(airportsTsv),
                airlines = AviationCatalog.parseAirlinesTsv(airlinesTsv),
                aircraft = AviationCatalog.parseAircraftTsv(aircraftTsv),
            )
        val sfo = assertNotNull(catalog.airport("sfo"))
        assertEquals("San Francisco, US", sfo.cityCountry())
        assertEquals("UTC-8", sfo.approxUtcOffset())
        assertEquals("UTC+4", assertNotNull(catalog.airport("DXB")).approxUtcOffset())
        assertEquals("United Airlines", catalog.airline("UA")?.name)
        assertEquals("Boeing 777-300ER", catalog.aircraft("77W")?.name)
        val miles = assertNotNull(catalog.distanceMiles("SFO", "JFK"))
        assertTrue(miles in 2550..2620, "expected SFO-JFK ~2586 mi, got $miles")
    }
}
