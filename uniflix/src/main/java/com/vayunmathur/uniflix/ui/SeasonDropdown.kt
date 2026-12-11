package com.vayunmathur.uniflix.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.style.TextOverflow
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.uniflix.domain.SeasonSummary

/**
 * Season picker: a dropdown button showing the current season, replacing the
 * row of numbered buttons that overflowed on long-running shows.
 */
@Composable
fun SeasonDropdown(
    seasons: List<SeasonSummary>,
    selectedSeason: Int,
    onSelect: (Int) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    // Season 0 (Specials) is a real season when TMDB reports it.
    val options = seasons
    val current = options.firstOrNull { it.seasonNumber == selectedSeason } ?: options.firstOrNull()
    fun seasonLabel(season: SeasonSummary): String =
        if (season.seasonNumber == 0) {
            season.name.ifBlank { "Specials" } + " · ${season.episodeCount} episodes"
        } else {
            "Season ${season.seasonNumber} · ${season.episodeCount} episodes"
        }
    Box {
        OutlinedButton(onClick = { expanded = true }) {
            Text(
                current?.let { seasonLabel(it) } ?: "Season",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { season ->
                DropdownMenuItem(
                    text = { Text(seasonLabel(season)) },
                    onClick = {
                        expanded = false
                        onSelect(season.seasonNumber)
                    },
                )
            }
        }
    }
}
