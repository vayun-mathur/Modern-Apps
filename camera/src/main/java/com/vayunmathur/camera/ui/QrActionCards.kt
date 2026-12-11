package com.vayunmathur.camera.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.core.net.toUri
import com.vayunmathur.camera.R
import com.vayunmathur.camera.domain.FidoRequestType
import com.vayunmathur.camera.domain.fidoRequestType
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.Text

/**
 * Standalone action for FIDO hybrid/caBLE QR codes (desktop "use a passkey
 * from another device"): a single passkey button paired with a 48dp dismiss
 * action. Rendered in [CameraSettingsColumn] directly above the zoom bar.
 */
@Composable
internal fun FidoQrCard(
    text: String,
    onDismiss: () -> Unit,
    context: Context,
    modifier: Modifier = Modifier,
) {
    val labelRes =
        when (fidoRequestType(text)) {
            FidoRequestType.CREATE -> R.string.create_passkey
            FidoRequestType.SIGN_IN -> R.string.sign_in_with_passkey
            FidoRequestType.UNKNOWN -> R.string.use_passkey
        }
    val dismissDesc = stringResource(R.string.a11y_dismiss)
    Row(
        modifier = modifier.padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Button(
            onClick = {
                // Intent-filter scheme matching is case-SENSITIVE, so the
                // "FIDO" scheme must be lowercased or nothing will handle it.
                val uri = text.toUri().normalizeScheme()
                if (
                    ExternalIntents.launch(
                        context,
                        Intent(Intent.ACTION_VIEW, uri),
                        context.getString(R.string.no_app_to_open_url),
                    )
                ) {
                    onDismiss()
                }
            },
            modifier = Modifier.weight(1f, fill = false),
        ) {
            Text(
                stringResource(labelRes),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(
            onClick = onDismiss,
            modifier =
                Modifier
                    .size(48.dp)
                    .background(Color(0x99000000), CircleShape)
                    .semantics { contentDescription = dismissDesc },
        ) {
            IconClose(modifier = Modifier.size(20.dp), tint = Color.White)
        }
    }
}

/**
 * Standalone action for eSIM activation-code QRs, styled like [FidoQrCard]:
 * one "Add eSIM" button paired with a 48dp dismiss action, rendered directly
 * above the zoom bar.
 */
@Composable
internal fun EsimQrCard(
    text: String,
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
                val code = text.trim().let { if (it.startsWith("LPA:", ignoreCase = true)) it else "LPA:$it" }
                val uri =
                    Uri
                        .Builder()
                        .scheme("https")
                        .authority("esimsetup.android.com")
                        .path("esim_qrcode_provisioning")
                        .appendQueryParameter("carddata", code)
                        .build()
                if (
                    ExternalIntents.launch(
                        context,
                        Intent(Intent.ACTION_VIEW, uri),
                        context.getString(R.string.no_app_to_add_esim),
                    )
                ) {
                    onDismiss()
                }
            },
            modifier = Modifier.weight(1f, fill = false),
        ) {
            Text(
                stringResource(R.string.add_esim),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(
            onClick = onDismiss,
            modifier =
                Modifier
                    .size(48.dp)
                    .background(Color(0x99000000), CircleShape)
                    .semantics { contentDescription = dismissDesc },
        ) {
            IconClose(modifier = Modifier.size(20.dp), tint = Color.White)
        }
    }
}

/**
 * Whether [text] is an SGP.22 eSIM activation code (`LPA:1$<smdp>$<matchingId>`,
 * prefix and trailing fields optional — see euicc's `parse_activation_code`).
 */
internal fun isEsimActivationCode(text: String): Boolean {
    val trimmed = text.trim()
    if (trimmed.startsWith("LPA:", ignoreCase = true)) return true
    if (!trimmed.contains('$')) return false
    val parts = trimmed.split('$')
    // Version + SM-DP+ + matching ID at minimum.
    return parts.size >= 3 && parts[1].isNotBlank()
}
