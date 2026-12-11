package com.vayunmathur.share.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberMultiplePermissionRequest
import com.vayunmathur.share.R
import com.vayunmathur.share.platform.SharePermissions
import com.vayunmathur.share.platform.ShareViewModel

private const val MAX_POPUP_PREVIEW_FILES = 3

/**
 * The share-sheet target's UI: pick a device, watch the transfer, that is all.
 *
 * Deliberately not [ShareSendScreen] in a smaller window. The user already chose the files in the
 * app they shared from, so there is no picker, no Clear and no Scan button here — the only decision
 * left is which device, and discovery starts on its own so that decision is immediately available.
 */
@Composable
fun SharePopupSheet(viewModel: ShareViewModel, onDismiss: () -> Unit) {
    val uiState by viewModel.sendUiState.collectAsState()
    var permissionsDenied by rememberSaveable { mutableStateOf(false) }
    val requestPermissions = rememberMultiplePermissionRequest(
        permissions = SharePermissions.sendFlowPermissions(),
    ) { granted ->
        permissionsDenied = !granted
        if (granted) viewModel.startScan()
    }
    // Scanning without BLUETOOTH_SCAN / NEARBY_WIFI_DEVICES throws, so the request gates the scan
    // rather than the sheet: the file summary is still worth showing while the dialog is up.
    LaunchedEffect(Unit) { requestPermissions() }
    SharePopupContent(
        uiState = uiState,
        actions = viewModel,
        permissionsDenied = permissionsDenied,
        onDismiss = onDismiss,
        onRequestPermissions = requestPermissions,
    )
}

/** Read-only: what is being sent was decided in the app the user shared from. */
@Composable
internal fun OutgoingFilesSummary(displayNames: List<String>, count: Int) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                if (count == 0) stringResource(R.string.share_no_files_selected)
                else pluralStringResource(R.plurals.share_files_selected, count, count),
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            displayNames.take(MAX_POPUP_PREVIEW_FILES).forEach { name ->
                Text(
                    "• $name",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val extraCount = displayNames.size - MAX_POPUP_PREVIEW_FILES
            if (extraCount > 0) {
                Text(
                    stringResource(R.string.share_more_files, extraCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun ScanningRow() {
    Text(
        stringResource(R.string.share_scanning),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}
