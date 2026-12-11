package com.vayunmathur.travel.domain

import com.vayunmathur.travel.data.BookedTrip
import com.vayunmathur.travel.data.TRIP_STATUS_CONFIRMED
import com.vayunmathur.travel.data.TRIP_STATUS_PARTIAL
import com.vayunmathur.travel.data.TRIP_TYPE_STAY
import com.vayunmathur.travel.network.OrderDetailDto
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Apple Wallet (.pkpass) export for booked trips. Pure (no Android): builds
 * `pass.json` from a stored [BookedTrip] plus the richer [OrderDetailDto] when
 * the caller has fetched one, and packages it as an unsigned .pkpass zip.
 *
 * Data actually present in those models: flights carry route, departure date,
 * passenger names ([BookedTrip.passengersJson] / [OrderDetailDto.passengerNames]),
 * slices/segments (origin, destination, carrier + flight number, departure /
 * arrival instants), ticket numbers and booking reference. Stays carry hotel
 * name/address, check-in / check-out, room and board names. There is no seat
 * or gate anywhere in the booked-trip/order models (seats exist only as a
 * pre-booking seat-map selection), so seat/gate fields are never emitted
 * rather than fabricated. Fields whose data is blank are omitted entirely.
 *
 * The zip deliberately has no `signature` entry and the manifest therefore
 * lists only `pass.json`: without an Apple certificate the pass cannot be
 * signed, and MA Wallet marks such passes Unverified — which is honest.
 */
object Pkpass {
    const val FLIGHT_PASS_TYPE = "pass.org.maproj.flight"
    const val STAY_PASS_TYPE = "pass.org.maproj.stay"
    const val TEAM_IDENTIFIER = "MAPROJ00001"
    const val ORGANIZATION_NAME = "Modern Apps Travel"
    const val PKPASS_MIME = "application/vnd.apple.pkpass"

    /** Fixed zip entry timestamp (1980-01-01, the zip epoch) for determinism. */
    const val ZIP_ENTRY_TIME_MS = 315_532_800_000L

    private const val ISO_DATE_LENGTH = 10

    private val json = Json { prettyPrint = false }

    /** Whether [trip] may be exported: booked (confirmed/partial) with a reference. */
    fun isEligible(trip: BookedTrip): Boolean =
        trip.bookingReference.isNotBlank() &&
            (trip.status == TRIP_STATUS_CONFIRMED || trip.status == TRIP_STATUS_PARTIAL)

    /** Whether [order] may be exported (same gate, from the detail DTO). */
    fun isEligible(order: OrderDetailDto): Boolean =
        order.bookingReference.isNotBlank() &&
            (order.status == TRIP_STATUS_CONFIRMED || order.status == TRIP_STATUS_PARTIAL)

    /** The `pass.json` document for [trip] (enriched by [order] when present). */
    fun passJson(
        trip: BookedTrip,
        order: OrderDetailDto? = null,
    ): String {
        val isStay = trip.type == TRIP_TYPE_STAY || order?.kind == "hotel"
        val reference = trip.bookingReference.ifBlank { order?.bookingReference.orEmpty() }
        val serial = reference.ifBlank { trip.tripId.ifBlank { trip.orderId } }
        val doc = if (isStay) stayPass(trip, order, reference, serial) else flightPass(trip, order, reference, serial)
        return json.encodeToString(JsonObject.serializer(), doc)
    }

    /** A complete unsigned .pkpass (zip of `pass.json` + `manifest.json`). */
    fun buildPkpass(
        trip: BookedTrip,
        order: OrderDetailDto? = null,
    ): ByteArray {
        val passBytes = passJson(trip, order).toByteArray(Charsets.UTF_8)
        val manifestBytes = manifestJson(mapOf("pass.json" to passBytes)).toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putEntry("pass.json", passBytes)
            zip.putEntry("manifest.json", manifestBytes)
        }
        return out.toByteArray()
    }

    /** `manifest.json`: each filename mapped to the lowercase hex SHA-1 of its bytes. */
    fun manifestJson(files: Map<String, ByteArray>): String {
        val doc = buildJsonObject { files.forEach { (name, bytes) -> put(name, sha1Hex(bytes)) } }
        return json.encodeToString(JsonObject.serializer(), doc)
    }

    /** Lowercase hex SHA-1 of [bytes]. */
    fun sha1Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-1").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun ZipOutputStream.putEntry(
        name: String,
        bytes: ByteArray,
    ) {
        val entry = ZipEntry(name)
        entry.time = ZIP_ENTRY_TIME_MS
        putNextEntry(entry)
        write(bytes)
        closeEntry()
    }

    private fun baseFields(
        passType: String,
        serial: String,
        description: String,
    ): JsonObject =
        buildJsonObject {
            put("formatVersion", 1)
            put("passTypeIdentifier", passType)
            put("serialNumber", serial)
            put("teamIdentifier", TEAM_IDENTIFIER)
            put("organizationName", ORGANIZATION_NAME)
            put("description", description)
        }

    private fun flightPass(
        trip: BookedTrip,
        order: OrderDetailDto?,
        reference: String,
        serial: String,
    ): JsonObject {
        val details = extractFlightDetails(trip, order)
        return buildJsonObject {
            putAll(baseFields(FLIGHT_PASS_TYPE, serial, "Flight ${trip.route}".trim()))
            isoInstant(details.departure)?.let { put("relevantDate", it) }
            isoInstant(details.arrival)?.let { put("expirationDate", it) }
            barcode(reference.ifBlank { serial })?.let { put("barcode", it) }
            put("boardingPass", buildBoardingPassObject(trip, order, reference, details))
        }
    }

    private data class FlightPassDetails(
        val origin: String?,
        val destination: String?,
        val departure: String?,
        val arrival: String?,
        val passenger: String?,
        val flights: List<String>,
        val fullRoute: String,
    )

    private fun extractFlightDetails(
        trip: BookedTrip,
        order: OrderDetailDto?,
    ): FlightPassDetails {
        val slices = order?.slices.orEmpty()
        val segments = slices.flatMap { it.segments }
        val first = segments.firstOrNull()
        val origin =
            first?.origin?.ifBlank { null }
                ?: slices.firstOrNull()?.origin?.ifBlank { null }
                ?: trip.route.substringBefore(" → ").trim().ifBlank { null }
        val destination =
            first?.destination?.ifBlank { null }
                ?: slices.firstOrNull()?.destination?.ifBlank { null }
                ?: trip.route.substringAfterLast(" → ").trim().ifBlank { null }
        val departure =
            first?.departureAt?.ifBlank { null }
                ?: slices.firstOrNull()?.departureAt?.ifBlank { null }
                ?: trip.departDate.ifBlank { null }
        val arrival =
            segments.lastOrNull()?.arrivalAt?.ifBlank { null }
                ?: slices.lastOrNull()?.arrivalAt?.ifBlank { null }
        val passenger =
            order?.passengerNames?.firstOrNull()?.ifBlank { null }
                ?: passengerNames(trip).firstOrNull()
        val flights =
            segments
                .map { seg ->
                    listOf(seg.carrierIata.ifBlank { seg.carrier }, seg.flightNumber)
                        .filter { it.isNotBlank() }
                        .joinToString(" ")
                }
                .filter { it.isNotBlank() }
                .distinct()
        val fullRoute =
            if (segments.isNotEmpty()) {
                segments.joinToString(" · ") { "${it.origin} → ${it.destination}" }
            } else {
                trip.route
            }
        return FlightPassDetails(origin, destination, departure, arrival, passenger, flights, fullRoute)
    }

    private fun buildBoardingPassObject(
        trip: BookedTrip,
        order: OrderDetailDto?,
        reference: String,
        details: FlightPassDetails,
    ): JsonObject =
        buildJsonObject {
            put("transitType", "PKTransitTypeAir")
            put(
                "primaryFields",
                fields(
                    field("origin", "From", details.origin),
                    field("destination", "To", details.destination),
                ),
            )
            put(
                "secondaryFields",
                fields(
                    field("passenger", "Passenger", details.passenger),
                    field("flight", "Flight", details.flights.joinToString(" · ").ifBlank { null }),
                ),
            )
            put(
                "auxiliaryFields",
                fields(
                    field("date", "Date", details.departure?.take(ISO_DATE_LENGTH)),
                    field("departure", "Departs", details.departure?.timePart()),
                ),
            )
            put(
                "backFields",
                fields(
                    field("bookingReference", "Booking reference", reference.ifBlank { null }),
                    field("status", "Status", tripStatusDisplay(trip.status)),
                    field("route", "Route", details.fullRoute.ifBlank { null }),
                    field(
                        "tickets",
                        "Ticket numbers",
                        order?.ticketNumbers?.joinToString(", ")?.ifBlank { null },
                    ),
                ),
            )
        }

    private fun stayPass(
        trip: BookedTrip,
        order: OrderDetailDto?,
        reference: String,
        serial: String,
    ): JsonObject {
        val hotel = order?.hotel
        val name = hotel?.name?.ifBlank { null } ?: trip.route.ifBlank { null }
        val checkIn = hotel?.checkIn?.ifBlank { null } ?: trip.departDate.ifBlank { null }
        val checkOut = hotel?.checkOut?.ifBlank { null }
        val guest = order?.passengerNames?.firstOrNull()?.ifBlank { null } ?: passengerNames(trip).firstOrNull()
        return buildJsonObject {
            putAll(baseFields(STAY_PASS_TYPE, serial, "Stay ${name.orEmpty()}".trim()))
            isoInstant(checkIn)?.let { put("relevantDate", it) }
            isoInstant(checkOut)?.let { put("expirationDate", it) }
            barcode(reference.ifBlank { serial })?.let { put("barcode", it) }
            put(
                "generic",
                buildJsonObject {
                    put("primaryFields", fields(field("checkIn", "Check-in", checkIn)))
                    put("secondaryFields", fields(field("hotel", "Hotel", name), field("guest", "Guest", guest)))
                    put(
                        "auxiliaryFields",
                        fields(
                            field("checkOut", "Check-out", checkOut),
                            field("room", "Room", hotel?.roomName?.ifBlank { null }),
                            field("board", "Board", hotel?.boardName?.ifBlank { null }),
                        ),
                    )
                    put(
                        "backFields",
                        fields(
                            field("bookingReference", "Booking reference", reference.ifBlank { null }),
                            field("status", "Status", tripStatusDisplay(trip.status)),
                            field("hotel", "Hotel", name),
                            field("address", "Address", hotel?.address?.ifBlank { null }),
                            field("route", "Stay", trip.route.ifBlank { null }),
                        ),
                    )
                },
            )
        }
    }

    /** QR barcode whose message is the booking reference (trip id fallback handled by caller). */
    private fun barcode(message: String): JsonObject? {
        if (message.isBlank()) return null
        return buildJsonObject {
            put("format", "PKBarcodeFormatQR")
            put("message", message)
            put("messageEncoding", "iso-8859-1")
        }
    }

    private fun field(
        key: String,
        label: String,
        value: String?,
    ): JsonObject? {
        if (value.isNullOrBlank()) return null
        return buildJsonObject {
            put("key", key)
            put("label", label)
            put("value", value)
        }
    }

    private fun fields(vararg fields: JsonObject?): JsonArray =
        buildJsonArray { fields.filterNotNull().forEach { add(it) } }

    /** ISO-8601 instant for pass dates: date-only values become midnight UTC; blanks pass through as null. */
    private fun isoInstant(value: String?): String? {
        val v = value?.trim().orEmpty()
        if (v.isBlank()) return null
        return if (v.contains('T')) v else "$v" + "T00:00:00Z"
    }

    private fun String.timePart(): String? = substringAfter('T', "").take(5).ifBlank { null }

    /** Passenger/guest display names decoded from [BookedTrip.passengersJson] (never throws). */
    private fun passengerNames(trip: BookedTrip): List<String> =
        runCatching {
            val array = json.parseToJsonElement(trip.passengersJson) as? JsonArray ?: return emptyList()
            array.mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val given = obj["givenName"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val family = obj["familyName"]?.jsonPrimitive?.contentOrNull.orEmpty()
                "$given $family".trim().ifBlank { null }
            }
        }.getOrDefault(emptyList())
}

// `putAll` for JsonObjectBuilder (kotlinx has no member for JsonObject).
private fun kotlinx.serialization.json.JsonObjectBuilder.putAll(obj: JsonObject) {
    obj.forEach { (k, v) -> put(k, v) }
}
