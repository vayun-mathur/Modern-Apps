package com.vayunmathur.wallet.domain

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Locale

/** Live operational phase of a commercial flight. */
@Serializable
enum class FlightPhase {
    SCHEDULED,
    ON_TIME,
    BOARDING,
    DELAYED,
    DEPARTED,
    LANDED,
    CANCELLED,
    UNKNOWN,
}

/**
 * Cached or freshly fetched live flight status for a boarding pass.
 * Persisted as JSON in `Pass.flightStatusJson` so it stays readable offline.
 */
@Serializable
data class LiveFlightStatus(
    val flightCode: String,
    val phase: FlightPhase = FlightPhase.UNKNOWN,
    val scheduledDeparture: String = "",
    val estimatedDeparture: String = "",
    val scheduledArrival: String = "",
    val estimatedArrival: String = "",
    val departureTerminal: String = "",
    val departureGate: String = "",
    val arrivalTerminal: String = "",
    val arrivalGate: String = "",
    val aircraft: String = "",
    val delayMinutes: Int? = null,
    val altitudeFeet: Int? = null,
    val updatedAtEpochMs: Long = 0L,
)

/** Outcome of an opt-in live flight status refresh. */
sealed interface LiveFlightResult {
    /** Fresh status returned by a live source. */
    data class Available(
        val status: LiveFlightStatus,
    ) : LiveFlightResult

    /** Device is offline or no live source had status for this flight. */
    data class Unavailable(
        val offline: Boolean,
    ) : LiveFlightResult
}

/** Pure JSON parsers and non-throwing cache codecs for [LiveFlightStatus]. */
object FlightStatusParser {
    private val json = Json { ignoreUnknownKeys = true }
    private const val METERS_TO_FEET = 3.28084

    /** Serializes [status] for offline Room caching. */
    fun encode(status: LiveFlightStatus): String = json.encodeToString(status)

    /** Decodes cached [LiveFlightStatus] JSON without throwing on corruption. */
    fun decode(text: String): LiveFlightStatus? {
        if (text.isBlank()) return null
        return runCatching { json.decodeFromString<LiveFlightStatus>(text) }.getOrNull()
    }

    /**
     * Parses structured flight-status JSON (e.g. from `api.maproj.org/api/travel/flight-status`)
     * into [LiveFlightStatus], or null when the payload is unusable.
     */
    fun parseStructuredStatus(
        body: String,
        fallbackFlightCode: String,
        nowMs: Long,
    ): LiveFlightStatus? {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val obj = (root["flight"] as? JsonObject) ?: root
        val phase = parsePhase(obj.str("status"))
        val dep = obj["departure"] as? JsonObject
        val arr = obj["arrival"] as? JsonObject
        val status =
            LiveFlightStatus(
                flightCode = obj.str("flightCode").ifBlank { fallbackFlightCode },
                phase = phase,
                scheduledDeparture = obj.str("scheduledDeparture").ifBlank { dep?.str("scheduled").orEmpty() },
                estimatedDeparture = obj.str("estimatedDeparture").ifBlank { dep?.str("estimated").orEmpty() },
                scheduledArrival = obj.str("scheduledArrival").ifBlank { arr?.str("scheduled").orEmpty() },
                estimatedArrival = obj.str("estimatedArrival").ifBlank { arr?.str("estimated").orEmpty() },
                departureTerminal = obj.str("departureTerminal").ifBlank { dep?.str("terminal").orEmpty() },
                departureGate = obj.str("departureGate").ifBlank { dep?.str("gate").orEmpty() },
                arrivalTerminal = obj.str("arrivalTerminal").ifBlank { arr?.str("terminal").orEmpty() },
                arrivalGate = obj.str("arrivalGate").ifBlank { arr?.str("gate").orEmpty() },
                aircraft = obj.str("aircraft"),
                delayMinutes = obj["delayMinutes"]?.jsonPrimitive?.intOrNull,
                updatedAtEpochMs = nowMs,
            )
        val hasAnyDetail =
            status.phase != FlightPhase.UNKNOWN ||
                status.scheduledDeparture.isNotBlank() ||
                status.departureGate.isNotBlank() ||
                status.aircraft.isNotBlank()
        return status.takeIf { hasAnyDetail }
    }

    /**
     * Parses an OpenSky `/api/states/all` response looking for a live state vector whose
     * callsign matches [candidateCallsigns] (e.g. `UA402`, `UAL402`).
     */
    fun parseOpenSkyStates(
        body: String,
        flightCode: String,
        candidateCallsigns: Set<String>,
        nowMs: Long,
    ): LiveFlightStatus? {
        if (candidateCallsigns.isEmpty()) return null
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val states = root["states"] as? JsonArray ?: return null
        val normalizedTargets = candidateCallsigns.map { it.trim().uppercase(Locale.US) }.toSet()
        return states.firstNotNullOfOrNull { element ->
            val row = runCatching { element.jsonArray }.getOrNull()
            row?.let { parseOpenSkyRow(it, flightCode, normalizedTargets, nowMs) }
        }
    }

    private fun parseOpenSkyRow(
        row: JsonArray,
        flightCode: String,
        normalizedTargets: Set<String>,
        nowMs: Long,
    ): LiveFlightStatus? {
        if (row.size < 9) return null
        val callsign = runCatching { row[1].jsonPrimitive.content }.getOrNull()?.trim()?.uppercase(Locale.US)
        if (callsign == null || callsign !in normalizedTargets) return null
        val onGround = runCatching { row[8].jsonPrimitive.booleanOrNull }.getOrNull() ?: false
        val baroAltMeters = runCatching { row[7].jsonPrimitive.doubleOrNull }.getOrNull()
        val altitudeFeet = baroAltMeters?.let { (it * METERS_TO_FEET).toInt().coerceAtLeast(0) }
        return LiveFlightStatus(
            flightCode = flightCode,
            phase = if (onGround) FlightPhase.LANDED else FlightPhase.DEPARTED,
            altitudeFeet = if (onGround) null else altitudeFeet,
            updatedAtEpochMs = nowMs,
        )
    }

    /** Normalizes a status text token to [FlightPhase]. */
    fun parsePhase(raw: String): FlightPhase =
        when (
            raw
                .trim()
                .lowercase(Locale.US)
                .replace('-', '_')
                .replace(' ', '_')
        ) {
            "scheduled" -> FlightPhase.SCHEDULED
            "on_time", "ontime", "active_on_time" -> FlightPhase.ON_TIME
            "boarding", "gate_open", "final_call" -> FlightPhase.BOARDING
            "delayed", "late" -> FlightPhase.DELAYED
            "departed", "en_route", "enroute", "in_air", "airborne", "active" -> FlightPhase.DEPARTED
            "landed", "arrived", "completed" -> FlightPhase.LANDED
            "cancelled", "canceled" -> FlightPhase.CANCELLED
            else -> FlightPhase.UNKNOWN
        }

    /** Maps common 2-letter IATA carrier codes to 3-letter ICAO callsign prefixes for ADS-B matching. */
    fun candidateCallsigns(
        carrierIata: String,
        flightNumber: String,
    ): Set<String> {
        val carrier = carrierIata.trim().uppercase(Locale.US)
        val num =
            flightNumber
                .trim()
                .uppercase(Locale.US)
                .trimStart('0')
                .ifEmpty { return emptySet() }
        if (carrier.isEmpty()) return emptySet()
        val out = linkedSetOf("$carrier$num")
        IATA_TO_ICAO[carrier]?.let { icao -> out += "$icao$num" }
        return out
    }

    private fun JsonObject.str(key: String): String =
        runCatching { this[key]?.jsonPrimitive?.content }.getOrNull().orEmpty().trim()

    private val IATA_TO_ICAO =
        mapOf(
            "AA" to "AAL",
            "AC" to "ACA",
            "AF" to "AFR",
            "AI" to "AIC",
            "AS" to "ASA",
            "AY" to "FIN",
            "B6" to "JBU",
            "BA" to "BAW",
            "CX" to "CPA",
            "DL" to "DAL",
            "EK" to "UAE",
            "EY" to "ETD",
            "F9" to "FFT",
            "FR" to "RYR",
            "IB" to "IBE",
            "JL" to "JAL",
            "KE" to "KAL",
            "KL" to "KLM",
            "LH" to "DLH",
            "LX" to "SWR",
            "NH" to "ANA",
            "NK" to "NKS",
            "OS" to "AUA",
            "QF" to "QFA",
            "QR" to "QTR",
            "SK" to "SAS",
            "SQ" to "SIA",
            "TK" to "THY",
            "U2" to "EZY",
            "UA" to "UAL",
            "VS" to "VIR",
            "WN" to "SWA",
        )
}
