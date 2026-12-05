package com.vayunmathur.astronomy.ui
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.vayunmathur.astronomy.R
import com.vayunmathur.astronomy.Route
import com.vayunmathur.astronomy.domain.projection.ViewState
import com.vayunmathur.astronomy.platform.ConstellationMode
import com.vayunmathur.astronomy.platform.SettingsActions
import com.vayunmathur.astronomy.platform.SettingsUiState
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.SettingsDivider
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.SettingsSelectRow
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.Slider
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack

/**
 * The settings screen, with no dependency on the ViewModel so it can be rendered from a
 * `@Preview` — see `src/screenshotTest`, which is where the store listing images come from.
 */
@Composable
fun SettingsScreen(
    backStack: NavBackStack<Route>,
    state: SettingsUiState,
    actions: SettingsActions,
) {
    var latText by remember(state.latDeg) { mutableStateOf(state.latDeg?.toString() ?: "") }
    var lonText by remember(state.lonDeg) { mutableStateOf(state.lonDeg?.toString() ?: "") }

    val offLabel = stringResource(R.string.off)
    val linesLabel = stringResource(R.string.lines_only)
    val linesArtLabel = stringResource(R.string.lines_art)
    // Captured for the slider value formatters below, which are plain
    // lambdas and cannot call stringResource themselves.
    val context = LocalContext.current

    AppScaffold(title = stringResource(R.string.settings), onNavigateBack = { backStack.pop() }) { padding ->
        // Letterboxed on expanded windows so the form keeps a readable measure.
        DesktopMaxWidthContainer(Modifier.padding(padding)) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                SettingsSection(title = stringResource(R.string.display)) {
                    SettingsSelectRow(
                        title = stringResource(R.string.constellations),
                        selected = state.constellationMode,
                        options =
                            listOf(
                                ConstellationMode.OFF,
                                ConstellationMode.LINES,
                                ConstellationMode.LINES_AND_ART,
                            ),
                        label = {
                            when (it) {
                                ConstellationMode.OFF -> offLabel
                                ConstellationMode.LINES -> linesLabel
                                ConstellationMode.LINES_AND_ART -> linesArtLabel
                            }
                        },
                        onSelect = { actions.setShowConstellations(it) },
                    )
                    SettingsSwitchRow(
                        title =
                            stringResource(
                                R.string.coordinate_grid_whole_sphere,
                            ),
                        checked = state.showGrid,
                        onCheckedChange = {
                            actions.setShowGrid(it)
                        },
                    )
                    SettingsSwitchRow(
                        title =
                            stringResource(
                                R.string.show_deep_sky,
                            ),
                        checked = state.showDeepSky,
                        onCheckedChange = {
                            actions.setShowDeepSky(it)
                        },
                    )
                    SettingsSwitchRow(
                        title =
                            stringResource(
                                R.string.planets_sun_moon,
                            ),
                        checked = state.showPlanets,
                        onCheckedChange = {
                            actions.setShowPlanets(it)
                        },
                    )
                    // No below-horizon switch here: the sky deliberately
                    // always renders the full sphere (see ViewModel /
                    // projection comments), and the old switch changed
                    // nothing on the sky — it only persisted a flag.
                    SettingsSwitchRow(
                        title =
                            stringResource(
                                R.string.night_mode,
                            ),
                        checked = state.nightMode,
                        onCheckedChange = {
                            actions.setNightMode(it)
                        },
                    )
                }

                SettingsDivider()

                Column(
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        stringResource(R.string.magnitude_limit, state.magLimit.format(1)),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Slider(
                        value = state.magLimit,
                        onValueChange = { actions.setMagLimit(it) },
                        valueRange = 1f..7f,
                        valueFormatter = { context.getString(R.string.magnitude_limit, it.format(1)) },
                    )

                    Text(
                        stringResource(R.string.fov, state.fovDeg.toInt().toString()),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Slider(
                        value = state.fovDeg,
                        onValueChange = { actions.setFov(it) },
                        valueRange = ViewState.MIN_FOV_DEG..ViewState.MAX_FOV_DEG,
                        valueFormatter = { context.getString(R.string.fov, it.toInt().toString()) },
                    )
                }

                SettingsDivider()

                SettingsSection(title = stringResource(R.string.location)) {
                    Column(
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = latText,
                            onValueChange = {
                                latText = it
                            },
                            label = {
                                Text(stringResource(R.string.latitude_deg))
                            },
                            keyboardOptions =
                                KeyboardOptions(
                                    keyboardType = KeyboardType.DecimalSigned,
                                ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = lonText,
                            onValueChange = {
                                lonText = it
                            },
                            label = {
                                Text(stringResource(R.string.longitude_deg))
                            },
                            keyboardOptions =
                                KeyboardOptions(
                                    keyboardType = KeyboardType.DecimalSigned,
                                ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(onClick = {
                            val lat = latText.toDoubleOrNull()
                            val lon = lonText.toDoubleOrNull()
                            if (lat != null && lon != null) actions.setManualLocation(lat, lon)
                        }) { Text(stringResource(R.string.save_location)) }
                        Button(
                            onClick = { actions.refreshLocation() },
                        ) { Text(stringResource(R.string.use_current_location)) }
                    }
                }

                SettingsDivider()

                Column(
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        stringResource(R.string.notes_true_north_correction_via_geomagne),
                        style = MaterialTheme.typography.labelSmall,
                    )
                    Text(
                        stringResource(
                            R.string.catalog_stars_constellations_dso,
                            state.starCount,
                            state.constellationCount,
                            state.deepSkyCount,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
    }
}

private fun Float.format(d: Int): String = "%.${d}f".format(this)
