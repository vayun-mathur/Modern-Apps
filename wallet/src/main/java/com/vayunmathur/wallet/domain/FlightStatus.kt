package com.vayunmathur.wallet.domain

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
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

    private fun JsonObject.str(key: String): String =
        runCatching { this[key]?.jsonPrimitive?.content }.getOrNull().orEmpty().trim()
}
