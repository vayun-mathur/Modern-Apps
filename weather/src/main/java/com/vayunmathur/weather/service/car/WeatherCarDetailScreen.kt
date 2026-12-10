package com.vayunmathur.weather.service.car

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.CarIcon
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.weather.R
import com.vayunmathur.weather.data.SavedLocation
import com.vayunmathur.weather.domain.TemperatureUnit
import com.vayunmathur.weather.domain.compassDirection
import com.vayunmathur.weather.domain.formatTemperature
import com.vayunmathur.weather.domain.formatTemperatureCompact
import com.vayunmathur.weather.domain.formatWind
import com.vayunmathur.weather.domain.WindUnit
import com.vayunmathur.weather.domain.todayIndex
import com.vayunmathur.weather.domain.weatherConditionForCode
import androidx.core.graphics.drawable.IconCompat
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/**
 * Forecast detail for one saved location: now + today's high/low + the daily
 * outlook, all from the Room snapshot.
 *
 * Rows are plain text (condition label + temps + wind) so long lists stay
 * parked-safe with no host-side image loading. The pane is capped at the
 * host's `CONTENT_LIMIT_TYPE_PANE` so the template never fails validation on
 * strict hosts. When the snapshot hasn't landed yet this shows the loading
 * [MessageTemplate]; it can only be pushed from a row that had a forecast, so
 * a missing location resolves to the error message rather than a blank pane.
 */
class WeatherCarDetailScreen(
    carContext: CarContext,
    private val locationId: Long,
    private val state: WeatherCarState,
) : Screen(carContext) {

    private val observer: () -> Unit = { invalidate() }

    init {
        state.observe(observer)
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                state.unobserve(observer)
            }
        })
    }

    override fun onGetTemplate(): Template {
        val location = state.locations?.firstOrNull { it.id == locationId }
        if (location == null) {
            return MessageTemplate.Builder(carContext.getString(R.string.car_location_removed))
                .setTitle(carContext.getString(R.string.app_name))
                .setHeaderAction(Action.BACK)
                .build()
        }
        val snapshot = state.forecastFor(locationId)
        if (snapshot == null) {
            return MessageTemplate.Builder(carContext.getString(R.string.loading))
                .setTitle(location.name)
                .setHeaderAction(Action.BACK)
                .setLoading(true)
                .build()
        }
        return detailPane(location, snapshot)
    }

    private fun detailPane(location: SavedLocation, snapshot: CarForecast): Template {
        val pane = Pane.Builder()
        addNowRow(pane, snapshot)
        addDayRows(pane, snapshot)

        return PaneTemplate.Builder(pane.build())
            .setTitle(location.name.ifBlank { carContext.getString(R.string.current_location) })
            .setHeaderAction(Action.BACK)
            .build()
    }

    private fun paneLimit(): Int = runCatching {
        carContext.getCarService(ConstraintManager::class.java)
            .getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_PANE)
    }.getOrDefault(DEFAULT_PANE_LIMIT)

    private fun addNowRow(pane: Pane.Builder, snapshot: CarForecast) {
        val current = snapshot.forecast.current ?: return
        val tempUnit = TemperatureUnit.Celsius
        val now = Row.Builder()
            .setTitle(
                "Now · ${formatTemperature(current.temperature, tempUnit)} · " +
                    "${carContext.getString(weatherConditionForCode(current.weatherCode).label)}",
            )
        now.addText(
            "Feels like ${formatTemperature(current.apparentTemperature, tempUnit)} · " +
                "Humidity ${current.relativeHumidity}% · " +
                "Wind ${formatWind(current.windSpeed, WindUnit.KmH)} " +
                compassDirection(current.windDirection),
        )
        runCatching {
            now.setImage(conditionIcon(current.weatherCode, current.isDay == 1), Row.IMAGE_TYPE_ICON)
        }
        pane.addRow(now.build())
    }

    private fun addDayRows(pane: Pane.Builder, snapshot: CarForecast) {
        val daily = snapshot.forecast.daily ?: return
        val limit = paneLimit()
        val days = daily.time.size
        val start = todayIndex(daily, snapshot.forecast.current?.time)
        var rows = if (snapshot.forecast.current != null) 1 else 0
        for (i in start until days) {
            val row = takeDayRow(daily, i, snapshot.forecast.current?.time, rows, limit) ?: break
            pane.addRow(row)
            rows++
        }
    }

    private fun takeDayRow(
        daily: com.vayunmathur.weather.network.Daily,
        i: Int,
        currentTime: String?,
        rows: Int,
        limit: Int,
    ): Row? {
        if (rows >= limit) return null
        return dayRow(daily, i, currentTime)
    }

    private fun dayRow(
        daily: com.vayunmathur.weather.network.Daily,
        i: Int,
        currentTime: String?,
    ): Row? {
        val isoDate = daily.time.getOrNull(i) ?: return null
        val tempUnit = TemperatureUnit.Celsius
        val dayLabel = dayLabelFor(isoDate, currentTime)
        val parts = dayParts(daily, i, tempUnit)
        val code = daily.weatherCode.getOrNull(i)
        return Row.Builder()
            .setTitle(dayLabel)
            .apply { if (parts.isNotEmpty()) addText(parts.joinToString(" · ")) }
            .apply {
                if (code != null) {
                    runCatching { setImage(conditionIcon(code, isDay = true), Row.IMAGE_TYPE_ICON) }
                }
            }
            .build()
    }

    private fun dayParts(
        daily: com.vayunmathur.weather.network.Daily,
        i: Int,
        tempUnit: TemperatureUnit,
    ): List<String> {
        val parts = mutableListOf<String>()
        val hi = daily.temperatureMax.getOrNull(i)
        val lo = daily.temperatureMin.getOrNull(i)
        val code = daily.weatherCode.getOrNull(i)
        val precip = daily.precipitationProbabilityMax.getOrNull(i)
        if (hi != null && lo != null) {
            parts += "${formatTemperatureCompact(hi, tempUnit)} / " +
                formatTemperatureCompact(lo, tempUnit)
        }
        if (code != null) {
            parts += carContext.getString(weatherConditionForCode(code).label)
        }
        if (precip != null && precip > 0) {
            parts += "$precip% rain"
        }
        return parts
    }

    private fun dayLabelFor(isoDate: String, currentTime: String?): String {
        if (currentTime?.substringBefore('T') == isoDate) return carContext.getString(UiR.string.today)
        return runCatching {
            LocalDate.parse(isoDate).dayOfWeek
                .getDisplayName(TextStyle.FULL, Locale.getDefault())
        }.getOrDefault(isoDate)
    }

    /** A [CarIcon] for a WMO condition code, reusing the phone/widget glyphs. */
    private fun conditionIcon(code: Int, isDay: Boolean): CarIcon =
        CarIcon.Builder(
            IconCompat.createWithResource(carContext, weatherConditionForCode(code).iconRes(isDay)),
        ).build()

    private companion object {
        const val DEFAULT_PANE_LIMIT = 20
    }
}
