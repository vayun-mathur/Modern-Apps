package com.vayunmathur.appstore.ui.tv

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
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.vayunmathur.appstore.R
import com.vayunmathur.appstore.domain.ClassifiedPermission
import com.vayunmathur.appstore.domain.PermissionCatalog
import com.vayunmathur.appstore.domain.PermissionGroup
import com.vayunmathur.appstore.domain.PermissionTier
import com.vayunmathur.appstore.ui.labelRes
import com.vayunmathur.library.tv.TvBadge

/**
 * Categorized permission breakdown for the Android TV app detail page.
 *
 * Mirrors the phone breakdown using 10-foot TV typography and [TvBadge] tier pills
 * so sensitive user-data permissions stand out clearly from routine plumbing.
 */
@Composable
fun TvStorePermissionsSection(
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
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = stringResource(R.string.detail_permissions),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { heading() },
        )
        groups.forEach { group ->
            TvPermissionTierBlock(group = group)
        }
    }
}

@Composable
private fun TvPermissionTierBlock(group: PermissionGroup) {
    val scheme = MaterialTheme.colorScheme
    val (container, content) =
        when (group.tier) {
            PermissionTier.USER_DATA -> scheme.errorContainer to scheme.onErrorContainer
            PermissionTier.CAPABILITY -> scheme.secondaryContainer to scheme.onSecondaryContainer
            PermissionTier.NO_USER_DATA, PermissionTier.OTHER -> scheme.surfaceVariant to scheme.onSurfaceVariant
        }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        TvBadge(
            text = stringResource(group.tier.labelRes()),
            container = container,
            content = content,
        )
        group.permissions.forEach { entry ->
            TvPermissionItemRow(entry = entry)
        }
    }
}

@Composable
private fun TvPermissionItemRow(entry: ClassifiedPermission) {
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
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (muted) FontWeight.Normal else FontWeight.Medium,
            color = if (muted) scheme.onSurfaceVariant else scheme.onSurface,
        )
        Text(
            text = description,
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurfaceVariant,
        )
        Text(
            text = entry.displayCode,
            style = MaterialTheme.typography.labelMedium,
            fontFamily = FontFamily.Monospace,
            color = scheme.onSurfaceVariant.copy(alpha = TV_CODE_ALPHA),
        )
    }
}

private const val TV_CODE_ALPHA = 0.72f
