package com.vayunmathur.web.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Checkbox
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconCamera
import com.vayunmathur.library.ui.IconGlobe
import com.vayunmathur.library.ui.IconLocationOn
import com.vayunmathur.library.ui.IconMic
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.web.R
import com.vayunmathur.web.Route
import com.vayunmathur.web.platform.BrowserUtils
import com.vayunmathur.web.platform.SitePermissionType
import com.vayunmathur.web.platform.WebViewModel
import com.vayunmathur.web.platform.clearAllSiteData
import com.vayunmathur.web.platform.clearSiteData
import com.vayunmathur.web.platform.revokePermission

@Composable
fun PermissionPromptSheet(
    origin: String,
    types: List<SitePermissionType>,
    onGrant: (List<SitePermissionType>) -> Unit,
    onDeny: () -> Unit,
) {
    var selectedKeys by rememberSaveable(origin, types) { mutableStateOf(types.map { it.key }) }
    val selected = types.filter { it.key in selectedKeys }.toSet()

    AlertDialog(
        onDismissRequest = onDeny,
        title = { Text(stringResource(R.string.allow_to_access, BrowserUtils.hostFromUrl(origin))) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    origin,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                types.forEach { t ->
                    val checked = t in selected
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .toggleable(
                                value = checked,
                                role = Role.Checkbox,
                                onValueChange = { isChecked ->
                                    selectedKeys = if (isChecked) {
                                        (selectedKeys + t.key).distinct()
                                    } else {
                                        selectedKeys - t.key
                                    }
                                },
                            )
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        when (t) {
                            SitePermissionType.CAMERA -> IconCamera()
                            SitePermissionType.MICROPHONE -> IconMic()
                            SitePermissionType.LOCATION -> IconLocationOn()
                            SitePermissionType.NOTIFICATIONS -> IconGlobe()
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(
                            t.displayName,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Checkbox(checked = checked, onCheckedChange = null)
                    }
                }
                Text(stringResource(R.string.your_choice_is_saved_per_site_change_it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = { onGrant(selected.toList()) }, enabled = selected.isNotEmpty()) { Text(stringResource(R.string.allow)) } },
        dismissButton = { TextButton(onClick = onDeny) { Text(stringResource(R.string.block)) } }
    )
}

@Composable
internal fun GeolocationPromptSheet(
    origin: String,
    onAllow: () -> Unit,
    onDeny: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDeny,
        title = { Text(stringResource(R.string.allow_location)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.wants_to_know_your_location, BrowserUtils.hostFromUrl(origin)))
                Text(
                    origin,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        confirmButton = { TextButton(onClick = onAllow) { Text(stringResource(R.string.allow)) } },
        dismissButton = { TextButton(onClick = onDeny) { Text(stringResource(R.string.block)) } }
    )
}

@Composable
internal fun LocalNetworkPromptSheet(
    host: String,
    onAllow: () -> Unit,
    onDeny: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDeny,
        title = { Text(stringResource(R.string.local_network_title)) },
        text = { Text(stringResource(R.string.local_network_message, host)) },
        confirmButton = { TextButton(onClick = onAllow) { Text(stringResource(R.string.allow)) } },
        dismissButton = { TextButton(onClick = onDeny) { Text(stringResource(R.string.block)) } }
    )
}

@Composable
internal fun FileChooserSheet(
    mimeTypes: List<String>,
    onCancel: () -> Unit,
    onTriggerPicker: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.choose_files)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.select_files_to_upload))
                if (mimeTypes.isNotEmpty()) {
                    Text(
                        stringResource(R.string.accepted, mimeTypes.joinToString()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onTriggerPicker) { Text(stringResource(R.string.pick_files)) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(UiR.string.cancel)) } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SiteDataPage(
    viewModel: WebViewModel,
    backStack: NavBackStack<Route>,
) {
    val storages by viewModel.storageInfos.collectAsStateWithLifecycle()
    val permissions by viewModel.sitePermissions.collectAsStateWithLifecycle()
    val hasLoaded by viewModel.hasLoadedSiteData.collectAsStateWithLifecycle()
    SiteDataContent(
        storages = storages,
        permissions = permissions,
        hasLoaded = hasLoaded,
        onNavigateBack = { backStack.pop() },
        onClearAll = { viewModel.clearAllSiteData() },
        onClearStorage = { viewModel.clearSiteData(it) },
        onRevokePermission = { origin, type -> viewModel.revokePermission(origin, type) },
    )
}
