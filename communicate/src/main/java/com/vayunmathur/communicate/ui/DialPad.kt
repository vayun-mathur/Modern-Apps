package com.vayunmathur.communicate.ui

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.communicate.R
import com.vayunmathur.library.ui.FilledIconButton
import com.vayunmathur.library.ui.IconBackspace
import com.vayunmathur.library.ui.IconCall
import com.vayunmathur.library.ui.IconPaste
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconVoicemail
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.rememberHaptics

@Composable
fun DialPad(
    number: String,
    onAppend: (String) -> Unit,
    onBackspace: () -> Unit,
    onClear: () -> Unit,
    onPaste: () -> Unit,
    onCall: () -> Unit,
    onVoicemailLongPress: (() -> Unit)? = null,
) {
    // Letters are the physical keycap markings from ITU E.161, not translatable copy.
    val keys = listOf(
        listOf("1" to "", "2" to "ABC", "3" to "DEF"),
        listOf("4" to "GHI", "5" to "JKL", "6" to "MNO"),
        listOf("7" to "PQRS", "8" to "TUV", "9" to "WXYZ"),
        listOf("*" to "", "0" to "", "#" to ""),
    )
    val pasteLabel = stringResource(R.string.paste_phone_number)
    val callLabel = stringResource(R.string.call_action)
    val backspaceLabel = stringResource(R.string.backspace)
    Surface(
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = number.ifEmpty { stringResource(R.string.phone_number) },
                    style = MaterialTheme.typography.headlineSmall,
                    color = if (number.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    textAlign = TextAlign.Center,
                )
                IconButton(
                    onClick = onPaste,
                    modifier = Modifier.semantics { contentDescription = pasteLabel },
                ) {
                    IconPaste()
                }
            }
            keys.forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    row.forEach { (digit, letters) ->
                        DialKey(
                            digit = digit,
                            letters = letters,
                            // Stock-dialer behavior (issue #899): pressing and holding 1
                            // calls voicemail. Only the 1 key gets the long-press; the
                            // rest keep tap-to-append.
                            onLongClick = if (digit == "1") onVoicemailLongPress else null,
                            onClick = { onAppend(digit) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onClear, enabled = number.isNotEmpty(), modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.clear))
                }
                FilledIconButton(
                    onClick = onCall,
                    enabled = number.isNotBlank(),
                    modifier = Modifier
                        .size(52.dp)
                        .semantics { contentDescription = callLabel },
                ) {
                    IconCall()
                }
                IconButton(
                    onClick = onBackspace,
                    enabled = number.isNotEmpty(),
                    modifier = Modifier
                        .weight(1f)
                        .semantics { contentDescription = backspaceLabel },
                ) {
                    IconBackspace()
                }
            }
        }
    }
}

@Composable
private fun DialKey(
    digit: String,
    letters: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
) {
    val haptics = rememberHaptics()
    val voicemailLabel = stringResource(R.string.call_voicemail)
    val keyDescription = when {
        digit == "1" && onLongClick != null -> digit
        letters.isNotEmpty() -> "$digit, $letters"
        else -> digit
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = modifier
            .height(52.dp)
            .semantics(mergeDescendants = true) { contentDescription = keyDescription }
            .combinedClickable(
                role = Role.Button,
                onClick = onClick,
                onLongClick = onLongClick?.let { action ->
                    {
                        haptics.longPress()
                        action()
                    }
                },
                onLongClickLabel = voicemailLabel.takeIf { onLongClick != null },
            ),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(digit, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Medium)
            if (digit == "1" && onLongClick != null) {
                // The keycap marking stock dialers print under 1: the tape-reel glyph
                // that says "hold me for voicemail" without a tutorial.
                Box(modifier = Modifier.semantics { contentDescription = voicemailLabel }) {
                    IconVoicemail()
                }
            } else if (letters.isNotEmpty()) {
                Text(
                    letters,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
