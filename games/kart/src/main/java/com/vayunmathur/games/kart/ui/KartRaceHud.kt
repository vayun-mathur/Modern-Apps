package com.vayunmathur.games.kart.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.kart.R
import com.vayunmathur.games.kart.data.GameMode
import com.vayunmathur.games.kart.data.KartItem
import com.vayunmathur.games.kart.domain.KartMinimapMath
import com.vayunmathur.games.kart.domain.KartRules
import com.vayunmathur.games.kart.domain.KartTimeFormat
import com.vayunmathur.games.kart.domain.LanSanitizer
import com.vayunmathur.games.kart.platform.KartHudTelemetry
import com.vayunmathur.games.kart.platform.RacePhase
import com.vayunmathur.library.ui.ExpandVisibility
import com.vayunmathur.library.ui.LinearProgressIndicator
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import kotlin.math.roundToInt

private val HUD_MAP_SIZE = 64.dp
private const val MAX_VISIBLE_STANDINGS = 4

/**
 * Live MK8D race & battle telemetry HUD: position badge (`1st..8th`), lap or battle timer,
 * coins / balloons counter, Double Item Slots, [KartHudSpeedGauge], mechanic badges
 * (Glide / Mag-Track / Draft), wrong-way warning, mirrored minimap, and compact standings.
 */
@Composable
fun KartRaceHud(
    phase: RacePhase.Racing,
    modifier: Modifier = Modifier,
) {
    val telemetry = phase.telemetry
    val localId = telemetry.localPlayerId ?: phase.order.firstOrNull { !it.startsWith("ai-") }
    val localPlace = (localId?.let { phase.order.indexOf(it) }?.takeIf { it >= 0 } ?: 0) + 1
    val track = KartRules.courseById(telemetry.trackId)
    val positions =
        telemetry.kartPositions.ifEmpty {
            phase.order.associateWith { id ->
                KartMinimapMath.pointAtProgress(track, phase.lapProgress[id] ?: 0f, mirrored = telemetry.isMirrored)
            }
        }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        HudTopHeaderRow(phase = phase, place = localPlace, telemetry = telemetry)
        HudSecondaryStrip(telemetry = telemetry, lastLapMs = phase.lastLapMs, bestLapMs = phase.bestLapMs)
        ExpandVisibility(visible = telemetry.wrongWay) { WrongWayBanner() }
        KartHudSpeedGauge(telemetry = telemetry)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StandingsColumn(phase = phase, localId = localId, modifier = Modifier.weight(1f))
            KartMinimap(
                track = track,
                kartPositions = positions,
                order = phase.order,
                localPlayerId = localId,
                mirrored = telemetry.isMirrored,
                modifier = Modifier.width(HUD_MAP_SIZE).height(HUD_MAP_SIZE),
            )
        }
    }
}

@Composable
private fun HudTopHeaderRow(
    phase: RacePhase.Racing,
    place: Int,
    telemetry: KartHudTelemetry,
) {
    val totalLaps = phase.totalLaps.coerceAtLeast(1)
    val currentLap = (phase.playerLap + 1).coerceIn(1, totalLaps)
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!telemetry.placementHidden) {
            Box(
                Modifier
                    .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(Spacing.sm))
                    .padding(horizontal = Spacing.sm, vertical = Spacing.xs),
            ) {
                Text(
                    ordinalPlace(place),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else {
            Box(Modifier.width(1.dp))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val headingText =
                if (telemetry.gameMode.isBattle) {
                    stringResource(R.string.battle_timer, KartTimeFormat.formatRaceTimer(telemetry.battleTimeLeftMs))
                } else {
                    stringResource(R.string.race_lap, currentLap, totalLaps)
                }
            Text(
                headingText,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier =
                    Modifier.semantics {
                        heading()
                        liveRegion = LiveRegionMode.Polite
                    },
            )
            Text(
                stringResource(R.string.race_timer, KartTimeFormat.formatRaceTimer(telemetry.elapsedRaceMs)),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        DoubleItemBadge(telemetry.heldItem, telemetry.itemCharges, telemetry.secondaryItem)
    }
}

@Composable
private fun HudSecondaryStrip(
    telemetry: KartHudTelemetry,
    lastLapMs: Long?,
    bestLapMs: Long?,
) {
    val lastLap = lastLapMs?.let(KartTimeFormat::formatLapTime)
    val bestLap = bestLapMs?.let(KartTimeFormat::formatLapTime)
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val resourceBadge =
            when (telemetry.gameMode) {
                GameMode.BALLOON_BATTLE ->
                    stringResource(R.string.hud_balloons, telemetry.balloons, telemetry.battleScore)
                GameMode.COIN_RUNNERS ->
                    stringResource(R.string.hud_coin_runners, telemetry.coins)
                else -> stringResource(R.string.hud_coins, telemetry.coins.coerceIn(0, 10))
            }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
            Text(
                resourceBadge,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (telemetry.isGliding) StatusTag(stringResource(R.string.hud_gliding))
            if (telemetry.inMagZone) StatusTag(stringResource(R.string.hud_mag_track))
            if (telemetry.isDrafting) StatusTag(stringResource(R.string.hud_drafting))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
            if (lastLap != null) {
                Text(
                    stringResource(R.string.race_last_lap, lastLap),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (bestLap != null) {
                Text(
                    stringResource(R.string.race_best_lap, bestLap),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (telemetry.seriesRaceCount > 1 && !telemetry.gameMode.isBattle) {
                Text(
                    stringResource(
                        R.string.series_race_counter,
                        telemetry.seriesRaceIndex + 1,
                        telemetry.seriesRaceCount,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun StatusTag(text: String) {
    Box(
        Modifier
            .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(Spacing.xs))
            .padding(horizontal = 4.dp, vertical = 1.dp),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DoubleItemBadge(
    primary: KartItem,
    charges: Int,
    secondary: KartItem,
) {
    val bg =
        if (primary ==
            KartItem.NONE
        ) {
            MaterialTheme.colorScheme.surfaceVariant
        } else {
            MaterialTheme.colorScheme.tertiaryContainer
        }
    val fg =
        if (primary ==
            KartItem.NONE
        ) {
            MaterialTheme.colorScheme.onSurfaceVariant
        } else {
            MaterialTheme.colorScheme.onTertiaryContainer
        }
    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Box(
            Modifier
                .background(
                    bg,
                    RoundedCornerShape(Spacing.sm),
                ).padding(horizontal = Spacing.sm, vertical = Spacing.xs),
        ) {
            val base = stringResource(itemStringRes(primary))
            val label = if (charges > 1) "$base ×$charges" else base
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (secondary != KartItem.NONE) {
            Text(
                stringResource(R.string.hud_next_item, stringResource(itemStringRes(secondary))),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun WrongWayBanner() {
    Box(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(Spacing.xs))
            .padding(horizontal = Spacing.sm, vertical = Spacing.xs),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            stringResource(R.string.race_wrong_way),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onErrorContainer,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
        )
    }
}

@Composable
private fun StandingsColumn(
    phase: RacePhase.Racing,
    localId: String?,
    modifier: Modifier = Modifier,
) {
    val visible =
        buildList {
            phase.order.forEachIndexed { idx, id ->
                if (idx < MAX_VISIBLE_STANDINGS || id == localId) add(idx to id)
            }
        }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(1.dp)) {
        visible.forEach { (place, id) ->
            val rawProgress = phase.lapProgress[id] ?: 0f
            val progress = if (rawProgress.isFinite()) rawProgress.coerceIn(0f, 1f) else 0f
            val percent = (progress * 100f).roundToInt().coerceIn(0, 100)
            val progressState = stringResource(R.string.race_lap_percent, percent)
            Row(
                Modifier.fillMaxWidth().semantics(mergeDescendants = true) { stateDescription = progressState },
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.race_place, place + 1, driverDisplayName(id, phase.names)),
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(0.45f),
                )
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.weight(0.55f).clearAndSetSemantics {},
                )
            }
        }
    }
}

@Composable
private fun ordinalPlace(place: Int): String =
    when (place) {
        1 -> stringResource(R.string.place_1st)
        2 -> stringResource(R.string.place_2nd)
        3 -> stringResource(R.string.place_3rd)
        else -> stringResource(R.string.place_nth, place)
    }

@Composable
private fun driverDisplayName(
    id: String,
    names: Map<String, String>,
): String =
    if (id.startsWith("ai-")) {
        stringResource(R.string.driver_rival, id.removePrefix("ai-"))
    } else {
        val fallback = stringResource(R.string.driver_you)
        names[id]?.let { LanSanitizer.sanitizeDisplayName(it, fallback = fallback) } ?: fallback
    }
