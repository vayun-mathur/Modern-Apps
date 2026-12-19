package com.vayunmathur.weather.sync

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneLauncher
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import com.vayunmathur.library.wearlink.weather.WearWatchState
import com.vayunmathur.library.wearlink.weather.WearWeatherCurrent
import com.vayunmathur.library.wearlink.weather.WearWeatherDay
import com.vayunmathur.library.wearlink.weather.WearWeatherHour
import com.vayunmathur.library.wearlink.weather.WearWeatherLocation
import com.vayunmathur.library.wearlink.weather.WearWeatherProtocol
import com.vayunmathur.library.wearlink.weather.WearWeatherSnapshot
import com.vayunmathur.library.wearlink.weather.buildWearWeatherSnapshot
import com.vayunmathur.weather.data.SavedLocation
import com.vayunmathur.weather.data.WeatherCache
import com.vayunmathur.weather.data.WeatherRepository
import com.vayunmathur.weather.data.weatherJson
import com.vayunmathur.weather.domain.locationZone
import com.vayunmathur.weather.domain.roundCoord
import com.vayunmathur.weather.domain.todayIndex
import com.vayunmathur.weather.network.AirQualityCurrent
import com.vayunmathur.weather.network.AirQualityResponse
import com.vayunmathur.weather.network.Current
import com.vayunmathur.weather.network.Daily
import com.vayunmathur.weather.network.ForecastResponse
import com.vayunmathur.weather.network.Hourly
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.encodeToString
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Instant

/** Current conduit sync status reported by [WearWeatherSync]. */
data class WearSyncState(
    val companionPresent: Boolean = false,
    val lastPublishedAtMillis: Long? = null,
    val lastWatchAppliedAtMillis: Long? = null,
    val lastPublishedLocationCount: Int = 0,
)

/**
 * Phone side of the wear sync over the Watch conduit client
 * (:library:wearlink `WearLinkClientNode`: a Messenger binding to the
 * Watch app's conduit service, not an RFCOMM link this app owns):
 * presence is the peer-link Connected state the conduit reports, the
 * weather snapshot is a data item, and the watch's request-sync is a
 * message handled here while this process lives. There is no
 * Play-services listener service: a request arriving while the phone app
 * is dead waits until it next runs, and the snapshot republishes on
 * reconnect and on every forecast refresh. Absence of a watch (or of
 * the Watch app, reported as NotInstalled/Unavailable) is a normal
 * state, never an error.
 */
class WearWeatherSync private constructor(
    context: Context,
) {
    /** Singleton accessor and sync timing constants for [WearWeatherSync]. */
    companion object {
        private const val TAG = "WearWeatherSync"
        internal const val DEFAULT_AWAIT_BOUND_MS = 7_000L
        internal const val CURRENT_STALE_MS = 60L * 60L * 1000L
        internal const val MS_PER_SECOND = 1000L

        @Volatile
        private var instance: WearWeatherSync? = null

        @Volatile
        internal var onRefreshRequestedForTest: (() -> Unit)? = null

        fun get(c: Context): WearWeatherSync =
            instance ?: synchronized(this) {
                instance ?: WearWeatherSync(c.applicationContext).also { instance = it }
            }
    }

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(WearSyncState())
    val state: StateFlow<WearSyncState> = _state.asStateFlow()

    private val listener =
        object : WearLinkListener {
            override fun onData(
                path: String,
                body: ByteArray,
            ) {
                if (path != WearWeatherProtocol.WATCH_STATE_PATH) return
                val ws =
                    runCatching {
                        WearWeatherProtocol.json.decodeFromString<WearWatchState>(body.decodeToString())
                    }.getOrNull() ?: return
                _state.update { it.copy(lastWatchAppliedAtMillis = ws.appliedGeneratedAtMillis.takeIf { a -> a > 0L }) }
            }

            override fun onMessage(
                path: String,
                body: ByteArray,
            ) {
                if (path.endsWith("/open-on-phone")) {
                    OpenOnPhoneLauncher.launch(
                        appContext,
                        com.vayunmathur.weather.MainActivity::class.java,
                        body.decodeToString(),
                    )
                    return
                }
                if (path == WearWeatherProtocol.REQUEST_SYNC_PATH) {
                    scope.launch { publishSnapshot() }
                }
            }
        }

    // Conduit appId = first path segment of the weather paths (the
    // ConduitProtocol route key), not the RFCOMM handshake capability.
    private val node =
        WearLinkClientNode(
            appContext,
            ConduitProtocol.routeKey(WearWeatherProtocol.SNAPSHOT_PATH),
            listener,
        )

    private val collectorStarted = AtomicBoolean(false)
    private val publishMutex = Mutex()

    fun start() {
        if (collectorStarted.compareAndSet(false, true)) {
            scope.launch {
                node.state.collect { ls ->
                    val present = ls is WearLinkState.Connected
                    val was = _state.value.companionPresent
                    _state.update { it.copy(companionPresent = present) }
                    if (present && !was) publishSnapshot()
                }
            }
        }
        node.start()
    }

    fun onForecastRefreshed() {
        onRefreshRequestedForTest?.invoke()
        scope.launch { publishSnapshot() }
    }

    fun syncNow() {
        scope.launch { publishSnapshot() }
    }

    /**
     * Ensures the conduit client is started, waits up to [timeoutMs] for the
     * conduit service binding to connect, and suspends until [publishSnapshot]
     * completes. Used by cold-start background entry points
     * (`ConduitSyncTriggerReceiver`, `WeatherRefreshWorker`) so they do not
     * finish before the snapshot is handed to the conduit.
     */
    suspend fun awaitBoundAndPublish(timeoutMs: Long = DEFAULT_AWAIT_BOUND_MS): Boolean {
        start()
        if (!node.awaitBound(timeoutMs)) {
            Log.status(TAG, "conduit not bound within ${timeoutMs}ms; skipping publish")
            return false
        }
        return publishSnapshot()
    }

    suspend fun publishSnapshot(): Boolean =
        publishMutex.withLock {
            val snapshot = buildSnapshot() ?: return false
            val sent =
                node.putData(
                    WearWeatherProtocol.SNAPSHOT_PATH,
                    WearWeatherProtocol.json.encodeToString(snapshot).encodeToByteArray(),
                )
            if (sent) {
                _state.update {
                    it.copy(
                        lastPublishedAtMillis = snapshot.generatedAtMillis,
                        lastPublishedLocationCount = snapshot.locations.size,
                    )
                }
            } else {
                Log.status(TAG, "publish snapshot not delivered (conduit link not connected)")
            }
            sent
        }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun buildSnapshot(nowEpochMs: Long = System.currentTimeMillis()): WearWeatherSnapshot? =
        try {
            val repo = WeatherRepository.get(appContext)
            val locs = repo.getLocations()
            val cachesByLocation =
                locs.associate { loc ->
                    loc.id to repo.getCache(roundCoord(loc.latitude), roundCoord(loc.longitude))
                }
            val effectiveNow = maxOf(nowEpochMs, _state.value.lastPublishedAtMillis ?: 0L)
            buildSnapshotFromData(locs, cachesByLocation, effectiveNow)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.status(TAG, "build failed: ${itMessage(e)}")
            null
        }

    private fun itMessage(e: Exception): String = e.message ?: e::class.simpleName.orEmpty()
}

/**
 * Pure snapshot assembly from saved locations and their cached forecasts.
 *
 * - Empty [locations] produces an empty snapshot stamped at [nowEpochMs] so
 *   deleting the last city on the phone clears stale cities on the watch.
 * - Hourly and daily forecasts are sliced from current wall-clock time in each
 *   location's IANA zone (with `utcOffsetSeconds` fallback), never from a stale
 *   fetch-time `current.time`.
 * - When a location's cache is older than [WearWeatherSync.CURRENT_STALE_MS]
 *   (or `current` is absent), current conditions are synthesized from the
 *   matching wall-clock hourly entry; each location and the snapshot preserve
 *   `cache.fetchedAtEpochMs` in `fetchedAtMillis`.
 */
internal fun buildSnapshotFromData(
    locations: List<SavedLocation>,
    cachesByLocationId: Map<Long, WeatherCache?>,
    nowEpochMs: Long,
): WearWeatherSnapshot? {
    if (locations.isEmpty()) {
        return WearWeatherSnapshot(generatedAtMillis = nowEpochMs, locations = emptyList())
    }
    val ordered =
        locations.sortedWith(
            compareByDescending<SavedLocation> { it.isCurrent }.thenBy { it.displayOrder },
        )
    val candidates =
        ordered.mapNotNull { loc ->
            val cache = cachesByLocationId[loc.id] ?: return@mapNotNull null
            val forecast =
                runCatching { weatherJson.decodeFromString<ForecastResponse>(cache.forecastJson) }
                    .getOrNull() ?: return@mapNotNull null
            val airQuality =
                cache.airQualityJson?.let { raw ->
                    runCatching { weatherJson.decodeFromString<AirQualityResponse>(raw) }.getOrNull()
                }
            mapLocationForWear(loc, forecast, cache.fetchedAtEpochMs, nowEpochMs, airQuality)
        }
    if (candidates.isEmpty()) return null
    return buildWearWeatherSnapshot(candidates, nowEpochMs)
}

internal fun wallClockLocalDateTime(
    forecast: ForecastResponse,
    nowEpochMs: Long,
): LocalDateTime {
    val zone = forecast.locationZone()
    return if (zone != null) {
        Instant.fromEpochMilliseconds(nowEpochMs).toLocalDateTime(zone)
    } else {
        Instant
            .fromEpochMilliseconds(nowEpochMs + forecast.utcOffsetSeconds * WearWeatherSync.MS_PER_SECOND)
            .toLocalDateTime(TimeZone.UTC)
    }
}

internal fun mapLocationForWear(
    loc: SavedLocation,
    forecast: ForecastResponse,
    fetchedAtEpochMs: Long,
    nowEpochMs: Long,
    airQuality: AirQualityResponse? = null,
): WearWeatherLocation {
    val ldt = wallClockLocalDateTime(forecast, nowEpochMs)
    val nowDateIso = ldt.date.toString()
    val nowHourIso = String.format(Locale.US, "%sT%02d:00", nowDateIso, ldt.hour)
    val nowHourPrefix = nowHourIso.substring(0, 13)

    val hourlyDto = forecast.hourly
    val hourly = wearHourlyForecast(hourlyDto, nowHourIso)
    val daily = wearDailyForecast(forecast.daily, nowHourIso)

    val cacheStale = fetchedAtEpochMs > 0L && (nowEpochMs - fetchedAtEpochMs) > WearWeatherSync.CURRENT_STALE_MS
    val baseCurrent = resolveWearCurrent(forecast.current, hourlyDto, nowHourPrefix, cacheStale)
    val current =
        baseCurrent?.let { cur ->
            enrichWearCurrent(
                base = cur,
                hourly = hourlyDto,
                nowHourPrefix = nowHourPrefix,
                today = daily.firstOrNull(),
                air = airQuality?.current,
            )
        }

    return WearWeatherLocation(
        locationId = loc.id,
        name = loc.name,
        country = loc.country,
        isPrimary = loc.isCurrent,
        timezone = forecast.timezone ?: "UTC",
        current = current,
        hourly = hourly,
        daily = daily,
        fetchedAtMillis = fetchedAtEpochMs,
    )
}

private fun enrichWearCurrent(
    base: WearWeatherCurrent,
    hourly: Hourly?,
    nowHourPrefix: String,
    today: WearWeatherDay?,
    air: AirQualityCurrent?,
): WearWeatherCurrent {
    val nowIdx = hourly?.time?.indexOfFirst { it.startsWith(nowHourPrefix) } ?: -1
    val hourlyUv =
        if (hourly != null && nowIdx >= 0) {
            hourly.uvIndex.getOrNull(nowIdx)?.takeIf { it.isFinite() }
        } else {
            null
        }
    val resolvedUv = hourlyUv ?: today?.uvIndexMax?.takeIf { base.isDay && it.isFinite() }
    val precipMm = today?.precipitationSumMm?.takeIf { it.isFinite() }
    val grass = air?.grassPollen?.takeIf { it.isFinite() }
    val tree =
        listOfNotNull(air?.alderPollen, air?.birchPollen, air?.olivePollen)
            .filter { it.isFinite() }
            .maxOrNull()
    val weed =
        listOfNotNull(air?.mugwortPollen, air?.ragweedPollen)
            .filter { it.isFinite() }
            .maxOrNull()
    return base.copy(
        uvIndex = resolvedUv,
        usAqi = air?.usAqi,
        grassPollen = grass,
        treePollen = tree,
        weedPollen = weed,
        precipitationMm = precipMm,
    )
}

internal fun wearHourlyForecast(
    hourly: Hourly?,
    fromHourIso: String,
): List<WearWeatherHour> {
    val dto = hourly ?: return emptyList()
    if (dto.time.isEmpty()) return emptyList()
    val startIdx = dto.time.indexOfFirst { it >= fromHourIso }
    if (startIdx < 0) return emptyList()
    return dto.time.drop(startIdx).mapIndexed { i, t ->
        val idx = startIdx + i
        WearWeatherHour(
            timeIso = t,
            temperatureC = dto.temperature.getOrElse(idx) { 0.0 },
            weatherCode = dto.weatherCode.getOrElse(idx) { -1 },
            precipitationProbabilityPercent = dto.precipitationProbability.getOrElse(idx) { 0 },
            isDay = dto.isDay.getOrElse(idx) { 1 } == 1,
        )
    }
}

private fun Current.toWearCurrent(): WearWeatherCurrent =
    WearWeatherCurrent(
        timeIso = time,
        temperatureC = temperature,
        apparentTemperatureC = apparentTemperature,
        humidityPercent = relativeHumidity,
        weatherCode = weatherCode,
        isDay = isDay == 1,
        windSpeedKmh = windSpeed,
        windDirectionDegrees = windDirection,
        pressureHpa = pressureMsl,
    )

private fun <T> List<T>.atOr(
    idx: Int,
    fallback: T?,
    default: T,
): T = getOrNull(idx) ?: fallback ?: default

private fun hourlyToWearCurrent(
    hourly: Hourly,
    idx: Int,
    fallback: Current?,
): WearWeatherCurrent {
    val temp = hourly.temperature.atOr(idx, fallback?.temperature, 0.0)
    return WearWeatherCurrent(
        timeIso = hourly.time[idx],
        temperatureC = temp,
        apparentTemperatureC = hourly.apparentTemperature.atOr(idx, fallback?.apparentTemperature, temp),
        humidityPercent = hourly.relativeHumidity.atOr(idx, fallback?.relativeHumidity, 0),
        weatherCode = hourly.weatherCode.atOr(idx, fallback?.weatherCode, -1),
        isDay = hourly.isDay.atOr(idx, fallback?.isDay, 1) == 1,
        windSpeedKmh = hourly.windSpeed.atOr(idx, fallback?.windSpeed, 0.0),
        windDirectionDegrees = hourly.windDirection.atOr(idx, fallback?.windDirection, 0),
        pressureHpa = hourly.pressureMsl.atOr(idx, fallback?.pressureMsl, 0.0),
    )
}

internal fun resolveWearCurrent(
    cur: Current?,
    hourly: Hourly?,
    nowHourPrefix: String,
    cacheStale: Boolean,
): WearWeatherCurrent? {
    if (!cacheStale && cur != null) return cur.toWearCurrent()
    val idx = hourly?.time?.indexOfFirst { it.startsWith(nowHourPrefix) } ?: -1
    if (hourly != null && idx >= 0) return hourlyToWearCurrent(hourly, idx, cur)
    return cur?.toWearCurrent()
}

/**
 * The watch's daily forecast starting today. The bundle's daily array
 * carries 7 past days before today (15 entries: today-7 .. today+7), so
 * slicing must start at today — taking from index 0 would publish
 * the past week as the forecast once the snapshot caps the list at
 * `MAX_DAILY` entries. Mirrors how the hourly series above starts at the
 * current hour, not the first (past) hour.
 */
internal fun wearDailyForecast(
    daily: Daily?,
    currentTime: String?,
): List<WearWeatherDay> {
    val dto = daily ?: return emptyList()
    if (dto.time.isEmpty()) return emptyList()
    val today = currentTime?.substringBefore('T')?.takeIf { it.length == 10 }
    val start =
        if (today != null) {
            dto.time.indexOfFirst { it >= today }.also { if (it < 0) return emptyList() }
        } else {
            todayIndex(dto, null)
        }
    return dto.time.drop(start).mapIndexed { j, d ->
        val i = start + j
        WearWeatherDay(
            dateIso = d,
            weatherCode = dto.weatherCode.getOrElse(i) { -1 },
            temperatureMaxC = dto.temperatureMax.getOrElse(i) { 0.0 },
            temperatureMinC = dto.temperatureMin.getOrElse(i) { 0.0 },
            precipitationProbabilityMaxPercent = dto.precipitationProbabilityMax.getOrElse(i) { 0 },
            sunriseIso = dto.sunrise.getOrElse(i) { "" },
            sunsetIso = dto.sunset.getOrElse(i) { "" },
            precipitationSumMm = dto.precipitationSum.getOrElse(i) { 0.0 },
            uvIndexMax = dto.uvIndexMax.getOrNull(i)?.takeIf { it.isFinite() },
        )
    }
}
