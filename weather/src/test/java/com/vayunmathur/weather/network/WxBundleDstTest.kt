package com.vayunmathur.weather.network

import com.vayunmathur.weather.domain.formatClockTime
import com.vayunmathur.weather.domain.parseLocalIsoToEpochSec
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.time.Instant

/**
 * Regression tests for the DST wall-clock shift in the bundle mapper.
 *
 * The bundle carries one `utc_offset` (the offset at fetch time) plus the
 * IANA `tz` name. Converting every epoch with that single fixed offset
 * renders wall-clock strings on the far side of a DST transition one hour
 * early/late: with a fetch on 2026-03-06 in New York (EST, UTC-5), the
 * true 07:12 EDT sunrise on 2026-03-09 (11:12Z) came out as "06:12", and
 * the hourly strip showed a nonexistent 2 AM on spring-forward night.
 * Conversions must go through the IANA zone, per epoch.
 */
class WxBundleDstTest {

    private val ny = TimeZone.of("America/New_York")

    private fun epoch(isoZ: String): Long = Instant.parse(isoZ).epochSeconds

    // Fetch instant: 2026-03-06T17:00Z = 12:00 EST in New York.
    private fun bundle() = WxBundle(
        lat = 40.71,
        lon = -74.01,
        tz = "America/New_York",
        tzAbbr = "EST",
        utcOffset = -5 * 3600,
        current = WxCurrent(
            time = epoch("2026-03-06T17:00:00Z"), temp = 5.0, feels = 3.0, rh = 60,
            dew = 0.0, code = 1, windSpd = 4.0, windDir = 90,
            pres = 1015.0, vis = 20000.0, cloud = 10, gust = 8.0, day = 1,
        ),
        hourly = WxHourly(
            // Spring-forward night: 01:00 EST, then 03:00 EDT (02:00 never exists).
            start = epoch("2026-03-08T06:00:00Z"), step = 3600, count = 3,
            temp = listOf(4.0, 4.5, 5.0), feels = listOf(2.0, 2.5, 3.0),
            rh = listOf(60, 61, 62), dew = listOf(0.0, 0.1, 0.2),
            code = listOf(1, 1, 1), pprob = listOf(5, 5, 5),
            precip = listOf(0.0, 0.0, 0.0), windSpd = listOf(4.0, 4.0, 4.0),
            windDir = listOf(90, 90, 90), pres = listOf(1015.0, 1015.0, 1015.0),
            vis = listOf(20000.0, 20000.0, 20000.0), uv = listOf(0.0, 0.0, 0.0),
            cloud = listOf(10, 10, 10), gust = listOf(8.0, 8.0, 8.0),
            day = listOf(0, 0, 0),
        ),
        daily = WxDaily(
            start = "2026-03-06", count = 4,
            code = listOf(1, 1, 1, 1), tmax = listOf(8.0, 9.0, 10.0, 11.0),
            tmin = listOf(0.0, 1.0, 2.0, 3.0), feelsMax = listOf(7.0, 8.0, 9.0, 10.0),
            feelsMin = listOf(-1.0, 0.0, 1.0, 2.0),
            // 2026-03-09 sunrise in New York: 07:12 EDT = 11:12Z.
            sunrise = listOf(
                epoch("2026-03-06T11:55:00Z"), epoch("2026-03-07T11:53:00Z"),
                epoch("2026-03-08T11:51:00Z"), epoch("2026-03-09T11:12:00Z"),
            ),
            sunset = listOf(
                epoch("2026-03-06T22:55:00Z"), epoch("2026-03-07T22:56:00Z"),
                epoch("2026-03-08T23:57:00Z"), epoch("2026-03-09T23:58:00Z"),
            ),
            daylight = listOf(39600, 39780, 39960, 38760), sunshine = listOf(10000, 10000, 10000, 10000),
            uvMax = listOf(2.0, 2.0, 2.0, 2.0), pprobMax = listOf(5, 5, 5, 5),
            precipSum = listOf(0.0, 0.0, 0.0, 0.0), moonPhase = listOf(0.4, 0.43, 0.46, 0.5),
            moonrise = listOf(null, null, null, null), moonset = listOf(null, null, null, null),
        ),
    )

    @Test
    fun dailySunriseAfterSpringForward_usesPostTransitionOffset() {
        val d = assertNotNull(bundle().toForecastResponse().daily)
        assertEquals("2026-03-06", d.time[0])
        // Pre-transition day keeps EST: 11:55Z = 06:55 EST.
        assertEquals("2026-03-06T06:55", d.sunrise[0])
        // Post-transition day must use EDT: 11:12Z = 07:12 EDT, not 06:12.
        assertEquals("2026-03-09T07:12", d.sunrise[3])
        assertEquals("2026-03-09T19:58", d.sunset[3])
    }

    @Test
    fun hourlyAcrossSpringForward_skipsNonexistentHour() {
        val h = assertNotNull(bundle().toForecastResponse().hourly)
        assertEquals(
            listOf("2026-03-08T01:00", "2026-03-08T03:00", "2026-03-08T04:00"),
            h.time,
        )
    }

    @Test
    fun mappedLocalIso_roundTripsThroughZone() {
        val sunriseEpoch = epoch("2026-03-09T11:12:00Z")
        assertEquals(sunriseEpoch, parseLocalIsoToEpochSec("2026-03-09T07:12", ny))
        assertEquals("07:12", formatClockTime(sunriseEpoch, true, ny))
        // Fall-back side: 2026-11-02 is EST again; 12:12Z = 07:12 EST.
        assertEquals(
            epoch("2026-11-02T12:12:00Z"),
            parseLocalIsoToEpochSec("2026-11-02T07:12", ny),
        )
    }
}
