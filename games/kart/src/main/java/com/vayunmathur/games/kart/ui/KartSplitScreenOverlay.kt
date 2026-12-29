package com.vayunmathur.games.kart.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.kart.R
import com.vayunmathur.games.kart.data.KartItem
import com.vayunmathur.games.kart.domain.KartMinimapMath
import com.vayunmathur.games.kart.domain.KartRules
import com.vayunmathur.games.kart.domain.LanSanitizer
import com.vayunmathur.games.kart.platform.PlayerQuadTelemetry
import com.vayunmathur.games.kart.platform.RacePhase
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text

private val QUAD_COLORS =
    listOf(
        Color(0xFFE53935),
        Color(0xFF1E88E5),
        Color(0xFF43A047),
        Color(0xFFFB8C00),
    )
private val SCRIM = Color(0xAA10131A)
private val DIVIDER_COLOR = Color(0xFF17191F)
private val STANDINGS_MAP_SIZE = 72.dp
private const val MAX_STANDINGS_ROWS = 4

/**
 * Per-quadrant HUD overlay aligned 1:1 with the Rust `split_screen` viewports:
 * - 2P: top/bottom horizontal split
 * - 3P: 2×2 grid with live Race Standings + Track Minimap in the 4th quadrant
 * - 4P: 2×2 grid (`P1` top-left, `P2` top-right, `P3` bottom-left, `P4` bottom-right)
 */
@Composable
fun KartSplitScreenOverlay(
    phase: RacePhase.Racing,
    modifier: Modifier = Modifier,
) {
    val players = phase.humanPlayers.take(4)
    if (players.size == 2) {
        Column(modifier = modifier.fillMaxSize()) {
            QuadHudPane(player = players[0], modifier = Modifier.fillMaxWidth().weight(1f))
            Box(Modifier.fillMaxWidth().height(2.dp).background(DIVIDER_COLOR))
            QuadHudPane(player = players[1], modifier = Modifier.fillMaxWidth().weight(1f))
        }
        return
    }
    Column(modifier = modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().weight(1f)) {
            players.getOrNull(0)?.let {
                QuadHudPane(player = it, modifier = Modifier.weight(1f).fillMaxHeight())
            }
            Box(Modifier.width(2.dp).fillMaxHeight().background(DIVIDER_COLOR))
            players.getOrNull(1)?.let {
                QuadHudPane(player = it, modifier = Modifier.weight(1f).fillMaxHeight())
            }
        }
        Box(Modifier.fillMaxWidth().height(2.dp).background(DIVIDER_COLOR))
        Row(Modifier.fillMaxWidth().weight(1f)) {
            players.getOrNull(2)?.let {
                QuadHudPane(player = it, modifier = Modifier.weight(1f).fillMaxHeight())
            }
            Box(Modifier.width(2.dp).fillMaxHeight().background(DIVIDER_COLOR))
            val p4 = players.getOrNull(3)
            if (p4 != null) {
                QuadHudPane(player = p4, modifier = Modifier.weight(1f).fillMaxHeight())
            } else {
                ThirdPlayerSummaryQuadrant(phase = phase, modifier = Modifier.weight(1f).fillMaxHeight())
            }
        }
    }
}

@Composable
private fun QuadHudPane(
    player: PlayerQuadTelemetry,
    modifier: Modifier = Modifier,
) {
    val accent = QUAD_COLORS[player.slotIndex % QUAD_COLORS.size]
    val totalLaps = player.totalLaps.coerceAtLeast(1)
    val currentLap = (player.lap + 1).coerceIn(1, totalLaps)
    Box(
        modifier = modifier.padding(Spacing.xs),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
        ) {
            Column(
                modifier = Modifier.background(SCRIM, RoundedCornerShape(Spacing.xs)).padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .background(accent, RoundedCornerShape(4.dp))
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    ) {
                        Text(
                            stringResource(R.string.tv_slot_label, player.slotIndex + 1),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                        )
                    }
                    if (!player.placementHidden) {
                        Text(
                            splitOrdinal(player.place),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                        )
                    }
                }
                Text(
                    if (player.finished) {
                        stringResource(R.string.split_finish_rank, splitOrdinal(player.place))
                    } else {
                        stringResource(R.string.race_lap, currentLap, totalLaps)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.90f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Column(
                modifier = Modifier.background(SCRIM, RoundedCornerShape(Spacing.xs)).padding(6.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                val baseItem = stringResource(itemStringRes(player.heldItem))
                val itemLabel = if (player.itemCharges > 1) "$baseItem ×${player.itemCharges}" else baseItem
                Text(
                    itemLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (player.secondaryItem != KartItem.NONE) {
                    Text(
                        stringResource(R.string.hud_next_item, stringResource(itemStringRes(player.secondaryItem))),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    stringResource(R.string.hud_coins, player.coins.coerceIn(0, 10)),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFFFD54F),
                    maxLines = 1,
                )
            }
        }
        if (player.wrongWay) {
            Box(
                modifier =
                    Modifier
                        .align(Alignment.Center)
                        .background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(Spacing.xs))
                        .padding(horizontal = Spacing.sm, vertical = Spacing.xs),
            ) {
                Text(
                    stringResource(R.string.race_wrong_way),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    maxLines = 1,
                )
            }
        }
        if (player.driftTier > 0) {
            val sparkColor =
                when (player.driftTier) {
                    1 -> Color(0xFF29B6F6)
                    2 -> Color(0xFFFF9800)
                    else -> Color(0xFFCE93D8)
                }
            Box(
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .background(SCRIM, RoundedCornerShape(Spacing.xs))
                        .border(1.dp, sparkColor, RoundedCornerShape(Spacing.xs))
                        .padding(horizontal = Spacing.sm, vertical = 2.dp),
            ) {
                Text(
                    if (player.driftTier >= 3) {
                        stringResource(R.string.hud_ultra_drift)
                    } else {
                        stringResource(R.string.hud_drift_charge)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = sparkColor,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun ThirdPlayerSummaryQuadrant(
    phase: RacePhase.Racing,
    modifier: Modifier = Modifier,
) {
    val track = KartRules.courseById(phase.telemetry.trackId)
    val positions =
        phase.telemetry.kartPositions.ifEmpty {
            phase.order.associateWith { id ->
                KartMinimapMath.pointAtProgress(
                    track,
                    phase.lapProgress[id] ?: 0f,
                    mirrored = phase.telemetry.isMirrored,
                )
            }
        }
    val fallback = stringResource(R.string.driver_you)
    Row(
        modifier =
            modifier
                .background(DIVIDER_COLOR)
                .padding(Spacing.md),
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                stringResource(R.string.split_standings_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
            )
            phase.order.take(MAX_STANDINGS_ROWS).forEachIndexed { idx, id ->
                val label =
                    if (id.startsWith("ai-")) {
                        stringResource(R.string.driver_rival, id.removePrefix("ai-"))
                    } else {
                        phase.names[id]?.let { LanSanitizer.sanitizeDisplayName(it, fallback = fallback) } ?: fallback
                    }
                Text(
                    stringResource(R.string.race_place, idx + 1, label),
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        KartMinimap(
            track = track,
            kartPositions = positions,
            order = phase.order,
            localPlayerId = phase.telemetry.localPlayerId,
            mirrored = phase.telemetry.isMirrored,
            modifier = Modifier.width(STANDINGS_MAP_SIZE).height(STANDINGS_MAP_SIZE),
        )
    }
}

@Composable
private fun splitOrdinal(place: Int): String =
    when (place) {
        1 -> stringResource(R.string.place_1st)
        2 -> stringResource(R.string.place_2nd)
        3 -> stringResource(R.string.place_3rd)
        else -> stringResource(R.string.place_nth, place)
    }
