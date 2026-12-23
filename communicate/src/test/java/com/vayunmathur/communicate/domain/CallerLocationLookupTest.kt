package com.vayunmathur.communicate.domain

import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class CallerLocationLookupTest {

    private fun lookupEn(number: String?, defaultRegion: String? = "US"): CallerDetails? =
        CallerLocationLookup.lookup(number, defaultRegion, Locale.US)

    @Test
    fun `e164 us city and state area codes resolve accurately`() {
        val sf = assertNotNull(lookupEn("+14155550100"))
        assertEquals("US", sf.countryIso)
        assertEquals("United States", sf.countryName)
        assertEquals("San Francisco, CA", sf.region)
        assertEquals("San Francisco, CA · United States", sf.formatSummary())

        val nyc = assertNotNull(lookupEn("+12125550199"))
        assertEquals("US", nyc.countryIso)
        assertEquals("New York, NY", nyc.region)
        assertEquals("New York, NY · United States", nyc.formatSummary())

        val seattle = assertNotNull(lookupEn("+12065550142"))
        assertEquals("Seattle, WA · United States", seattle.formatSummary())
    }

    @Test
    fun `national nanp numbers resolve with default region`() {
        val tenDigit = assertNotNull(lookupEn("415-555-0199", defaultRegion = "US"))
        assertEquals("US", tenDigit.countryIso)
        assertEquals("San Francisco, CA", tenDigit.region)
        assertEquals("San Francisco, CA · United States", tenDigit.formatSummary())

        val elevenDigit = assertNotNull(lookupEn("14155550199", defaultRegion = "US"))
        assertEquals("San Francisco, CA · United States", elevenDigit.formatSummary())

        val torontoFromUs = assertNotNull(lookupEn("(416) 555-0123", defaultRegion = "US"))
        assertEquals("CA", torontoFromUs.countryIso)
        assertEquals("Canada", torontoFromUs.countryName)
        assertEquals("Toronto, ON", torontoFromUs.region)
        assertEquals("Toronto, ON · Canada", torontoFromUs.formatSummary())
    }

    @Test
    fun `canadian and caribbean nanp area codes resolve to their own countries`() {
        val vancouver = assertNotNull(lookupEn("+16045550100"))
        assertEquals("CA", vancouver.countryIso)
        assertEquals("Vancouver, BC · Canada", vancouver.formatSummary())

        val dominican = assertNotNull(lookupEn("+18095550100"))
        assertEquals("DO", dominican.countryIso)
        assertEquals("Dominican Republic", dominican.countryName)
        assertNull(dominican.region)
        assertEquals("Dominican Republic", dominican.formatSummary())

        val jamaica = assertNotNull(lookupEn("+18765550100"))
        assertEquals("JM", jamaica.countryIso)
        assertEquals("Jamaica", jamaica.countryName)
        assertEquals(CallerNumberType.Mobile, jamaica.numberType)
        assertEquals("Mobile · Jamaica", jamaica.formatSummary())

        val puertoRico = assertNotNull(lookupEn("+17875550100"))
        assertEquals("PR", puertoRico.countryIso)
        assertEquals("Puerto Rico", puertoRico.formatSummary())
    }

    @Test
    fun `nanp toll free premium rate and voip are detected`() {
        for (npa in listOf("800", "833", "844", "855", "866", "877", "888")) {
            val details = assertNotNull(lookupEn("+1${npa}5550199"))
            assertEquals(CallerNumberType.TollFree, details.numberType)
            assertEquals("Toll-free · United States", details.formatSummary())
        }

        val premium = assertNotNull(lookupEn("+19005550199"))
        assertEquals(CallerNumberType.PremiumRate, premium.numberType)
        assertEquals("Premium rate · United States", premium.formatSummary())

        val voip = assertNotNull(lookupEn("+15005550199"))
        assertEquals(CallerNumberType.Voip, voip.numberType)
        assertEquals("VoIP · United States", voip.formatSummary())
    }

    @Test
    fun `uk city mobile toll free voip and premium prefixes resolve`() {
        val london = assertNotNull(lookupEn("+442079460958"))
        assertEquals("GB", london.countryIso)
        assertEquals("London", london.region)
        assertEquals("London · United Kingdom", london.formatSummary())

        val manchester = assertNotNull(lookupEn("+441614960123"))
        assertEquals("Manchester · United Kingdom", manchester.formatSummary())

        val mobile = assertNotNull(lookupEn("+447700900123"))
        assertEquals(CallerNumberType.Mobile, mobile.numberType)
        assertEquals("Mobile · United Kingdom", mobile.formatSummary())

        val tollFree = assertNotNull(lookupEn("+448001111234"))
        assertEquals(CallerNumberType.TollFree, tollFree.numberType)
        assertEquals("Toll-free · United Kingdom", tollFree.formatSummary())

        val voip = assertNotNull(lookupEn("+445612345678"))
        assertEquals(CallerNumberType.Voip, voip.numberType)
        assertEquals("VoIP · United Kingdom", voip.formatSummary())

        val premium = assertNotNull(lookupEn("+449012345678"))
        assertEquals(CallerNumberType.PremiumRate, premium.numberType)
        assertEquals("Premium rate · United Kingdom", premium.formatSummary())

        val nationalLondon = assertNotNull(lookupEn("020 7946 0958", defaultRegion = "GB"))
        assertEquals("London · United Kingdom", nationalLondon.formatSummary())
    }

    @Test
    fun `uae and india city and mobile prefixes resolve without overlap mistakes`() {
        val dubai = assertNotNull(lookupEn("+97145550100"))
        assertEquals("AE", dubai.countryIso)
        assertEquals("Dubai", dubai.region)
        assertEquals("Dubai · United Arab Emirates", dubai.formatSummary())

        val abuDhabi = assertNotNull(lookupEn("+97125550100"))
        assertEquals("Abu Dhabi · United Arab Emirates", abuDhabi.formatSummary())

        val uaeMobile = assertNotNull(lookupEn("+971501234567"))
        assertEquals(CallerNumberType.Mobile, uaeMobile.numberType)
        assertEquals("Mobile · United Arab Emirates", uaeMobile.formatSummary())

        val uaeTollFree = assertNotNull(lookupEn("+9718001234"))
        assertEquals(CallerNumberType.TollFree, uaeTollFree.numberType)
        assertEquals("Toll-free · United Arab Emirates", uaeTollFree.formatSummary())

        val mumbai = assertNotNull(lookupEn("+912222001234"))
        assertEquals("IN", mumbai.countryIso)
        assertEquals("Mumbai", mumbai.region)
        assertEquals("Mumbai · India", mumbai.formatSummary())

        val delhi = assertNotNull(lookupEn("+911123456789"))
        assertEquals("Delhi · India", delhi.formatSummary())

        val bengaluru = assertNotNull(lookupEn("+918022221234"))
        assertEquals("Bengaluru · India", bengaluru.formatSummary())

        val indiaMobile = assertNotNull(lookupEn("+919820012345"))
        assertEquals(CallerNumberType.Mobile, indiaMobile.numberType)
        assertNull(indiaMobile.region)
        assertEquals("Mobile · India", indiaMobile.formatSummary())

        // Indian mobile starting with 80 must stay Mobile, not Bengaluru landline.
        val indiaMobile80 = assertNotNull(lookupEn("+918010012345"))
        assertEquals(CallerNumberType.Mobile, indiaMobile80.numberType)
        assertNull(indiaMobile80.region)
        assertEquals("Mobile · India", indiaMobile80.formatSummary())
    }

    @Test
    fun `eu asia and americas international prefixes resolve including italy leading zero`() {
        assertEquals("Berlin · Germany", lookupEn("+49301234567")?.formatSummary())
        assertEquals("Mobile · Germany", lookupEn("+4915123456789")?.formatSummary())
        assertEquals("Paris / Île-de-France · France", lookupEn("+33142685300")?.formatSummary())
        assertEquals("Mobile · France", lookupEn("+33612345678")?.formatSummary())
        assertEquals("Sydney / NSW · Australia", lookupEn("+61291234567")?.formatSummary())
        assertEquals("Mobile · Australia", lookupEn("+61412345678")?.formatSummary())
        assertEquals("Tokyo · Japan", lookupEn("+81312345678")?.formatSummary())
        assertEquals("Shanghai · China", lookupEn("+862112345678")?.formatSummary())
        assertEquals("Landline · Singapore", lookupEn("+6561234567")?.formatSummary())
        assertEquals("Dublin · Ireland", lookupEn("+35312345678")?.formatSummary())
        assertEquals("Amsterdam · Netherlands", lookupEn("+31201234567")?.formatSummary())
        assertEquals("Madrid · Spain", lookupEn("+34911234567")?.formatSummary())
        assertEquals("Rome · Italy", lookupEn("+390612345678")?.formatSummary())
        assertEquals("Milan · Italy", lookupEn("+390212345678")?.formatSummary())
        assertEquals("Mobile · São Paulo · Brazil", lookupEn("+5511987654321")?.formatSummary())
        assertEquals("Mexico City · Mexico", lookupEn("+525512345678")?.formatSummary())
    }

    @Test
    fun `idd prefixes whatsapp jids and tel uris are parsed`() {
        assertEquals("London · United Kingdom", lookupEn("00442079460958", defaultRegion = "US")?.formatSummary())
        assertEquals("London · United Kingdom", lookupEn("011442079460958", defaultRegion = "US")?.formatSummary())
        assertEquals("San Francisco, CA · United States", lookupEn("tel:+14155550100")?.formatSummary())
        assertEquals(
            "San Francisco, CA · United States",
            lookupEn("14155550100@s.whatsapp.net", defaultRegion = "GB")?.formatSummary(),
        )
    }

    @Test
    fun `short codes private anonymous and non dialable ids are handled cleanly`() {
        val shortCode = assertNotNull(lookupEn("22334", defaultRegion = "US"))
        assertEquals(CallerNumberType.ShortCode, shortCode.numberType)
        assertEquals("Short code", shortCode.formatSummary())

        val emergency = assertNotNull(lookupEn("911", defaultRegion = "US"))
        assertEquals(CallerNumberType.ShortCode, emergency.numberType)
        assertEquals("Short code", emergency.formatSummary())

        assertNull(lookupEn(null))
        assertNull(lookupEn(""))
        assertNull(lookupEn("   "))
        assertNull(lookupEn("Unknown"))
        assertNull(lookupEn("Private number"))
        assertNull(lookupEn("Anonymous"))
        assertNull(lookupEn("*67"))
        assertNull(lookupEn("#31#"))
        assertNull(lookupEn("550e8400-e29b-41d4-a716-446655440000"))
        assertNull(lookupEn("1234567890@lid"))
        assertNull(lookupEn("alice@example.com"))
    }

    @Test
    fun `unsavedCallNumberOrNull distinguishes saved contact names from unsaved numbers`() {
        assertNull(unsavedCallNumberOrNull("+14155550100", "Pat Lee"))
        assertNull(unsavedCallNumberOrNull("", "Aisha Rahman"))
        assertNull(unsavedCallNumberOrNull("14155550100@s.whatsapp.net", "Alice"))
        assertNull(unsavedCallNumberOrNull("550e8400-e29b-41d4-a716-446655440000", "550e8400-e29b-41d4-a716-446655440000"))
        assertNull(unsavedCallNumberOrNull("1234567890@lid", "1234567890@lid"))

        assertEquals("+14155550100", unsavedCallNumberOrNull("+14155550100", "+14155550100"))
        assertEquals("+14155550100", unsavedCallNumberOrNull("+14155550100", ""))
        assertEquals("+14155550100", unsavedCallNumberOrNull("", "+14155550100"))
        assertEquals("+14155550100", unsavedCallNumberOrNull("14155550100@s.whatsapp.net", "+1 (415) 555-0100"))
    }
}
