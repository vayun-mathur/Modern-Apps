package com.vayunmathur.wallet.data

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.wallet.domain.AviationCatalog
import java.io.IOException

private const val TAG = "AviationCatalogLoader"

/**
 * Loads the APK-bundled offline IATA airport, airline, and aircraft TSV tables
 * from `assets/` once and caches the resulting [AviationCatalog] in memory.
 */
object AviationCatalogLoader {
    @Volatile private var cached: AviationCatalog? = null

    /** Returns the cached [AviationCatalog], loading from `assets/` if needed. */
    fun load(context: Context): AviationCatalog {
        cached?.let { return it }
        return synchronized(this) {
            cached ?: buildCatalog(context.applicationContext).also { cached = it }
        }
    }

    private fun buildCatalog(context: Context): AviationCatalog {
        val airports = readAsset(context, "airports.tsv")?.let(AviationCatalog::parseAirportsTsv).orEmpty()
        val airlines = readAsset(context, "airlines.tsv")?.let(AviationCatalog::parseAirlinesTsv).orEmpty()
        val aircraft = readAsset(context, "aircraft.tsv")?.let(AviationCatalog::parseAircraftTsv).orEmpty()
        return AviationCatalog(airports = airports, airlines = airlines, aircraft = aircraft)
    }

    private fun readAsset(
        context: Context,
        name: String,
    ): String? =
        try {
            context.assets
                .open(name)
                .bufferedReader()
                .use { it.readText() }
        } catch (e: IOException) {
            Log.status(TAG, "failed loading asset $name", e)
            null
        }
}
