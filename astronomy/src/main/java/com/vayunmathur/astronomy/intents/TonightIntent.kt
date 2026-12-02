package com.vayunmathur.astronomy.intents

import com.vayunmathur.astronomy.data.CatalogRepository
import com.vayunmathur.library.intents.astronomy.AstronomyTonightData
import com.vayunmathur.library.intents.astronomy.TonightQuery
import com.vayunmathur.library.util.AssistantIntent
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.serialization.InternalSerializationApi
import kotlinx.serialization.serializer
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/**
 * Headless activity behind OpenAssistant's `astronomy_get_tonight` tool.
 * Computes tonight's highlights (Sun/Moon times, Moon phase, brightest
 * visible planets) with the app's domain calculators over its bundled
 * catalogs and returns one short capped summary — never an ephemeris table.
 * Fully offline; reads only the saved observer location when the query
 * carries no explicit location.
 */
@OptIn(InternalSerializationApi::class, ExperimentalTime::class)
class TonightIntent :
    AssistantIntent<TonightQuery, AstronomyTonightData>(
        inputSerializer = serializer<TonightQuery>(),
        outputSerializer = serializer<AstronomyTonightData>(),
    ) {
    override suspend fun performCalculation(input: TonightQuery): AstronomyTonightData {
        val saved = DataStoreUtils.getInstance(this)
        val location =
            when (
                val resolved =
                    resolveTonightLocation(
                        input,
                        saved.getDouble(SAVED_LAT_KEY),
                        saved.getDouble(SAVED_LON_KEY),
                    )
            ) {
                is TonightLocationResult.Rejected -> return AstronomyTonightData(error = resolved.error)
                is TonightLocationResult.Resolved -> resolved
            }
        val catalog = CatalogRepository(this)
        catalog.loadAll()
        val formatter = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())
        val summary =
            buildTonightSummary(
                latDeg = location.latDeg,
                lonDeg = location.lonDeg,
                nowMillis = Clock.System.now().toEpochMilliseconds(),
                planets = catalog.planets,
                earth = catalog.earth,
                formatTime = { millis -> formatter.format(java.time.Instant.ofEpochMilli(millis)) },
            )
        return AstronomyTonightData(summary = summary)
    }

    private companion object {
        const val SAVED_LAT_KEY = "astro_lat"
        const val SAVED_LON_KEY = "astro_lon"
    }
}
