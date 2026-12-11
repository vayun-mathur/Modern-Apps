package com.vayunmathur.openassistant.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.image.ImageRequest
import com.vayunmathur.library.image.compose.AsyncImage
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.ExpandVisibility
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconMic
import com.vayunmathur.library.ui.IconSend
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextField
import com.vayunmathur.library.ui.TextFieldDefaults
import com.vayunmathur.openassistant.R

/**
 * Message composer row, split from LiteRTChatUi.kt to satisfy the
 * one-public-composable-per-file lint rule. Behavior identical — only moved.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatInput(
    modifier: Modifier,
    inputText: String,
    onTextChange: (String) -> Unit,
    selectedImageUris: List<Uri>,
    isRecording: Boolean,
    onAddImage: () -> Unit,
    onRecord: () -> Unit,
    onSend: () -> Unit,
    onCancelMedia: () -> Unit,
    onRemoveImage: (Uri) -> Unit,
    enabled: Boolean = true,
) {
    val context = LocalContext.current
    val canSend = enabled && (inputText.isNotBlank() || selectedImageUris.isNotEmpty() || isRecording)
    val attachedImageDesc = stringResource(R.string.cd_attached_image)
    val removeImageDesc = stringResource(R.string.cd_remove_image)
    val cancelRecordingDesc = stringResource(R.string.cd_cancel_recording)
    val attachImageDesc = stringResource(R.string.cd_attach_image)
    val recordVoiceDesc = stringResource(R.string.cd_record_voice)
    val sendMessageDesc = stringResource(R.string.cd_send_message)
    Column(modifier.fillMaxWidth().padding(16.dp, 8.dp)) {
        ExpandVisibility(visible = selectedImageUris.isNotEmpty() || isRecording) {
            Row(
                Modifier.padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                if (selectedImageUris.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.weight(1f, false)) {
                        items(selectedImageUris, key = { it.toString() }) { uri ->
                            Box(Modifier.size(80.dp)) {
                                AsyncImage(
                                    ImageRequest.Builder(context)
                                        .data(uri)
                                        .memoryCacheKey("chat-attach-$uri")
                                        .build(),
                                    attachedImageDesc,
                                    Modifier.fillMaxSize()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant),
                                    contentScale = ContentScale.Crop,
                                )
                                IconButton(
                                    onClick = { onRemoveImage(uri) },
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .size(48.dp)
                                        .semantics { contentDescription = removeImageDesc },
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(28.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.8f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        IconClose()
                                    }
                                }
                            }
                        }
                    }
                }
                if (isRecording) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Row(
                            Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                stringResource(R.string.recording),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            IconButton(
                                onClick = onCancelMedia,
                                modifier = Modifier.semantics { contentDescription = cancelRecordingDesc },
                            ) { IconClose() }
                        }
                    }
                }
            }
        }

        Surface(tonalElevation = 3.dp, shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(8.dp, 4.dp)) {
                IconButton(
                    onClick = onAddImage,
                    enabled = enabled,
                    modifier = Modifier.semantics { contentDescription = attachImageDesc },
                ) { IconAdd() }
                IconButton(
                    onClick = onRecord,
                    enabled = enabled,
                    modifier = Modifier.semantics { contentDescription = recordVoiceDesc },
                ) { IconMic() }
                TextField(
                    value = inputText,
                    onValueChange = onTextChange,
                    modifier = Modifier.weight(1f),
                    enabled = enabled,
                    maxLines = 5,
                    placeholder = {
                        Text(
                            stringResource(R.string.message_placeholder),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Send,
                    ),
                    keyboardActions = KeyboardActions(onSend = { if (canSend) onSend() }),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        disabledContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                    ),
                )
                IconButton(
                    enabled = canSend,
                    onClick = onSend,
                    modifier = Modifier.semantics { contentDescription = sendMessageDesc },
                ) {
                    IconSend(
                        tint = if (canSend) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                        },
                    )
                }
            }
        }
    }
}
