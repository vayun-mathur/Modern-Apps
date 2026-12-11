package com.vayunmathur.web.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconNavigation
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.web.R
import com.vayunmathur.web.data.SitePermission
import com.vayunmathur.web.data.StorageInfo
import com.vayunmathur.web.platform.BrowserUtils
import com.vayunmathur.web.platform.SitePermissionType

/**
 * Stateless per-site data body: storage and permission grants. Split out
 * of the site-data page so screenshot captures render it from literals.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SiteDataContent(
    storages: List<StorageInfo>,
    permissions: List<SitePermission>,
    onNavigateBack: () -> Unit,
    hasLoaded: Boolean = true,
    onClearAll: () -> Unit = {},
    onClearStorage: (String) -> Unit = {},
    onRevokePermission: (String, SitePermissionType) -> Unit = { _, _ -> },
) {
    AppScaffold(
        title = stringResource(R.string.site_data),
        isRefreshing = !hasLoaded,
        refreshEnabled = false,
        navigationIcon = { IconNavigation(onNavigateBack) },
        actions = {
            if (storages.isNotEmpty() || permissions.isNotEmpty()) {
                IconButton(onClick = onClearAll) { IconDelete() }
            }
        },
    ) { paddingValues ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(paddingValues)) {
            if (!hasLoaded && storages.isEmpty() && permissions.isEmpty()) {
                Box(Modifier.fillMaxSize())
            } else if (storages.isEmpty() && permissions.isEmpty()) {
                EmptyState(
                    title = stringResource(R.string.no_site_data_yet_cookies_localstorage_in),
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (storages.isNotEmpty()) {
                        item {
                            Text(
                                stringResource(R.string.storage),
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.semantics { heading() },
                            )
                        }
                        items(storages, key = { "storage-${it.id}" }) { info ->
                            StorageInfoCard(info, onClearStorage)
                        }
                    }
                    if (permissions.isNotEmpty()) {
                        item {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                stringResource(R.string.permissions),
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.semantics { heading() },
                            )
                        }
                        items(permissions, key = { "perm-${it.id}" }) { perm ->
                            PermissionInfoCard(perm, onRevokePermission)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StorageInfoCard(info: StorageInfo, onClearStorage: (String) -> Unit) {
    val clearDesc = stringResource(R.string.clear_site_data_for, info.host)
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(info.host, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(info.origin, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(
                    onClick = { onClearStorage(info.origin) },
                    modifier = Modifier.semantics { contentDescription = clearDesc },
                ) { IconClose() }
            }
            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (info.cookieCount > 0) ChipBadge(pluralStringResource(R.plurals.cookies, info.cookieCount, info.cookieCount))
                if (info.hasLocalStorage) ChipBadge("localStorage")
                if (info.hasIndexedDb) ChipBadge("IndexedDB")
                if (info.hasServiceWorker) ChipBadge("ServiceWorker")
                if (info.estimatedBytes > 0) ChipBadge(stringResource(R.string.kilobytes, (info.estimatedBytes / 1024).coerceAtLeast(1)))
            }
        }
    }
}

@Composable
private fun PermissionInfoCard(perm: SitePermission, onRevokePermission: (String, SitePermissionType) -> Unit) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                BrowserUtils.hostFromUrl(perm.origin),
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                PermRow(stringResource(UiR.string.permission_name_camera), perm.cameraAllowed) { onRevokePermission(perm.origin, SitePermissionType.CAMERA) }
                PermRow(stringResource(UiR.string.permission_name_microphone), perm.microphoneAllowed) { onRevokePermission(perm.origin, SitePermissionType.MICROPHONE) }
                PermRow(stringResource(UiR.string.permission_name_location), perm.locationAllowed) { onRevokePermission(perm.origin, SitePermissionType.LOCATION) }
                PermRow(stringResource(UiR.string.permission_name_notifications), perm.notificationsAllowed) { onRevokePermission(perm.origin, SitePermissionType.NOTIFICATIONS) }
            }
            if (perm.cameraAllowed == null && perm.microphoneAllowed == null && perm.locationAllowed == null && perm.notificationsAllowed == null) {
                Text(stringResource(R.string.no_permissions_set), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun PermRow(label: String, allowed: Boolean?, onClear: () -> Unit) {
    if (allowed == null) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(if (allowed) R.string.permission_status_allowed else R.string.permission_status_blocked, label),
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onClear) { Text(stringResource(UiR.string.clear)) }
    }
}

@Composable
private fun ChipBadge(text: String) {
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
        Text(text, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
    }
}
