package com.vayunmathur.uniflix.ui.tv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.tv.TvChip
import com.vayunmathur.uniflix.R
import com.vayunmathur.uniflix.domain.SeasonSummary

/**
 * Season chips on TV Detail. A LazyRow, not a plain Row: with many
 * seasons the later chips must stay reachable by DPAD, scrolling
 * into view as focus moves right.
 */
@Composable
fun TvSeasonRow(
    seasons: List<SeasonSummary>,
    selectedSeason: Int,
    onSelectSeason: (Int) -> Unit,
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(seasons, key = { "season-${it.seasonNumber}" }) { season ->
            TvChip(
                label = season.name.ifBlank {
                    stringResource(R.string.season_name, season.seasonNumber)
                },
                selected = season.seasonNumber == selectedSeason,
                onClick = { onSelectSeason(season.seasonNumber) },
            )
        }
    }
}
