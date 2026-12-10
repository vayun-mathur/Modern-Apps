package com.vayunmathur.weather.ui.components.blocks

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.text.style.TextOverflow
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.IconGrass
import com.vayunmathur.library.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.vayunmathur.weather.R
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.weather.network.AirQualityCurrent

/**
 * Pollen block — added beyond WeatherMaster's set since we already fetch
 * pollen counts from the bundle's air-quality section. Same square
 * `extraLarge` shell as the other simple blocks.
 */
@Composable
fun PollenBlock(air: AirQualityCurrent?) {
    // Null only when the pack carries no pollen species at all (outside
    // CAMS-Europe coverage, or no `aq` section): that is no data, not a
    // measured zero, so it renders the same em-dash as the AirQuality/UV
    // blocks instead of fabricating a "0/4 None" level. A species present
    // at 0.0 is a genuine zero and keeps "0/4 None".
    val worst = listOfNotNull(
        air?.grassPollen,
        air?.alderPollen,
        air?.birchPollen,
        air?.olivePollen,
        air?.ragweedPollen,
        air?.mugwortPollen,
    ).filter { it.isFinite() }.maxOrNull()
    val level = worst?.let {
        when {
            it <= 0.0 -> 0
            it < 10 -> 1
            it < 50 -> 2
            it < 200 -> 3
            else -> 4
        }
    }
    val label = level?.let {
        stringResource(
            when (it) {
                0 -> UiR.string.none
                1 -> R.string.level_low
                2 -> UiR.string.medium
                3 -> R.string.level_high
                else -> R.string.level_severe
            },
        )
    } ?: "—"
    SquareBlock {
        Box(Modifier.align(Alignment.TopStart)) {
            BlockHeader(icon = { m, c -> IconGrass(m, c) }, title = stringResource(R.string.block_pollen))
        }
        Text(
            text = level?.let { "$it/4" } ?: "—",
            style = MaterialTheme.typography.displayMediumEmphasized,
            modifier = Modifier.align(Alignment.Center).offset(y = 4.dp),
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = label,
            modifier = Modifier.align(Alignment.BottomCenter).offset(y = (-20).dp),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            softWrap = true,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
