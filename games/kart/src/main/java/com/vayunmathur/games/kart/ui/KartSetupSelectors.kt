package com.vayunmathur.games.kart.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.kart.R
import com.vayunmathur.games.kart.data.CUPS
import com.vayunmathur.games.kart.data.KartCup
import com.vayunmathur.games.kart.data.KartTrack
import com.vayunmathur.games.kart.data.SpeedClass
import com.vayunmathur.games.kart.platform.KartGameActions
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text

private val LOBBY_MAP_WIDTH = 84.dp
private val LOBBY_MAP_HEIGHT = 42.dp
private val PILL_HEIGHT = 24.dp

/**
 * Lobby race-setup panel: cup summary + minimap preview, cup switcher, 4-track
 * grid, and `50cc` / `100cc` / `150cc` speed-class selector.
 */
@Composable
fun KartSetupSelectors(
    cup: KartCup,
    selectedTrack: KartTrack,
    speedClass: SpeedClass,
    racesWon: Int,
    actions: KartGameActions,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    pluralStringResource(R.plurals.cup_tracks, cup.trackCount, cup.trackCount),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
                if (racesWon > 0) {
                    Text(
                        pluralStringResource(R.plurals.races_won, racesWon, racesWon),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            KartMinimap(
                track = selectedTrack,
                modifier = Modifier.width(LOBBY_MAP_WIDTH).height(LOBBY_MAP_HEIGHT),
            )
        }

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            InlineRowLabel(stringResource(R.string.lobby_cup_label))
            CUPS.forEach { item ->
                SelectorPill(
                    label = item.shortName,
                    isSelected = item.id == cup.id,
                    onClick = { actions.selectCup(item.id) },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        SelectorRowLabel(stringResource(R.string.lobby_track_label))
        TrackGrid(cup = cup, selectedTrack = selectedTrack, onSelect = actions::selectTrack)

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            InlineRowLabel(stringResource(R.string.lobby_speed_label))
            SpeedClass.entries.forEach { sc ->
                SelectorPill(
                    label = stringResource(R.string.speed_cc, sc.cc),
                    isSelected = sc == speedClass,
                    onClick = { actions.selectSpeedClass(sc) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun InlineRowLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun SelectorRowLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun SelectorPill(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(Spacing.sm)
    val bg =
        if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
        }
    val fg =
        if (isSelected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }
    val borderColor =
        if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Box(
        modifier =
            modifier
                .heightIn(min = PILL_HEIGHT)
                .clip(shape)
                .background(bg, shape)
                .border(1.dp, borderColor, shape)
                .semantics { selected = isSelected }
                .clickable(role = Role.Tab, onClick = onClick)
                .padding(horizontal = Spacing.xs, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TrackGrid(
    cup: KartCup,
    selectedTrack: KartTrack,
    onSelect: (Int) -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        cup.tracks.chunked(2).forEach { rowTracks ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                rowTracks.forEach { track ->
                    SelectorPill(
                        label = track.name,
                        isSelected = track.id == selectedTrack.id,
                        onClick = { onSelect(track.indexInCup) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}
