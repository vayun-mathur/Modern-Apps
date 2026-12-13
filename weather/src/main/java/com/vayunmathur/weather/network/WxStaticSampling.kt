package com.vayunmathur.weather.network

import com.vayunmathur.weather.domain.wx.WxDerive
import com.vayunmathur.weather.domain.wx.WxGrid
import com.vayunmathur.weather.domain.wx.WxTiles

private const val SECONDS_PER_HOUR = 3600L
private const val KMH_PER_MS = 3.6

internal fun isoHour(epochHour: Long): String {
    val d =
        java.time.Instant
            .ofEpochSecond(epochHour * SECONDS_PER_HOUR)
            .atOffset(java.time.ZoneOffset.UTC)
    return String.format(java.util.Locale.US, "%04d-%02d-%02dT%02d:00Z", d.year, d.monthValue, d.dayOfMonth, d.hour)
}

internal fun parseHourIso(s: String): Long? =
    runCatching {
        val norm =
            when {
                s.endsWith("Z") && s.count { it == ':' } == 1 -> s.dropLast(1) + ":00Z"
                else -> s
            }
        java.time.Instant
            .parse(norm)
            .epochSecond / SECONDS_PER_HOUR
    }.getOrNull()

internal fun isValidBbox(
    west: Double,
    south: Double,
    east: Double,
    north: Double,
): Boolean {
    val finite = west.isFinite() && south.isFinite() && east.isFinite() && north.isFinite()
    return finite && north > south && east > west
}

private fun readRaw(
    section: WxTiles.Section,
    name: String,
    cj: Int,
    ci: Int,
    epochH: Long,
): Double {
    val b = section.variable(name) ?: return Double.NaN
    val cc = section.cell(cj, ci) ?: return Double.NaN
    val k = epochH - b.h0
    if (k < 0 || k >= b.nt) return Double.NaN
    val v = b.values[cc * b.nt + k.toInt()].toDouble()
    return if (v.isFinite()) WxDerive.applyUnitSeries(name, floatArrayOf(v.toFloat()))[0].toDouble() else v
}

private fun sampleDerived(
    tile: WxTiles.Tile,
    icon: WxTiles.Section,
    variable: String,
    j: Int,
    i: Int,
    lat: Double,
    lon: Double,
    epochH: Long,
    temp: Double,
    rh: Double,
): Float =
    when (variable) {
        "wind_speed_10m" -> {
            val u = readRaw(icon, "wind_u_component_10m", j, i, epochH) / KMH_PER_MS
            val v = readRaw(icon, "wind_v_component_10m", j, i, epochH) / KMH_PER_MS
            (WxDerive.windSpdDir(u, v)?.first ?: Double.NaN).toFloat()
        }
        "apparent_temperature" -> {
            val u = readRaw(icon, "wind_u_component_10m", j, i, epochH) / KMH_PER_MS
            val v = readRaw(icon, "wind_v_component_10m", j, i, epochH) / KMH_PER_MS
            val ms = if (u.isFinite() && v.isFinite()) StrictMath.hypot(u, v) else Double.NaN
            (WxDerive.apparentTemperature(temp, rh, ms) ?: Double.NaN).toFloat()
        }
        "dew_point_2m" -> (WxDerive.dewPoint(temp, rh) ?: Double.NaN).toFloat()
        "visibility" -> (WxDerive.visibility(readRaw(icon, "precipitation", j, i, epochH), rh) ?: Double.NaN).toFloat()
        "uv_index" -> sampleUvIndex(tile, lat, lon, epochH)
        else -> Float.NaN
    }

private fun sampleUvIndex(
    tile: WxTiles.Tile,
    lat: Double,
    lon: Double,
    epochH: Long,
): Float {
    val inEurope = WxGrid.europeContains(lat, lon)
    val sec =
        tile.section(if (inEurope) WxTiles.MODEL_CAMS_EUROPE else WxTiles.MODEL_CAMS_GLOBAL)
            ?: return Float.NaN
    val def = if (inEurope) WxGrid.CAMS_EUROPE else WxGrid.CAMS_GLOBAL
    val (cj, ci) = WxGrid.cellIndex(def, lat, lon, sec.ny, sec.nx)
    return readRaw(sec, "uv_index", cj, ci, epochH).toFloat()
}

internal fun sampleVariable(
    tile: WxTiles.Tile,
    variable: String,
    lat: Double,
    lon: Double,
    epochH: Long,
): Float {
    val icon = tile.section(WxTiles.MODEL_ICON) ?: return Float.NaN
    val (j, i) = WxGrid.cellIndex(WxGrid.ICON, lat, lon, icon.ny, icon.nx)
    if (icon.cell(j, i) == null) return Float.NaN
    val temp = readRaw(icon, "temperature_2m", j, i, epochH)
    val rh = readRaw(icon, "relative_humidity_2m", j, i, epochH)
    return when (variable) {
        "temperature_2m" -> temp.toFloat()
        "relative_humidity_2m" -> rh.toFloat()
        "pressure_msl", "cloud_cover", "precipitation", "wind_gusts_10m" ->
            readRaw(icon, variable, j, i, epochH).toFloat()
        else -> sampleDerived(tile, icon, variable, j, i, lat, lon, epochH, temp, rh)
    }
}
