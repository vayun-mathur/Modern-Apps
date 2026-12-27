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
import androidx.compose.ui.graphics.Color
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

private val HUD_MAP_SIZE = 84.dp
private val DRIFT_BLUE = Color(0xFF29B6F6)
private val DRIFT_ORANGE = Color(0xFFFF9800)
private val STAR_GOLD = Color(0xFFFFD54F)
private val BOOST_FLAME = Color(0xFFFF5722)

/**
 * Live race telemetry HUD: position badge (`1st`/`2nd`/`3rd`/`4th`), lap counter,
 * race timer, speedometer + drift-charge/boost gauge, held-item badge, wrong-way
 * warning, compact 2D minimap, and per-kart standings rows.
 */
@Composable
fun KartRaceHud(
    phase: RacePhase.Racing,
    modifier: Modifier = Modifier,
) {
    val telemetry = phase.telemetry
    val localId = telemetry.localPlayerId ?: phase.order.firstOrNull { !it.startsWith("ai-") }
    val localPlace = (localId?.let { phase.order.indexOf(it) }?.takeIf { it >= 0 } ?: 0) + 1
    val track = KartRules.trackById(telemetry.trackId)
    val positions =
        telemetry.kartPositions.ifEmpty {
            phase.order.associateWith { id ->
                KartMinimapMath.pointAtProgress(track, phase.lapProgress[id] ?: 0f)
            }
        }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        HudTopHeaderRow(phase = phase, place = localPlace, telemetry = telemetry)
        ExpandVisibility(visible = telemetry.wrongWay) {
            WrongWayBanner()
        }
        SpeedAndDriftRow(telemetry = telemetry)
        LapTimesRow(lastLapMs = phase.lastLapMs, bestLapMs = phase.bestLapMs)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StandingsColumn(
                phase = phase,
                modifier = Modifier.weight(1f),
            )
            KartMinimap(
                track = track,
                kartPositions = positions,
                order = phase.order,
                localPlayerId = localId,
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
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                stringResource(R.string.race_lap, currentLap, totalLaps),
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
        HeldItemChip(item = telemetry.heldItem)
    }
}

@Composable
private fun HeldItemChip(item: KartItem) {
    val bg =
        if (item ==
            KartItem.NONE
        ) {
            MaterialTheme.colorScheme.surfaceVariant
        } else {
            MaterialTheme.colorScheme.tertiaryContainer
        }
    val fg =
        if (item ==
            KartItem.NONE
        ) {
            MaterialTheme.colorScheme.onSurfaceVariant
        } else {
            MaterialTheme.colorScheme.onTertiaryContainer
        }
    Box(
        Modifier.background(bg, RoundedCornerShape(Spacing.sm)).padding(horizontal = Spacing.sm, vertical = Spacing.xs),
    ) {
        Text(
            itemLabel(item),
            style = MaterialTheme.typography.labelMedium,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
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
private fun SpeedAndDriftRow(telemetry: KartHudTelemetry) {
    val gaugeProgress =
        if (telemetry.isStarActive || telemetry.isBoosting) 1f else telemetry.driftCharge.coerceIn(0f, 1f)
    val gaugeColor =
        when {
            telemetry.isStarActive -> STAR_GOLD
            telemetry.isBoosting -> BOOST_FLAME
            telemetry.driftTier >= 2 -> DRIFT_ORANGE
            telemetry.driftTier == 1 -> DRIFT_BLUE
            else -> MaterialTheme.colorScheme.primary
        }
    val statusText =
        when {
            telemetry.isStarActive -> stringResource(R.string.hud_star_active)
            telemetry.isBoosting -> stringResource(R.string.hud_boost_active)
            else -> stringResource(R.string.hud_drift_charge)
        }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.race_speed_kmh, telemetry.speedKmh.coerceAtLeast(0)),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        LinearProgressIndicator(progress = {
            gaugeProgress
        }, color = gaugeColor, modifier = Modifier.weight(1f).clearAndSetSemantics {})
        Text(
            statusText,
            style = MaterialTheme.typography.labelSmall,
            color = gaugeColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LapTimesRow(
    lastLapMs: Long?,
    bestLapMs: Long?,
) {
    val lastLap = lastLapMs?.let(KartTimeFormat::formatLapTime)
    val bestLap = bestLapMs?.let(KartTimeFormat::formatLapTime)
    ExpandVisibility(visible = lastLap != null || bestLap != null) {
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.lg), verticalAlignment = Alignment.CenterVertically) {
            if (lastLap != null) {
                Text(
                    stringResource(R.string.race_last_lap, lastLap),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
            if (bestLap != null) {
                Text(
                    stringResource(R.string.race_best_lap, bestLap),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
        }
    }
}

@Composable
private fun StandingsColumn(
    phase: RacePhase.Racing,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        phase.order.forEachIndexed { place, id ->
            val rawProgress = phase.lapProgress[id] ?: 0f
            val progress = if (rawProgress.isFinite()) rawProgress.coerceIn(0f, 1f) else 0f
            val percent = (progress * 100f).roundToInt().coerceIn(0, 100)
            val progressState = stringResource(R.string.race_lap_percent, percent)
            Row(
                Modifier
                    .fillMaxWidth()
                    .semantics(mergeDescendants = true) {
                        stateDescription = progressState
                    },
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.race_place, place + 1, driverDisplayName(id, phase.names)),
                    style = MaterialTheme.typography.bodySmall,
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
private fun itemLabel(item: KartItem): String =
    when (item) {
        KartItem.NONE -> stringResource(R.string.item_none)
        KartItem.MUSHROOM -> stringResource(R.string.item_mushroom)
        KartItem.GREEN_SHELL -> stringResource(R.string.item_green_shell)
        KartItem.RED_SHELL -> stringResource(R.string.item_red_shell)
        KartItem.BANANA -> stringResource(R.string.item_banana)
        KartItem.STAR -> stringResource(R.string.item_star)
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
