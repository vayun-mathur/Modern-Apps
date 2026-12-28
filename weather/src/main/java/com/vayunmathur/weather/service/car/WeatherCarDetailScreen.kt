package com.vayunmathur.weather.service.car

import android.text.format.DateFormat
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.vayunmathur.weather.R
import com.vayunmathur.weather.data.SavedLocation
import com.vayunmathur.weather.domain.TemperatureUnit
import com.vayunmathur.weather.domain.WindUnit
import com.vayunmathur.weather.domain.compassDirection
import com.vayunmathur.weather.domain.formatTemperature
import com.vayunmathur.weather.domain.formatTemperatureCompact
import com.vayunmathur.weather.domain.formatWind
import com.vayunmathur.weather.domain.nowIndex
import com.vayunmathur.weather.domain.todayIndex
import com.vayunmathur.weather.domain.weatherConditionForCode
import com.vayunmathur.weather.network.Daily
import com.vayunmathur.weather.network.ForecastResponse
import com.vayunmathur.weather.network.Hourly
import com.vayunmathur.weather.platform.computeDaySummary
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Glanceable forecast detail for one saved location on Android Auto / MA Auto.
 *
 * Displays a colored condition hero badge, Today's summary and key metrics
 * (Feels Like, Humidity, Wind, Rain Chance, UV), a compact Next Hours strip
 * when hourly data is present, and a 5-day outlook — cleanly bounded to the
 * host's `CONTENT_LIMIT_TYPE_PANE`.
 */
class WeatherCarDetailScreen(
    carContext: CarContext,
    private val locationId: Long,
    private val state: WeatherCarState,
) : Screen(carContext) {
    private val observer: () -> Unit = { invalidate() }

    init {
        state.observe(observer)
        lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onDestroy(owner: LifecycleOwner) {
                    state.unobserve(observer)
                }
            },
        )
    }

    override fun onGetTemplate(): Template {
        val location = state.locations?.firstOrNull { it.id == locationId }
        if (location == null) {
            return MessageTemplate
                .Builder(carContext.getString(R.string.car_location_removed))
                .setTitle(carContext.getString(R.string.app_name))
                .setHeaderAction(Action.BACK)
                .build()
        }
        val snapshot = state.forecastFor(locationId)
        if (snapshot == null) {
            return MessageTemplate
                .Builder(carContext.getString(R.string.loading))
                .setTitle(location.name)
                .setHeaderAction(Action.BACK)
                .setLoading(true)
                .build()
        }
        return detailPane(location, snapshot)
    }

    private fun detailPane(
        location: SavedLocation,
        snapshot: CarForecast,
    ): Template {
        val tempUnit = WeatherCarIcons.displayTempUnit()
        val windUnit = WeatherCarIcons.displayWindUnit()
        val limit = paneLimit()
        val pane = Pane.Builder()
        val forecast = snapshot.forecast

        forecast.current?.let { current ->
            runCatching {
                pane.setImage(
                    WeatherCarIcons.conditionBadge(carContext, current.weatherCode, current.isDay == 1),
                )
            }
        }

        var rows = 0
        if (rows < limit && addNowRow(pane, forecast, tempUnit, windUnit)) {
            rows++
        }
        if (rows < limit && addNextHoursRow(pane, forecast, tempUnit)) {
            rows++
        }
        addDayRows(pane, forecast, tempUnit, rows, limit)

        return PaneTemplate
            .Builder(pane.build())
            .setTitle(location.name.ifBlank { carContext.getString(R.string.current_location) })
            .setHeaderAction(Action.BACK)
            .build()
    }

    private fun paneLimit(): Int =
        runCatching {
            carContext
                .getCarService(ConstraintManager::class.java)
                .getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_PANE)
        }.getOrDefault(DEFAULT_PANE_LIMIT)

    private fun addNowRow(
        pane: Pane.Builder,
        forecast: ForecastResponse,
        tempUnit: TemperatureUnit,
        windUnit: WindUnit,
    ): Boolean {
        val current = forecast.current ?: return false
        val condition = weatherConditionForCode(current.weatherCode)
        val nowRow =
            Row
                .Builder()
                .setTitle(
                    "Now · ${formatTemperature(current.temperature, tempUnit)} · " +
                        carContext.getString(condition.label),
                ).addText(buildMetricsLine(forecast, tempUnit, windUnit))

        val summary = runCatching { computeDaySummary(carContext, forecast, tempUnit) }.getOrNull()
        if (!summary.isNullOrBlank()) {
            nowRow.addText(summary)
        }
        runCatching {
            nowRow.setImage(
                WeatherCarIcons.conditionBadge(carContext, current.weatherCode, current.isDay == 1),
                Row.IMAGE_TYPE_SMALL,
            )
        }
        pane.addRow(nowRow.build())
        return true
    }

    private fun buildMetricsLine(
        forecast: ForecastResponse,
        tempUnit: TemperatureUnit,
        windUnit: WindUnit,
    ): String {
        val current = forecast.current ?: return ""
        val todayIdx = todayIndex(forecast.daily, current.time)
        val hourIdx = nowIndex(forecast.hourly, current.time)
        val rainChance =
            forecast.hourly?.precipitationProbability?.getOrNull(hourIdx)
                ?: forecast.daily?.precipitationProbabilityMax?.getOrNull(todayIdx)
        val uvValue =
            forecast.hourly?.uvIndex?.getOrNull(hourIdx)
                ?: forecast.daily?.uvIndexMax?.getOrNull(todayIdx)

        return buildList {
            add("Feels ${formatTemperatureCompact(current.apparentTemperature, tempUnit)}")
            add("Humidity ${current.relativeHumidity}%")
            add("Wind ${formatWind(current.windSpeed, windUnit)} ${compassDirection(current.windDirection)}")
            if (rainChance != null && rainChance > 0) add("Rain $rainChance%")
            if (uvValue != null && uvValue >= 1.0) add("UV ${uvValue.roundToInt()}")
        }.joinToString(" · ")
    }

    private fun addNextHoursRow(
        pane: Pane.Builder,
        forecast: ForecastResponse,
        tempUnit: TemperatureUnit,
    ): Boolean {
        val hourly = forecast.hourly ?: return false
        if (hourly.time.isEmpty()) return false
        val start = (nowIndex(hourly, forecast.current?.time) + 1).coerceAtLeast(0)
        if (start >= hourly.time.size) return false
        val use24Hour = runCatching { DateFormat.is24HourFormat(carContext) }.getOrDefault(false)
        val summary = formatNextHoursStrip(hourly, start, tempUnit, use24Hour)
        if (summary.isBlank()) return false

        val row =
            Row
                .Builder()
                .setTitle("Next Hours")
                .addText(summary)
        val firstCode = hourly.weatherCode.getOrNull(start)
        val firstIsDay = (hourly.isDay.getOrNull(start) ?: 1) == 1
        if (firstCode != null) {
            runCatching {
                row.setImage(WeatherCarIcons.conditionBadge(carContext, firstCode, firstIsDay), Row.IMAGE_TYPE_SMALL)
            }
        }
        pane.addRow(row.build())
        return true
    }

    private fun addDayRows(
        pane: Pane.Builder,
        forecast: ForecastResponse,
        tempUnit: TemperatureUnit,
        existingRows: Int,
        limit: Int,
    ) {
        val daily = forecast.daily ?: return
        val start = todayIndex(daily, forecast.current?.time)
        val maxDays = minOf(FIVE_DAY_OUTLOOK_LIMIT, (limit - existingRows).coerceAtLeast(0))
        var added = 0
        for (i in start until daily.time.size) {
            if (added >= maxDays) break
            val row = dayRow(daily, i, forecast.current?.time, tempUnit) ?: continue
            pane.addRow(row)
            added++
        }
    }

    private fun dayRow(
        daily: Daily,
        index: Int,
        currentTime: String?,
        tempUnit: TemperatureUnit,
    ): Row? {
        val isoDate = daily.time.getOrNull(index) ?: return null
        val dayLabel = dayLabelFor(isoDate, currentTime)
        val parts = dayParts(daily, index, tempUnit)
        val code = daily.weatherCode.getOrNull(index)
        return Row
            .Builder()
            .setTitle(dayLabel)
            .apply { if (parts.isNotEmpty()) addText(parts.joinToString(" · ")) }
            .apply {
                if (code != null) {
                    runCatching {
                        setImage(WeatherCarIcons.conditionBadge(carContext, code, isDay = true), Row.IMAGE_TYPE_SMALL)
                    }
                }
            }.build()
    }

    private fun dayParts(
        daily: Daily,
        index: Int,
        tempUnit: TemperatureUnit,
    ): List<String> =
        buildList {
            val hi = daily.temperatureMax.getOrNull(index)
            val lo = daily.temperatureMin.getOrNull(index)
            val code = daily.weatherCode.getOrNull(index)
            val precip = daily.precipitationProbabilityMax.getOrNull(index)
            val uv = daily.uvIndexMax.getOrNull(index)
            if (hi != null && lo != null) {
                add("H:${formatTemperatureCompact(hi, tempUnit)} / L:${formatTemperatureCompact(lo, tempUnit)}")
            }
            if (code != null) {
                add(carContext.getString(weatherConditionForCode(code).label))
            }
            if (precip != null && precip > 0) {
                add("$precip% rain")
            }
            if (uv != null && uv >= HIGH_UV_THRESHOLD) {
                add("UV ${uv.roundToInt()}")
            }
        }

    private fun dayLabelFor(
        isoDate: String,
        currentTime: String?,
    ): String {
        if (currentTime?.substringBefore('T') == isoDate) return carContext.getString(R.string.today)
        return runCatching {
            LocalDate
                .parse(isoDate)
                .dayOfWeek
                .getDisplayName(TextStyle.FULL, Locale.getDefault())
        }.getOrDefault(isoDate)
    }

    internal companion object {
        const val DEFAULT_PANE_LIMIT = 20
        const val FIVE_DAY_OUTLOOK_LIMIT = 5
        private const val NEXT_HOURS_COUNT = 4
        private const val NOTABLE_RAIN_PERCENT = 20
        private const val HIGH_UV_THRESHOLD = 6.0

        internal fun formatNextHoursStrip(
            hourly: Hourly,
            startIndex: Int,
            tempUnit: TemperatureUnit,
            use24Hour: Boolean,
        ): String {
            val entries = mutableListOf<String>()
            val end = minOf(hourly.time.size, startIndex + NEXT_HOURS_COUNT)
            for (i in startIndex until end) {
                val iso = hourly.time.getOrNull(i) ?: continue
                val temp = hourly.temperature.getOrNull(i) ?: continue
                val hourLabel = shortHourLabel(iso, use24Hour)
                val rain = hourly.precipitationProbability.getOrNull(i) ?: 0
                val rainSuffix = if (rain >= NOTABLE_RAIN_PERCENT) " ($rain%)" else ""
                entries += "$hourLabel ${formatTemperatureCompact(temp, tempUnit)}$rainSuffix"
            }
            return entries.joinToString(" · ")
        }

        private fun shortHourLabel(
            iso: String,
            use24Hour: Boolean,
        ): String =
            runCatching {
                val hour = LocalDateTime.parse(iso).hour
                if (use24Hour) {
                    String.format(Locale.US, "%02d:00", hour)
                } else {
                    val h12 =
                        when {
                            hour == 0 -> 12
                            hour > 12 -> hour - 12
                            else -> hour
                        }
                    val suffix = if (hour < 12) "AM" else "PM"
                    "$h12 $suffix"
                }
            }.getOrDefault(iso.substringAfter('T').take(5))
    }
}
