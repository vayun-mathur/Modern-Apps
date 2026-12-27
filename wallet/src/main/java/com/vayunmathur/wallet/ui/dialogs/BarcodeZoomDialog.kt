package com.vayunmathur.wallet.ui.dialogs

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.data.Pass
import com.vayunmathur.wallet.platform.applyMaxScreenBrightness
import com.vayunmathur.wallet.platform.findActivity
import com.vayunmathur.wallet.platform.restoreScreenBrightness
import com.vayunmathur.wallet.ui.PassBarcode

/**
 * Full-screen high-contrast barcode zoom dialog route (`Route.BarcodeZoom`):
 * raises screen brightness to maximum and shows the barcode on a wide white
 * card against a dark backdrop for reliable gate and checkout scanning.
 */
@Composable
fun BarcodeZoomDialog(
    pass: Pass?,
    onCopyCode: (String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val current = pass ?: return
    val context = LocalContext.current
    DisposableEffect(Unit) {
        val activity = context.findActivity()
        val previous = activity?.applyMaxScreenBrightness()
        onDispose {
            if (activity != null && previous != null) activity.restoreScreenBrightness(previous)
        }
    }
    val title = current.logoText.ifBlank { current.description }.ifBlank { current.organizationName }
    val copyLabel = stringResource(R.string.barcode_copy_code)
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xFF101216))
                    .padding(20.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                )
                PassBarcode(
                    format = current.barcodeFormat,
                    message = current.barcodeMessage,
                    fullWidth = true,
                )
                Text(
                    text = current.barcodeMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.85f),
                    textAlign = TextAlign.Center,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FilledTonalButton(onClick = { onCopyCode(copyLabel, current.barcodeMessage) }) {
                        Text(copyLabel)
                    }
                    Button(onClick = onDismiss) {
                        Text(stringResource(R.string.barcode_zoom_close))
                    }
                }
            }
        }
    }
}
