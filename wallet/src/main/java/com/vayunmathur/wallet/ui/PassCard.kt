package com.vayunmathur.wallet.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.IconStar
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.ListItemDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.data.Pass
import com.vayunmathur.wallet.domain.PassCountdown
import com.vayunmathur.wallet.domain.computePassCountdown
import com.vayunmathur.wallet.domain.isExpired
import com.vayunmathur.wallet.domain.parseRgbColor
import com.vayunmathur.wallet.platform.PassListActions
import com.vayunmathur.wallet.platform.PassListUiState

/** One stored pass card with accent colour bar, pin indicator, primary fields, and countdown pill. */
@Composable
fun PassCard(
    pass: Pass,
    state: PassListUiState,
    actions: PassListActions,
) {
    val expired = isExpired(pass.expirationDate, state.nowMs)
    val isSelected = pass.id == state.selectedPassId
    val primary = remember(pass.id, pass.primaryFieldsJson) { actions.decodeFields(pass.primaryFieldsJson) }
    val countdown =
        remember(pass.relevantDate, pass.expirationDate, state.nowMs) {
            computePassCountdown(pass.relevantDate, pass.expirationDate, state.nowMs)
        }
    val accentColor = remember(pass.backgroundColor) { parseRgbColor(pass.backgroundColor) }
    val cardColors =
        if (isSelected) {
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
        } else {
            CardDefaults.cardColors()
        }
    Card(
        onClick = { actions.onPassClick(pass) },
        colors = cardColors,
        modifier =
            Modifier
                .alpha(if (expired) 0.55f else 1f)
                .semantics { selected = isSelected },
    ) {
        ListItem(
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            leadingContent =
                if (accentColor != null) {
                    {
                        Box(
                            Modifier
                                .width(6.dp)
                                .height(40.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(Color(accentColor)),
                        )
                    }
                } else {
                    null
                },
            headlineContent = {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (pass.isPinned) IconStar(Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(pass.logoText.ifBlank { pass.description }.ifBlank { pass.organizationName })
                }
            },
            supportingContent = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(pass.organizationName)
                    if (primary.isNotEmpty()) {
                        Text(
                            primary.joinToString(" · ") { field ->
                                listOf(field.label, field.value).filter { it.isNotBlank() }.joinToString(": ")
                            },
                        )
                    }
                    if (countdown != null) CountdownPill(countdown)
                }
            },
        )
    }
}

@Composable
private fun CountdownPill(countdown: PassCountdown) {
    val (label, container, content) =
        when (countdown) {
            PassCountdown.Expired ->
                Triple(
                    stringResource(R.string.pass_expired),
                    MaterialTheme.colorScheme.errorContainer,
                    MaterialTheme.colorScheme.onErrorContainer,
                )
            PassCountdown.Today ->
                Triple(
                    stringResource(R.string.countdown_today),
                    MaterialTheme.colorScheme.primaryContainer,
                    MaterialTheme.colorScheme.onPrimaryContainer,
                )
            PassCountdown.Tomorrow ->
                Triple(
                    stringResource(R.string.countdown_tomorrow),
                    MaterialTheme.colorScheme.tertiaryContainer,
                    MaterialTheme.colorScheme.onTertiaryContainer,
                )
            is PassCountdown.InDays ->
                Triple(
                    stringResource(R.string.countdown_in_days, countdown.days),
                    MaterialTheme.colorScheme.surfaceVariant,
                    MaterialTheme.colorScheme.onSurfaceVariant,
                )
        }
    Surface(
        color = container,
        contentColor = content,
        shape = RoundedCornerShape(6.dp),
        modifier = Modifier.padding(top = 2.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}
