package com.vayunmathur.appstore.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.appstore.R
import com.vayunmathur.appstore.domain.ClassifiedPermission
import com.vayunmathur.appstore.domain.PermissionCatalog
import com.vayunmathur.appstore.domain.PermissionGroup
import com.vayunmathur.appstore.domain.PermissionTier
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text

/**
 * Categorized permission breakdown for the phone/tablet app detail page.
 *
 * Groups raw Android manifest constants by sensitivity tier (`Accesses user data`
 * first, `Device & network` second, `No user data` plumbing and unrecognized
 * custom permissions last) with plain-English titles, short descriptions, and
 * the raw manifest constant in muted monospace for power users.
 */
@Composable
fun AppPermissionsSection(
    permissions: List<String>,
    modifier: Modifier = Modifier,
) {
    val resources = LocalResources.current
    val groups =
        remember(permissions, resources) {
            PermissionCatalog.groupByTier(permissions) { entry ->
                val titleRes = entry.kind.labelRes().titleRes
                if (titleRes != null) resources.getString(titleRes) else entry.defaultTitle
            }
        }
    if (groups.isEmpty()) return

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(R.string.detail_permissions),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.semantics { heading() },
        )
        groups.forEach { group ->
            PermissionTierBlock(group = group)
        }
    }
}

@Composable
private fun PermissionTierBlock(group: PermissionGroup) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PermissionTierBadge(tier = group.tier)
        group.permissions.forEach { entry ->
            PermissionItemRow(entry = entry)
        }
    }
}

@Composable
private fun PermissionTierBadge(tier: PermissionTier) {
    val scheme = MaterialTheme.colorScheme
    val (container, content) =
        when (tier) {
            PermissionTier.USER_DATA -> scheme.errorContainer to scheme.onErrorContainer
            PermissionTier.CAPABILITY -> scheme.secondaryContainer to scheme.onSecondaryContainer
            PermissionTier.NO_USER_DATA, PermissionTier.OTHER -> scheme.surfaceVariant to scheme.onSurfaceVariant
        }
    Card(
        colors = CardDefaults.cardColors(containerColor = container, contentColor = content),
    ) {
        Text(
            text = stringResource(tier.labelRes()),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun PermissionItemRow(entry: ClassifiedPermission) {
    val labels = entry.kind.labelRes()
    val title = labels.titleRes?.let { stringResource(it) } ?: entry.defaultTitle
    val description = stringResource(labels.descriptionRes)
    val muted = entry.tier == PermissionTier.NO_USER_DATA
    val scheme = MaterialTheme.colorScheme

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(start = 4.dp)
                .semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (muted) FontWeight.Normal else FontWeight.Medium,
            color = if (muted) scheme.onSurfaceVariant else scheme.onSurface,
        )
        Text(
            text = description,
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
        )
        Text(
            text = entry.displayCode,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            color = scheme.onSurfaceVariant.copy(alpha = CODE_ALPHA),
        )
    }
}

private const val CODE_ALPHA = 0.72f
