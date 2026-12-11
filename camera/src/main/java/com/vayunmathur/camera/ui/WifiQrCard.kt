package com.vayunmathur.camera.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.camera.R
import com.vayunmathur.camera.domain.WifiQrConfig
import com.vayunmathur.camera.platform.WifiConnectResult
import com.vayunmathur.camera.platform.WifiConnector
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconWifiFull
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.AppMessages

/**
 * Standalone action for WiFi QR codes, styled like [FidoQrCard]: a single
 * "Connect to WiFi" button with the network SSID paired with a 48dp dismiss
 * action, rendered directly above the zoom bar. Tapping it hands the network
 * to the system as a WiFi suggestion (see [WifiConnector]); the password
 * is never shown, logged or persisted.
 */
@Composable
internal fun WifiQrCard(
    config: WifiQrConfig,
    onDismiss: () -> Unit,
    context: Context,
    modifier: Modifier = Modifier,
) {
    val dismissDesc = stringResource(R.string.a11y_dismiss)
    Row(
        modifier = modifier.padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Button(
            onClick = {
                WifiConnector(context.applicationContext).connect(config) { result ->
                    when (result) {
                        WifiConnectResult.SUGGESTED -> {
                            AppMessages.show(context.getString(R.string.wifi_connect_suggested, config.ssid))
                            onDismiss()
                        }
                        WifiConnectResult.ALREADY_SUGGESTED ->
                            AppMessages.show(context.getString(R.string.wifi_already_suggested, config.ssid))
                        WifiConnectResult.FELL_BACK_TO_SETTINGS ->
                            AppMessages.show(context.getString(R.string.wifi_connect_use_settings, config.ssid))
                        WifiConnectResult.FAILED ->
                            AppMessages.show(context.getString(R.string.wifi_connect_failed, config.ssid))
                    }
                }
            },
            modifier = Modifier.weight(1f, fill = false),
        ) {
            IconWifiFull(
                modifier = Modifier
                    .padding(end = 8.dp)
                    .size(18.dp),
                tint = MaterialTheme.colorScheme.onPrimary,
            )
            Column {
                Text(
                    config.ssid,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(R.string.connect_to_wifi),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(
            onClick = onDismiss,
            modifier = Modifier
                .size(48.dp)
                .background(Color(0x99000000), CircleShape)
                .semantics { contentDescription = dismissDesc },
        ) {
            IconClose(
                modifier = Modifier.size(20.dp),
                tint = Color.White,
            )
        }
    }
}
