package com.vayunmathur.games.kart.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import com.vayunmathur.games.kart.domain.GamepadMapper
import com.vayunmathur.games.kart.domain.LanSanitizer
import com.vayunmathur.games.kart.domain.TvLobbySlot
import com.vayunmathur.games.kart.domain.TvSlotKind
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.sdk.controller.LobbyState

private val SLOT_COLORS =
    listOf(
        Color(0xFFE53935),
        Color(0xFF1E88E5),
        Color(0xFF43A047),
        Color(0xFFFB8C00),
    )

/**
 * 1–4 player TV lobby roster (`P1`–`P4`) showing connected hardware controllers,
 * `:games:hub` phone controllers, and open slots ready to join.
 */
@Composable
fun KartTvLobbySlots(
    lobby: LobbyState,
    modifier: Modifier = Modifier,
) {
    val slots = GamepadMapper.buildTvSlots(lobby.slots)
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        slots.chunked(2).forEach { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                pair.forEach { slot ->
                    TvSlotCard(slot = slot, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun TvSlotCard(
    slot: TvLobbySlot,
    modifier: Modifier = Modifier,
) {
    val accent = SLOT_COLORS[slot.slotIndex % SLOT_COLORS.size]
    val occupied = slot.kind != TvSlotKind.OPEN
    val shape = RoundedCornerShape(Spacing.sm)
    val bg =
        if (occupied) {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.30f)
        }
    val borderColor = if (occupied) accent else MaterialTheme.colorScheme.outlineVariant
    val controllerFallback = stringResource(R.string.tv_slot_controller, slot.slotIndex + 1)
    val driverFallback = stringResource(R.string.driver_you)
    val statusText =
        when (slot.kind) {
            TvSlotKind.PHONE ->
                stringResource(
                    R.string.tv_slot_phone,
                    LanSanitizer.sanitizeDisplayName(slot.displayName, fallback = driverFallback),
                )
            TvSlotKind.CONTROLLER ->
                LanSanitizer.sanitizeDisplayName(slot.displayName, fallback = controllerFallback)
            TvSlotKind.OPEN -> stringResource(R.string.tv_slot_open)
        }

    Row(
        modifier =
            modifier
                .background(bg, shape)
                .border(1.dp, borderColor, shape)
                .padding(horizontal = Spacing.sm, vertical = Spacing.xs),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
                Modifier
                    .background(accent, RoundedCornerShape(Spacing.xs))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.tv_slot_label, slot.slotIndex + 1),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = statusText,
            style = MaterialTheme.typography.bodySmall,
            color =
                if (occupied) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
