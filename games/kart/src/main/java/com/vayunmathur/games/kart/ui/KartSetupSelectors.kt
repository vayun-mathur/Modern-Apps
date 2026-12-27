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
import com.vayunmathur.games.kart.data.ARENAS
import com.vayunmathur.games.kart.data.CUPS
import com.vayunmathur.games.kart.data.CupTrophy
import com.vayunmathur.games.kart.data.GameMode
import com.vayunmathur.games.kart.data.KartCup
import com.vayunmathur.games.kart.data.KartProgress
import com.vayunmathur.games.kart.data.KartTrack
import com.vayunmathur.games.kart.data.SpeedClass
import com.vayunmathur.games.kart.domain.KartTimeFormat
import com.vayunmathur.games.kart.platform.KartGameActions
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text

private val LOBBY_MAP_WIDTH = 72.dp
private val LOBBY_MAP_HEIGHT = 36.dp
private val PILL_HEIGHT = 22.dp

/**
 * Lobby race-setup panel: Game Mode selector (Grand Prix / VS Race / Time Trials / Battle),
 * 4-Cup switcher with trophies/stars, 4-Track or 2-Arena picker, 5 Speed Classes (incl. Mirror &
 * 200cc), VS options, and Driving Assists + SFX toggle.
 */
@Composable
fun KartSetupSelectors(
    cup: KartCup,
    selectedTrack: KartTrack,
    speedClass: SpeedClass,
    progress: KartProgress,
    actions: KartGameActions,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        HeaderSummaryRow(cup = cup, selectedTrack = selectedTrack, speedClass = speedClass, progress = progress)
        ModeSelectorRow(activeMode = progress.gameMode, onSelect = actions::selectGameMode)

        if (progress.gameMode.isBattle) {
            SelectorRowLabel(stringResource(R.string.lobby_arena_label))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                ARENAS.forEach { arena ->
                    SelectorPill(
                        label = arena.name,
                        isSelected = arena.indexInCup == progress.selectedArena,
                        onClick = { actions.selectArena(arena.indexInCup) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        } else {
            CupSelectorRow(cup = cup, onSelect = actions::selectCup)
            SelectorRowLabel(stringResource(R.string.lobby_track_label))
            TrackGrid(cup = cup, selectedTrack = selectedTrack, onSelect = actions::selectTrack)
        }

        SpeedClassRow(speedClass = speedClass, onSelect = actions::selectSpeedClass)
        KartVsOptionsPanel(progress = progress, actions = actions)
    }
}

@Composable
private fun HeaderSummaryRow(
    cup: KartCup,
    selectedTrack: KartTrack,
    speedClass: SpeedClass,
    progress: KartProgress,
) {
    val cupRecord = progress.cupRecord(cup.id, speedClass)
    val ttBest = progress.timeTrialRecord(selectedTrack.id).bestTotalMs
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
            if (progress.racesWon > 0) {
                Text(
                    pluralStringResource(R.plurals.races_won, progress.racesWon, progress.racesWon),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (cupRecord.trophy != CupTrophy.NONE && !progress.gameMode.isBattle) {
                Text(
                    trophyLabel(cupRecord.trophy, cupRecord.stars),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (progress.gameMode == GameMode.TIME_TRIALS && ttBest > 0L) {
                Text(
                    stringResource(R.string.lobby_tt_best, KartTimeFormat.formatLapTime(ttBest)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        KartMinimap(
            track = selectedTrack,
            mirrored = speedClass.isMirrored && !selectedTrack.isArena,
            modifier = Modifier.width(LOBBY_MAP_WIDTH).height(LOBBY_MAP_HEIGHT),
        )
    }
}

@Composable
private fun ModeSelectorRow(
    activeMode: GameMode,
    onSelect: (GameMode) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        InlineRowLabel(stringResource(R.string.lobby_mode_label))
        val modes =
            listOf(
                GameMode.GRAND_PRIX to stringResource(R.string.mode_grand_prix),
                GameMode.VS_RACE to stringResource(R.string.mode_vs_race),
                GameMode.TIME_TRIALS to stringResource(R.string.mode_time_trials),
                GameMode.BALLOON_BATTLE to stringResource(R.string.mode_balloon_battle),
                GameMode.COIN_RUNNERS to stringResource(R.string.mode_coin_runners),
            )
        modes.forEach { (mode, label) ->
            SelectorPill(
                label = label,
                isSelected = mode == activeMode,
                onClick = { onSelect(mode) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun CupSelectorRow(
    cup: KartCup,
    onSelect: (Int) -> Unit,
) {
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
                onClick = { onSelect(item.id) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun SpeedClassRow(
    speedClass: SpeedClass,
    onSelect: (SpeedClass) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        InlineRowLabel(stringResource(R.string.lobby_speed_label))
        SpeedClass.entries.forEach { sc ->
            val label =
                if (sc.isMirrored) {
                    stringResource(R.string.speed_mirror)
                } else {
                    stringResource(R.string.speed_cc, sc.cc)
                }
            SelectorPill(
                label = label,
                isSelected = sc == speedClass,
                onClick = { onSelect(sc) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun trophyLabel(
    trophy: CupTrophy,
    stars: Int,
): String =
    when (trophy) {
        CupTrophy.GOLD -> stringResource(R.string.trophy_gold, "★".repeat(stars.coerceIn(0, 3)))
        CupTrophy.SILVER -> stringResource(R.string.trophy_silver)
        CupTrophy.BRONZE -> stringResource(R.string.trophy_bronze)
        CupTrophy.NONE -> ""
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
                .padding(horizontal = 4.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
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
