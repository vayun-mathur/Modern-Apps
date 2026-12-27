package com.vayunmathur.wallet.network

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import com.vayunmathur.library.util.ConnectivityMonitor
import com.vayunmathur.wallet.domain.AirportInfo
import com.vayunmathur.wallet.domain.BcbpLeg
import com.vayunmathur.wallet.domain.FlightStatusParser
import com.vayunmathur.wallet.domain.LiveFlightResult
import com.vayunmathur.wallet.domain.LiveFlightStatus
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Single public networking entry point for `:wallet`.
 *
 * Uses [NetworkClient] with [TrustBundle.STANDARD] for opt-in live flight status
 * lookups on boarding passes only. Never called automatically at startup; when
 * offline or when no live source returns data, falls back cleanly to
 * [LiveFlightResult.Unavailable] so offline boarding-pass viewing is never affected.
 */
object Networking {
    private const val TAG = "WalletNetworking"
    private const val RELAY_FLIGHT_STATUS_URL = "https://api.maproj.org/api/travel/flight-status"
    private const val OPENSKY_STATES_URL = "https://opensky-network.org/api/states/all"
    private const val BBOX_PADDING_DEG = 2.0
    private const val MAX_BBOX_SPAN_DEG = 35.0
    private const val REQUEST_TIMEOUT_MS = 8_000L

    /** Lazily registers [TrustBundle.STANDARD] with [NetworkClient] (non-blocking). */
    fun init(context: Context) {
        NetworkClient.init(context.applicationContext, TrustBundle.STANDARD)
    }

    /**
     * Opt-in live flight status lookup for [leg].
     *
     * Checks connectivity first, then queries the structured flight-status endpoint
     * and falls back to a route-bounded OpenSky ADS-B callsign check when airport
     * coordinates are known. Returns [LiveFlightResult.Unavailable] on any failure.
     */
    suspend fun fetchLiveFlightStatus(
        context: Context,
        leg: BcbpLeg,
        origin: AirportInfo?,
        destination: AirportInfo?,
        nowMs: Long = System.currentTimeMillis(),
    ): LiveFlightResult {
        if (!ConnectivityMonitor.isOnline(context)) {
            return LiveFlightResult.Unavailable(offline = true)
        }
        if (leg.operatingCarrier.isBlank() || leg.flightNumber.isBlank()) {
            return LiveFlightResult.Unavailable(offline = false)
        }
        val relayStatus = fetchFromRelay(leg, nowMs)
        if (relayStatus != null) return LiveFlightResult.Available(relayStatus)

        val openSkyStatus = fetchFromOpenSky(leg, origin, destination, nowMs)
        if (openSkyStatus != null) return LiveFlightResult.Available(openSkyStatus)

        return LiveFlightResult.Unavailable(offline = false)
    }

    private suspend fun fetchFromRelay(
        leg: BcbpLeg,
        nowMs: Long,
    ): LiveFlightStatus? {
        val url = buildRelayUrl(leg)
        val response = safeGet(url) ?: return null
        if (!response.isSuccess) return null
        return FlightStatusParser.parseStructuredStatus(response.text, leg.fullFlightCode, nowMs)
    }

    private suspend fun fetchFromOpenSky(
        leg: BcbpLeg,
        origin: AirportInfo?,
        destination: AirportInfo?,
        nowMs: Long,
    ): LiveFlightStatus? {
        if (origin == null || destination == null) return null
        val callsigns = FlightStatusParser.candidateCallsigns(leg.operatingCarrier, leg.flightNumber)
        if (callsigns.isEmpty()) return null
        val latSpan = kotlin.math.abs(origin.lat - destination.lat)
        val lonSpan = kotlin.math.abs(origin.lon - destination.lon)
        if (latSpan > MAX_BBOX_SPAN_DEG || lonSpan > MAX_BBOX_SPAN_DEG) return null

        val lamin = (min(origin.lat, destination.lat) - BBOX_PADDING_DEG).coerceIn(-90.0, 90.0)
        val lamax = (max(origin.lat, destination.lat) + BBOX_PADDING_DEG).coerceIn(-90.0, 90.0)
        val lomin = (min(origin.lon, destination.lon) - BBOX_PADDING_DEG).coerceIn(-180.0, 180.0)
        val lomax = (max(origin.lon, destination.lon) + BBOX_PADDING_DEG).coerceIn(-180.0, 180.0)
        val url =
            String.format(
                Locale.US,
                "%s?lamin=%.2f&lomin=%.2f&lamax=%.2f&lomax=%.2f",
                OPENSKY_STATES_URL,
                lamin,
                lomin,
                lamax,
                lomax,
            )
        val response = safeGet(url) ?: return null
        if (!response.isSuccess) return null
        return FlightStatusParser.parseOpenSkyStates(response.text, leg.fullFlightCode, callsigns, nowMs)
    }

    private suspend fun safeGet(url: String) =
        try {
            NetworkClient.execute(
                method = "GET",
                url = url,
                connectTimeoutMs = REQUEST_TIMEOUT_MS,
                readTimeoutMs = REQUEST_TIMEOUT_MS,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Log.status(TAG, "flight status request failed", e)
            null
        } catch (e: IllegalStateException) {
            Log.status(TAG, "network client unavailable for flight status", e)
            null
        }

    internal fun buildRelayUrl(leg: BcbpLeg): String =
        buildString {
            append(RELAY_FLIGHT_STATUS_URL)
            append("?carrier=").append(enc(leg.operatingCarrier))
            append("&flight=").append(enc(leg.flightNumber))
            if (leg.flightDate != null) append("&date=").append(enc(leg.flightDate.toString()))
            append("&origin=").append(enc(leg.originIata))
            append("&destination=").append(enc(leg.destinationIata))
        }

    private fun enc(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())
}
