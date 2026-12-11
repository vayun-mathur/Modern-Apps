package com.vayunmathur.uniflix.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.IconArrowDownward
import com.vayunmathur.library.ui.IconArrowUpward
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconRefresh
import com.vayunmathur.library.ui.IconStar
import com.vayunmathur.library.ui.IconStarBorder
import com.vayunmathur.library.ui.IconWarning
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Switch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.uniflix.R
import com.vayunmathur.uniflix.domain.AddonKind
import com.vayunmathur.uniflix.platform.AddonRow
import com.vayunmathur.uniflix.platform.isAddonSignedIn

/** One installed addon: identity, toggles, ordering, health, and actions. */
@Composable
fun AddonCard(
    row: AddonRow,
    onToggle: () -> Unit,
    onSetDefault: () -> Unit,
    onClearDefault: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit,
    onRefresh: () -> Unit,
    onOpenDetail: () -> Unit,
) {
    val entity = row.entity
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        entity.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (entity.version.isNotBlank()) {
                        Text(
                            stringResource(R.string.version_prefix, entity.version),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (entity.kind == AddonKind.JS) {
                        Text(
                            stringResource(if (isAddonSignedIn(entity.configJson)) R.string.signed_in else R.string.not_signed_in),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                val defaultLabel = stringResource(
                    if (row.isDefault) R.string.clear_default_addon else R.string.set_as_default_addon,
                )
                val defaultState = stringResource(
                    if (row.isDefault) R.string.default_addon else R.string.not_default_addon,
                )
                IconButton(
                    onClick = { if (row.isDefault) onClearDefault() else onSetDefault() },
                    modifier = Modifier.semantics {
                        contentDescription = defaultLabel
                        stateDescription = defaultState
                        selected = row.isDefault
                    },
                ) {
                    if (row.isDefault) IconStar() else IconStarBorder()
                }
                val enableLabel = stringResource(R.string.enable_addon_named, entity.name)
                Switch(
                    checked = entity.enabled,
                    onCheckedChange = { onToggle() },
                    modifier = Modifier.semantics { contentDescription = enableLabel },
                )
            }
            entity.lastError?.let { error ->
                TextButton(onClick = onOpenDetail, modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconWarning()
                        Text(
                            error,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                                .semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                }
            }
            val moveUpLabel = stringResource(R.string.move_addon_up, entity.name)
            val moveDownLabel = stringResource(R.string.move_addon_down, entity.name)
            val refreshLabel = stringResource(R.string.refresh_addon_named, entity.name)
            val removeLabel = stringResource(R.string.remove_addon_named, entity.name)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onMoveUp,
                    modifier = Modifier.semantics { contentDescription = moveUpLabel },
                ) { IconArrowUpward() }
                IconButton(
                    onClick = onMoveDown,
                    modifier = Modifier.semantics { contentDescription = moveDownLabel },
                ) { IconArrowDownward() }
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier.semantics { contentDescription = refreshLabel },
                ) { IconRefresh() }
                IconButton(
                    onClick = onRemove,
                    modifier = Modifier.semantics { contentDescription = removeLabel },
                ) { IconDelete() }
                TextButton(onClick = onOpenDetail) {
                    Text(
                        stringResource(R.string.details),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
