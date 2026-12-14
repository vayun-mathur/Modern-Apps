package com.vayunmathur.communicate.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.vayunmathur.communicate.R
import com.vayunmathur.communicate.data.CommunicateAttachment
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.IconAttachment
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconSend
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text

@Composable
internal fun ComposeSmsRow(
    draft: String,
    onDraftChange: (String) -> Unit,
    attachments: List<CommunicateAttachment>,
    onAttachMedia: () -> Unit,
    onAttachFile: () -> Unit,
    /** Null when the line has no polls, so the option is not offered rather than failing. */
    onCreatePoll: (() -> Unit)?,
    onShareContact: (() -> Unit)?,
    onRemoveAttachment: (CommunicateAttachment) -> Unit,
    onSend: () -> Unit,
) {
    val sendLabel = stringResource(R.string.send_message)
    Surface(
        tonalElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            // This row sits in the scaffold's bottomBar slot, outside the
            // consumed content: it claims navigationBars ∪ ime itself (the
            // EditorBottomBar pattern), so the composer rides directly
            // above the keyboard. Union, not sum — a visible keyboard
            // already covers the navigation bar.
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)),
    ) {
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = DesktopContentMaxWidth)
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
            ) {
                if (attachments.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        attachments.forEach { attachment ->
                            SelectedAttachmentPreview(
                                attachment = attachment,
                                onRemove = { onRemoveAttachment(attachment) },
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    com.vayunmathur.library.ui.OverflowMenu(icon = { IconAttachment() }) {
                        Item(
                            text = stringResource(R.string.attach_media),
                            leadingIcon = { com.vayunmathur.library.ui.IconImage() },
                            onClick = onAttachMedia,
                        )
                        Item(
                            text = stringResource(R.string.attach_file),
                            leadingIcon = { IconAttachment() },
                            onClick = onAttachFile,
                        )
                        onCreatePoll?.let { create ->
                            Item(
                                text = stringResource(R.string.attach_poll),
                                leadingIcon = { com.vayunmathur.library.ui.IconPoll() },
                                onClick = create,
                            )
                        }
                        onShareContact?.let { share ->
                            Item(
                                text = stringResource(R.string.attach_contact),
                                leadingIcon = { com.vayunmathur.library.ui.IconPerson() },
                                onClick = share,
                            )
                        }
                    }
                    OutlinedTextField(
                        value = draft,
                        onValueChange = onDraftChange,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 4.dp),
                        placeholder = { Text(stringResource(R.string.message_hint)) },
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        maxLines = 5,
                        shape = RoundedCornerShape(24.dp),
                    )
                    IconButton(
                        onClick = onSend,
                        enabled = draft.isNotBlank() || attachments.isNotEmpty(),
                        modifier = Modifier.semantics { contentDescription = sendLabel },
                    ) {
                        IconSend()
                    }
                }
            }
        }
    }
}
