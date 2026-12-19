package com.vayunmathur.weather.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalResources
import com.vayunmathur.library.room.SqlCipherDbCodec
import com.vayunmathur.library.ui.BackupButtons
import com.vayunmathur.library.util.BackupFormat
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.ZipBackupFormat
import com.vayunmathur.weather.R
import com.vayunmathur.weather.Route
import com.vayunmathur.weather.data.SavedLocation
import com.vayunmathur.weather.data.weatherDbConfigs
import com.vayunmathur.weather.platform.LocationRow
import com.vayunmathur.weather.platform.LocationsUiState
import com.vayunmathur.weather.platform.WeatherViewModel
import java.io.InputStream
import java.io.OutputStream

/**
 * Lazy [BackupFormat] so SQLCipher keystore lookup (`weatherDbConfigs`) runs on
 * `Dispatchers.IO` only when the user actually triggers an export or import,
 * never on the main thread during composition.
 */
private object WeatherBackupFormat : BackupFormat {
    override val mimeType: String = "application/zip"
    override val defaultFileName: String = "backup.zip"
    override val needsPassword: Boolean = false

    private fun delegate(context: Context): ZipBackupFormat =
        ZipBackupFormat(
            dbConfigs = weatherDbConfigs(context),
            dbCodec = SqlCipherDbCodec,
        )

    override suspend fun export(context: Context, password: String?, outputStream: OutputStream) {
        delegate(context).export(context, password, outputStream)
    }

    override suspend fun import(context: Context, password: String?, inputStream: InputStream) {
        delegate(context).import(context, password, inputStream)
    }
}

/**
 * Binds [WeatherViewModel] and the back stack to the stateless [LocationsScreen].
 *
 * The per-row "Last updated 4m ago" line is built here because it needs both a [Resources]
 * for the string and a clock; the screen only ever sees the finished text.
 */
@Composable
fun LocationsPage(
    backStack: NavBackStack<Route>,
    viewModel: WeatherViewModel,
    activeLocation: SavedLocation?,
    onLocationSelect: (SavedLocation) -> Unit,
    onClose: () -> Unit,
) {
    val savedLocations by viewModel.savedLocations.collectAsState()
    val locations = savedLocations.orEmpty()
    val forecasts by viewModel.forecasts.collectAsState()
    val resources = LocalResources.current

    // Ticks every 30s so the "Last updated Xm ago" labels advance over time
    // rather than being frozen at whatever they read when the drawer opened.
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(30_000)
            nowMs = System.currentTimeMillis()
        }
    }

    val (onAddCurrentLocation, deviceLocationLoading) = rememberRequestDeviceLocation(viewModel)

    val rows = locations.map { loc ->
        val state = forecasts[loc.id]
        LocationRow(
            location = loc,
            description = state?.fetchedAtEpochMs
                ?.takeIf { it > 0L }
                ?.let { resources.getString(R.string.last_updated, formatAgo(resources, it, nowMs)) }
                ?: resources.getString(R.string.no_data_yet),
            weatherCode = state?.forecast?.current?.weatherCode,
            isDay = (state?.forecast?.current?.isDay ?: 1) == 1,
        )
    }

    LocationsScreen(
        state = LocationsUiState(
            hasLoaded = savedLocations != null,
            rows = rows,
            activeLocationId = activeLocation?.id,
            deviceLocationLoading = deviceLocationLoading,
        ),
        actions = viewModel,
        onLocationSelect = onLocationSelect,
        onClose = onClose,
        onSearchLocation = { backStack.add(Route.SearchLocation) },
        onUseDeviceLocation = onAddCurrentLocation,
        topBarActions = { BackupButtons(format = WeatherBackupFormat) },
    )
}
