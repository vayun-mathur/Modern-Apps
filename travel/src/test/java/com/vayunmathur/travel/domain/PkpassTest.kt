package com.vayunmathur.travel.domain

import com.vayunmathur.travel.data.BookedTrip
import com.vayunmathur.travel.data.TRIP_TYPE_FLIGHT
import com.vayunmathur.travel.data.TRIP_TYPE_STAY
import com.vayunmathur.travel.network.OrderDetailDto
import com.vayunmathur.travel.network.SegmentDto
import com.vayunmathur.travel.network.SliceDto
import com.vayunmathur.travel.network.StayBookingHotelDto
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Covers [Pkpass]: pass.json content, manifest hashes, flight vs stay, omitted blanks. */
class PkpassTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun flightTrip() =
        BookedTrip(
            orderId = "ord1",
            bookingReference = "ABC123",
            route = "LHR → JFK",
            departDate = "2026-03-01",
            amount = "450",
            currency = "USD",
            passengersJson = """[{"givenName":"Ada","familyName":"Lovelace"}]""",
            status = "confirmed",
            type = TRIP_TYPE_FLIGHT,
            tripId = "trip1",
            createdAt = 0,
        )

    private fun flightOrder() =
        OrderDetailDto(
            orderId = "ord1",
            bookingReference = "ABC123",
            status = "confirmed",
            kind = "flight",
            passengerNames = listOf("Ada Lovelace"),
            ticketNumbers = listOf("1251234567890"),
            slices =
                listOf(
                    SliceDto(
                        origin = "LHR",
                        destination = "JFK",
                        departureAt = "2026-03-01T08:30:00Z",
                        arrivalAt = "2026-03-01T11:45:00Z",
                        segments =
                            listOf(
                                SegmentDto(
                                    carrier = "British Airways",
                                    carrierIata = "BA",
                                    flightNumber = "117",
                                    origin = "LHR",
                                    destination = "JFK",
                                    departureAt = "2026-03-01T08:30:00Z",
                                    arrivalAt = "2026-03-01T11:45:00Z",
                                ),
                            ),
                    ),
                ),
        )

    private fun stayTrip() =
        BookedTrip(
            orderId = "ord2",
            bookingReference = "STAY42",
            route = "Hotel Example",
            departDate = "2026-04-10",
            amount = "300",
            currency = "USD",
            passengersJson = """[{"givenName":"Grace","familyName":"Hopper"}]""",
            status = "confirmed",
            type = TRIP_TYPE_STAY,
            tripId = "trip2",
            createdAt = 0,
        )

    private fun stayOrder() =
        OrderDetailDto(
            orderId = "ord2",
            bookingReference = "STAY42",
            status = "confirmed",
            kind = "hotel",
            passengerNames = listOf("Grace Hopper"),
            hotel =
                StayBookingHotelDto(
                    name = "Hotel Example",
                    address = "1 Main St",
                    checkIn = "2026-04-10",
                    checkOut = "2026-04-12",
                    roomName = "Double",
                    boardName = "Breakfast",
                ),
        )

    private fun parse(
        trip: BookedTrip,
        order: OrderDetailDto? = null,
    ) = json.parseToJsonElement(Pkpass.passJson(trip, order)).jsonObject

    private fun fields(
        pass: kotlinx.serialization.json.JsonObject,
        kind: String,
        group: String,
    ) = pass[kind]!!
        .jsonObject[group]!!
        .jsonArray
        .map {
            it.jsonObject["key"]!!.jsonPrimitive.content to it.jsonObject["value"]!!.jsonPrimitive.content
        }.toMap()

    @Test fun flightPassShape() {
        val pass = parse(flightTrip(), flightOrder())
        assertEquals("pass.org.maproj.flight", pass["passTypeIdentifier"]!!.jsonPrimitive.content)
        assertEquals("MAPROJ00001", pass["teamIdentifier"]!!.jsonPrimitive.content)
        assertEquals("Modern Apps Travel", pass["organizationName"]!!.jsonPrimitive.content)
        assertEquals("ABC123", pass["serialNumber"]!!.jsonPrimitive.content)
        assertEquals("2026-03-01T08:30:00Z", pass["relevantDate"]!!.jsonPrimitive.content)
        assertEquals("2026-03-01T11:45:00Z", pass["expirationDate"]!!.jsonPrimitive.content)
        val bp = pass["boardingPass"]!!.jsonObject
        assertEquals("PKTransitTypeAir", bp["transitType"]!!.jsonPrimitive.content)
        assertEquals(mapOf("origin" to "LHR", "destination" to "JFK"), fields(pass, "boardingPass", "primaryFields"))
        val secondary = fields(pass, "boardingPass", "secondaryFields")
        assertEquals("Ada Lovelace", secondary["passenger"])
        assertEquals("BA 117", secondary["flight"])
        val auxiliary = fields(pass, "boardingPass", "auxiliaryFields")
        assertEquals("2026-03-01", auxiliary["date"])
        assertEquals("08:30", auxiliary["departure"])
        // No seat/gate exists in the booked-trip/order models: never emitted.
        assertFalse("seat" in auxiliary)
        assertFalse("gate" in auxiliary)
        val back = fields(pass, "boardingPass", "backFields")
        assertEquals("ABC123", back["bookingReference"])
        assertEquals("Confirmed", back["status"])
        assertEquals("LHR → JFK", back["route"])
        assertEquals("1251234567890", back["tickets"])
        val barcode = pass["barcode"]!!.jsonObject
        assertEquals("PKBarcodeFormatQR", barcode["format"]!!.jsonPrimitive.content)
        assertEquals("ABC123", barcode["message"]!!.jsonPrimitive.content)
    }

    @Test fun stayPassUsesGeneric() {
        val pass = parse(stayTrip(), stayOrder())
        assertEquals("pass.org.maproj.stay", pass["passTypeIdentifier"]!!.jsonPrimitive.content)
        assertNull(pass["boardingPass"])
        assertEquals("2026-04-10T00:00:00Z", pass["relevantDate"]!!.jsonPrimitive.content)
        assertEquals("2026-04-12T00:00:00Z", pass["expirationDate"]!!.jsonPrimitive.content)
        assertEquals(mapOf("checkIn" to "2026-04-10"), fields(pass, "generic", "primaryFields"))
        val secondary = fields(pass, "generic", "secondaryFields")
        assertEquals("Hotel Example", secondary["hotel"])
        assertEquals("Grace Hopper", secondary["guest"])
        val auxiliary = fields(pass, "generic", "auxiliaryFields")
        assertEquals("2026-04-12", auxiliary["checkOut"])
        assertEquals("Double", auxiliary["room"])
        assertEquals("Breakfast", auxiliary["board"])
    }

    @Test fun missingOptionalFieldsOmittedWithoutOrder() {
        val pass = parse(flightTrip())
        assertEquals("2026-03-01T00:00:00Z", pass["relevantDate"]!!.jsonPrimitive.content)
        assertNull(pass["expirationDate"]) // arrival unknown without slices
        val secondary = fields(pass, "boardingPass", "secondaryFields")
        assertEquals("Ada Lovelace", secondary["passenger"]) // from passengersJson
        assertFalse("flight" in secondary)
        assertFalse("tickets" in fields(pass, "boardingPass", "backFields"))
        val stay = parse(stayTrip())
        assertNull(stay["expirationDate"]) // check-out unknown without hotel detail
        assertFalse("room" in fields(stay, "generic", "auxiliaryFields"))
    }

    @Test fun eligibilityGate() {
        assertTrue(Pkpass.isEligible(flightTrip()))
        assertFalse(Pkpass.isEligible(flightTrip().copy(bookingReference = "")))
        assertFalse(Pkpass.isEligible(flightTrip().copy(status = "pending_payment")))
        assertFalse(Pkpass.isEligible(flightTrip().copy(status = "cancelled")))
        assertTrue(Pkpass.isEligible(flightTrip().copy(status = "partial")))
    }

    @Test fun manifestHashesRecomputeAndZipIsDeterministic() {
        val bytes = Pkpass.buildPkpass(flightTrip(), flightOrder())
        assertTrue(bytes.contentEquals(Pkpass.buildPkpass(flightTrip(), flightOrder())))
        val entries = mutableMapOf<String, ByteArray>()
        val times = mutableListOf<Long>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                times += entry.time
                entries[entry.name] = zip.readBytes()
            }
        }
        assertEquals(setOf("pass.json", "manifest.json"), entries.keys)
        assertFalse("signature" in entries) // unsigned: MA Wallet marks it Unverified
        assertTrue(times.all { it == Pkpass.ZIP_ENTRY_TIME_MS })
        val manifest = json.parseToJsonElement(entries["manifest.json"]!!.decodeToString()).jsonObject
        val expected =
            MessageDigest
                .getInstance("SHA-1")
                .digest(entries["pass.json"]!!)
                .joinToString("") { "%02x".format(it) }
        assertEquals(expected, manifest["pass.json"]!!.jsonPrimitive.content)
        assertNotNull(entries["pass.json"])
    }
}
