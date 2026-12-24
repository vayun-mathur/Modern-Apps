package com.vayunmathur.web.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconBluetooth
import com.vayunmathur.library.ui.IconMemory
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ModalBottomSheet
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.web.R
import com.vayunmathur.web.platform.WebHardwarePickerItem
import com.vayunmathur.web.platform.WebHardwarePickerKind

/**
 * Bottom sheet displayed when a secure webpage requests access to a WebSerial port,
 * WebHID device, or Web Bluetooth LE peripheral.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WebHardwarePickerSheet(
    kind: WebHardwarePickerKind,
    origin: String,
    host: String,
    items: List<WebHardwarePickerItem>,
    isScanning: Boolean = false,
    onSelect: (String) -> Unit,
    onCancel: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onCancel) {
        WebHardwarePickerSheetContent(
            kind = kind,
            origin = origin,
            host = host,
            items = items,
            isScanning = isScanning,
            onSelect = onSelect,
            onCancel = onCancel,
        )
    }
}

@Composable
internal fun WebHardwarePickerSheetContent(
    kind: WebHardwarePickerKind,
    origin: String,
    host: String,
    items: List<WebHardwarePickerItem>,
    isScanning: Boolean = false,
    onSelect: (String) -> Unit,
    onCancel: () -> Unit,
) {
    val titleRes = when (kind) {
        WebHardwarePickerKind.SERIAL -> R.string.webserial_choose_port
        WebHardwarePickerKind.HID -> R.string.webhid_choose_device
        WebHardwarePickerKind.BLUETOOTH -> R.string.webbt_choose_device
    }
    val subtitleRes = when (kind) {
        WebHardwarePickerKind.SERIAL -> R.string.webserial_origin_wants_connect
        WebHardwarePickerKind.HID -> R.string.webhid_origin_wants_connect
        WebHardwarePickerKind.BLUETOOTH -> R.string.webbt_origin_wants_connect
    }
    val emptyRes = when (kind) {
        WebHardwarePickerKind.SERIAL -> R.string.webserial_no_ports
        WebHardwarePickerKind.HID -> R.string.webhid_no_devices
        WebHardwarePickerKind.BLUETOOTH -> R.string.webbt_scanning
    }

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(bottom = 16.dp),
    ) {
        Column(Modifier.padding(horizontal = 24.dp, vertical = 12.dp)) {
            Text(
                text = stringResource(titleRes),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(subtitleRes, host),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = origin,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (isScanning && items.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.webbt_scanning_more),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        if (items.isEmpty()) {
            Text(
                text = stringResource(emptyRes),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
            )
        } else {
            items.forEach { item ->
                ListItem(
                    headlineContent = {
                        Text(
                            text = item.title,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    supportingContent = {
                        Text(
                            text = item.subtitle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    leadingContent = {
                        when (kind) {
                            WebHardwarePickerKind.BLUETOOTH -> IconBluetooth()
                            WebHardwarePickerKind.SERIAL, WebHardwarePickerKind.HID -> IconMemory()
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clickable { onSelect(item.id) },
                )
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(onClick = onCancel) {
                Text(stringResource(R.string.cancel))
            }
        }
    }
}
