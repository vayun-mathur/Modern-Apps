package com.vayunmathur.weather.service.car

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.Header
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.RowSection
import androidx.car.app.model.SectionedItemTemplate
import androidx.car.app.model.Template
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.vayunmathur.weather.R
import com.vayunmathur.weather.data.SavedLocation
import com.vayunmathur.weather.domain.TemperatureUnit
import com.vayunmathur.weather.domain.formatTemperatureCompact
import com.vayunmathur.weather.domain.todayIndex
import com.vayunmathur.weather.domain.weatherConditionForCode

/**
 * Saved locations list for Android Auto / MA Auto.
 *
 * Each row shows a colored condition-coded [androidx.car.app.model.CarIcon] badge,
 * bold location + current temperature in the title, and condition + High/Low
 * (plus country / rain chance) in the glanceable subtitles.
 */
class WeatherCarLocationsScreen(
    carContext: CarContext,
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
        val locations = state.locations
        if (locations == null) {
            return MessageTemplate
                .Builder(carContext.getString(R.string.loading))
                .setLoading(true)
                .build()
        }
        if (locations.isEmpty()) {
            val builder =
                MessageTemplate
                    .Builder(
                        carContext.getString(R.string.car_no_locations),
                    ).setTitle(carContext.getString(R.string.app_name))
            if (state.permissionDenied) {
                builder.addAction(
                    Action
                        .Builder()
                        .setTitle(carContext.getString(R.string.car_allow_location))
                        .setOnClickListener { requestPermissionAgain() }
                        .build(),
                )
            }
            return builder.build()
        }

        val tempUnit = WeatherCarIcons.displayTempUnit()
        val entries = locations.map { it to state.forecastFor(it.id) }
        if (carContext.getCarAppApiLevel() >= MIN_SECTIONED_API) {
            return sectionedTemplate(entries, tempUnit)
        }
        return legacyListTemplate(entries, tempUnit)
    }

    private fun sectionedTemplate(
        entries: List<Pair<SavedLocation, CarForecast?>>,
        tempUnit: TemperatureUnit,
    ): Template {
        val limit = contentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST)
        val section = RowSection.Builder().setTitle("Locations")
        for ((location, snapshot) in entries.take(limit)) {
            section.addItem(locationRow(location, snapshot, tempUnit))
        }
        return SectionedItemTemplate
            .Builder()
            .addSection(section.build())
            .setHeader(
                Header
                    .Builder()
                    .setStartHeaderAction(Action.APP_ICON)
                    .setTitle(carContext.getString(R.string.app_name))
                    .build(),
            ).build()
    }

    private fun legacyListTemplate(
        entries: List<Pair<SavedLocation, CarForecast?>>,
        tempUnit: TemperatureUnit,
    ): Template {
        val limit = contentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST)
        val list = ItemList.Builder()
        for ((location, snapshot) in entries.take(limit)) {
            list.addItem(locationRow(location, snapshot, tempUnit))
        }
        return ListTemplate
            .Builder()
            .setSingleList(list.build())
            .setTitle(carContext.getString(R.string.app_name))
            .setHeaderAction(Action.APP_ICON)
            .build()
    }

    private fun locationRow(
        location: SavedLocation,
        snapshot: CarForecast?,
        tempUnit: TemperatureUnit,
    ): Row {
        val forecast = snapshot?.forecast
        val current = forecast?.current
        val daily = forecast?.daily
        val baseName =
            if (location.isCurrent) {
                "${location.name.ifBlank { carContext.getString(R.string.current_location) }} · Here"
            } else {
                location.name
            }
        val title =
            if (current != null) {
                "$baseName · ${formatTemperatureCompact(current.temperature, tempUnit)}"
            } else {
                baseName
            }

        val row = Row.Builder().setTitle(title)
        if (current != null) {
            val todayIdx = todayIndex(daily, current.time)
            val hi = daily?.temperatureMax?.getOrNull(todayIdx)
            val lo = daily?.temperatureMin?.getOrNull(todayIdx)
            val condLabel = carContext.getString(weatherConditionForCode(current.weatherCode).label)
            val summaryParts =
                buildList {
                    add(condLabel)
                    if (hi != null && lo != null) {
                        add("H:${formatTemperatureCompact(hi, tempUnit)} L:${formatTemperatureCompact(lo, tempUnit)}")
                    }
                }
            row.addText(summaryParts.joinToString(" · "))

            val rainChance = daily?.precipitationProbabilityMax?.getOrNull(todayIdx) ?: 0
            val secondaryParts =
                buildList {
                    if (location.country.isNotBlank()) add(location.country)
                    if (rainChance > 0) add("$rainChance% rain")
                }
            if (secondaryParts.isNotEmpty()) {
                row.addText(secondaryParts.joinToString(" · "))
            }
            runCatching {
                row.setImage(
                    WeatherCarIcons.conditionBadge(carContext, current.weatherCode, current.isDay == 1),
                    Row.IMAGE_TYPE_LARGE,
                )
            }
        } else {
            if (location.country.isNotBlank()) row.addText(location.country)
            row.addText(carContext.getString(R.string.loading))
        }

        if (forecast != null) {
            row.setBrowsable(true)
            row.setOnClickListener {
                screenManager.push(WeatherCarDetailScreen(carContext, location.id, state))
            }
        }
        return row.build()
    }

    private fun contentLimit(type: Int): Int =
        runCatching {
            carContext.getCarService(ConstraintManager::class.java).getContentLimit(type)
        }.getOrDefault(DEFAULT_LIST_LIMIT)

    private fun requestPermissionAgain() {
        runCatching {
            carContext.requestPermissions(
                listOf(android.Manifest.permission.ACCESS_FINE_LOCATION),
            ) { _, rejected ->
                state.permissionDenied = rejected.isNotEmpty()
                state.notifyChanged()
            }
        }
    }

    private companion object {
        const val DEFAULT_LIST_LIMIT = 100
        const val MIN_SECTIONED_API = 8
    }
}
