package com.vayunmathur.games.kart.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.kart.R
import com.vayunmathur.games.kart.data.AiDifficulty
import com.vayunmathur.games.kart.data.GameMode
import com.vayunmathur.games.kart.data.ItemRule
import com.vayunmathur.games.kart.data.KartProgress
import com.vayunmathur.games.kart.platform.KartGameActions
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text

private val OPTION_PILL_HEIGHT = 24.dp

/**
 * VS / Battle custom match rules (AI Difficulty, Item Rules, Race Count) and Driving Assists
 * (Auto-Accelerate, Smart Steering, Procedural SFX mute toggle).
 */
@Composable
fun KartVsOptionsPanel(
    progress: KartProgress,
    actions: KartGameActions,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        if (progress.gameMode == GameMode.VS_RACE || progress.gameMode.isBattle) {
            OptionRow(stringResource(R.string.lobby_ai_label)) {
                listOf(
                    AiDifficulty.EASY to stringResource(R.string.ai_easy),
                    AiDifficulty.NORMAL to stringResource(R.string.ai_normal),
                    AiDifficulty.HARD to stringResource(R.string.ai_hard),
                ).forEach { (diff, label) ->
                    OptionPill(
                        label = label,
                        isSelected = diff == progress.aiDifficulty,
                        onClick = { actions.selectAiDifficulty(diff) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            OptionRow(stringResource(R.string.lobby_items_label)) {
                listOf(
                    ItemRule.NORMAL to stringResource(R.string.items_normal),
                    ItemRule.FRANTIC to stringResource(R.string.items_frantic),
                    ItemRule.SHELLS_ONLY to stringResource(R.string.items_shells),
                    ItemRule.NO_ITEMS to stringResource(R.string.items_none),
                ).forEach { (rule, label) ->
                    OptionPill(
                        label = label,
                        isSelected = rule == progress.itemRule,
                        onClick = { actions.selectItemRule(rule) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            if (progress.gameMode == GameMode.VS_RACE) {
                OptionRow(stringResource(R.string.lobby_races_label)) {
                    listOf(1, 2, 3, 4).forEach { count ->
                        OptionPill(
                            label = count.toString(),
                            isSelected = count == progress.vsRaceCount,
                            onClick = { actions.selectVsRaceCount(count) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
        OptionRow(stringResource(R.string.lobby_assists_label)) {
            OptionPill(
                label = stringResource(R.string.assist_auto_gas),
                isSelected = progress.autoAccelerate,
                onClick = { actions.setAutoAccelerate(!progress.autoAccelerate) },
                modifier = Modifier.weight(1f),
            )
            OptionPill(
                label = stringResource(R.string.assist_smart_steer),
                isSelected = progress.smartSteering,
                onClick = { actions.setSmartSteering(!progress.smartSteering) },
                modifier = Modifier.weight(1f),
            )
            OptionPill(
                label = stringResource(if (progress.audioMuted) R.string.audio_sfx_muted else R.string.audio_sfx_on),
                isSelected = !progress.audioMuted,
                onClick = { actions.setAudioMuted(!progress.audioMuted) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun OptionRow(
    label: String,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        content()
    }
}

@Composable
private fun OptionPill(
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
                .heightIn(min = OPTION_PILL_HEIGHT)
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
