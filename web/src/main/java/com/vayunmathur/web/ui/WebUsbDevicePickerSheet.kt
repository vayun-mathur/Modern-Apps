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
import com.vayunmathur.library.ui.IconMemory
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ModalBottomSheet
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.web.R
import com.vayunmathur.web.domain.WebUsbDeviceInfo
import com.vayunmathur.web.domain.WebUsbPolicy

/**
 * Bottom sheet displayed when a secure page calls `navigator.usb.requestDevice()`.
 * Lists matching attached USB devices (with product name, manufacturer, and `VID:PID`)
 * or an empty state when no compatible USB device is connected.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WebUsbDevicePickerSheet(
    origin: String,
    host: String,
    devices: List<WebUsbDeviceInfo>,
    onSelect: (WebUsbDeviceInfo) -> Unit,
    onCancel: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onCancel) {
        WebUsbDevicePickerSheetContent(
            origin = origin,
            host = host,
            devices = devices,
            onSelect = onSelect,
            onCancel = onCancel,
        )
    }
}

@Composable
internal fun WebUsbDevicePickerSheetContent(
    origin: String,
    host: String,
    devices: List<WebUsbDeviceInfo>,
    onSelect: (WebUsbDeviceInfo) -> Unit,
    onCancel: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(bottom = 16.dp),
    ) {
        Column(Modifier.padding(horizontal = 24.dp, vertical = 12.dp)) {
            Text(
                text = stringResource(R.string.webusb_choose_device),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.webusb_origin_wants_connect, host),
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
        }
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        if (devices.isEmpty()) {
            Text(
                text = stringResource(R.string.webusb_no_devices),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
            )
        } else {
            devices.forEach { device ->
                val title = device.productName?.takeIf { it.isNotBlank() }
                    ?: stringResource(R.string.webusb_unknown_device)
                val vidPid = WebUsbPolicy.formatVidPid(device.vendorId, device.productId)
                val subtitle = listOfNotNull(
                    device.manufacturerName?.takeIf { it.isNotBlank() },
                    vidPid,
                ).joinToString(" • ")
                ListItem(
                    headlineContent = {
                        Text(
                            text = title,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    supportingContent = {
                        Text(
                            text = subtitle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    leadingContent = { IconMemory() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clickable { onSelect(device) },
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
