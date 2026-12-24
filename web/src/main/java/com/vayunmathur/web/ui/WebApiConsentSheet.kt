package com.vayunmathur.web.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconMusicNote
import com.vayunmathur.library.ui.IconNotifications
import com.vayunmathur.library.ui.IconPaste
import com.vayunmathur.library.ui.IconRemote
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ModalBottomSheet
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.web.R
import com.vayunmathur.web.platform.WebApiConsentKind

/**
 * Bottom sheet prompting the user for per-origin consent to sensitive Web APIs
 * (Web NFC, Web MIDI, Web MIDI with SysEx).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WebApiConsentSheet(
    kind: WebApiConsentKind,
    origin: String,
    host: String,
    onAllow: () -> Unit,
    onDeny: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDeny) {
        WebApiConsentSheetContent(
            kind = kind,
            origin = origin,
            host = host,
            onAllow = onAllow,
            onDeny = onDeny,
        )
    }
}

@Composable
internal fun WebApiConsentSheetContent(
    kind: WebApiConsentKind,
    origin: String,
    host: String,
    onAllow: () -> Unit,
    onDeny: () -> Unit,
) {
    val titleRes = when (kind) {
        WebApiConsentKind.NFC -> R.string.webnfc_allow_title
        WebApiConsentKind.MIDI -> R.string.webmidi_allow_title
        WebApiConsentKind.MIDI_SYSEX -> R.string.webmidi_sysex_allow_title
        WebApiConsentKind.NOTIFICATIONS -> R.string.webnotif_allow_title
        WebApiConsentKind.CLIPBOARD_READ -> R.string.webclip_allow_title
    }
    val bodyRes = when (kind) {
        WebApiConsentKind.NFC -> R.string.webnfc_allow_body
        WebApiConsentKind.MIDI -> R.string.webmidi_allow_body
        WebApiConsentKind.MIDI_SYSEX -> R.string.webmidi_sysex_allow_body
        WebApiConsentKind.NOTIFICATIONS -> R.string.webnotif_allow_body
        WebApiConsentKind.CLIPBOARD_READ -> R.string.webclip_allow_body
    }

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(bottom = 16.dp),
    ) {
        Column(Modifier.padding(horizontal = 24.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                when (kind) {
                    WebApiConsentKind.NFC -> IconRemote()
                    WebApiConsentKind.MIDI, WebApiConsentKind.MIDI_SYSEX -> IconMusicNote()
                    WebApiConsentKind.NOTIFICATIONS -> IconNotifications()
                    WebApiConsentKind.CLIPBOARD_READ -> IconPaste()
                }
                Spacer(Modifier.width(12.dp))
                Text(
                    text = stringResource(titleRes),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = stringResource(bodyRes, host),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = origin,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(onClick = onDeny) {
                Text(stringResource(R.string.block))
            }
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = onAllow) {
                Text(stringResource(R.string.allow))
            }
        }
    }
}
