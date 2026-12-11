package com.vayunmathur.communicate.ui

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.vayunmathur.communicate.R
import com.vayunmathur.communicate.data.CommunicateAttachment
import com.vayunmathur.library.image.compose.AsyncImage
import com.vayunmathur.library.image.compose.AsyncImageState
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.ui.Surface

@Composable
internal fun MessageAttachment(
    attachment: CommunicateAttachment,
    bubbleColor: androidx.compose.ui.graphics.Color,
    contentColor: androidx.compose.ui.graphics.Color,
    shape: RoundedCornerShape,
) {
    val context = LocalContext.current
    val openAttachment = {
        val rawUri = attachment.contentUri.toUri()
        val viewUri = if (rawUri.scheme.equals("file", ignoreCase = true)) {
            val path = rawUri.path
            if (path != null) {
                runCatching {
                    androidx.core.content.FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.mmsfileprovider",
                        java.io.File(path),
                    )
                }.getOrDefault(rawUri)
            } else {
                rawUri
            }
        } else {
            rawUri
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            if (attachment.mimeType.isNotBlank() && viewUri.scheme.equals("content", ignoreCase = true)) {
                setDataAndType(viewUri, attachment.mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } else {
                data = viewUri
            }
        }
        ExternalIntents.launch(context, intent)
        Unit
    }
    if (attachment.mimeType.startsWith("image/")) {
        val imageDescription = attachment.fileName ?: stringResource(R.string.media_message)
        var showFallback by remember(attachment.contentUri) { mutableStateOf(false) }
        if (!showFallback) {
            Surface(
                shape = shape,
                modifier = Modifier
                    .widthIn(max = 320.dp)
                    .heightIn(max = 260.dp)
                    .padding(top = 2.dp)
                    .clickable(role = Role.Button, onClick = openAttachment),
            ) {
                AsyncImage(
                    model = attachment.contentUri,
                    contentDescription = imageDescription,
                    contentScale = ContentScale.Crop,
                    onState = { state -> showFallback = state is AsyncImageState.Error },
                    modifier = Modifier
                        .widthIn(min = 180.dp, max = 320.dp)
                        .heightIn(min = 120.dp, max = 260.dp),
                )
            }
        }
        if (showFallback) {
            AttachmentFallbackRow(
                attachment = attachment,
                bubbleColor = bubbleColor,
                contentColor = contentColor,
                shape = shape,
                onClick = openAttachment,
            )
        }
    } else {
        AttachmentFallbackRow(
            attachment = attachment,
            bubbleColor = bubbleColor,
            contentColor = contentColor,
            shape = shape,
            onClick = openAttachment,
        )
    }
}

/** Resolve attachment metadata off the main thread so ContentResolver queries never block UI. */
internal fun resolveAttachments(
    context: android.content.Context,
    uriStrings: List<String>,
): List<CommunicateAttachment> = uriStrings.mapNotNull { uriString ->
    runCatching {
        val uri = uriString.toUri()
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
        CommunicateAttachment(
            contentUri = uriString,
            mimeType = context.contentResolver.getType(uri) ?: "application/octet-stream",
            fileName = displayNameOf(context, uri),
        )
    }.onFailure { error ->
        Log.status("ConversationAttachments", "Failed resolving attachment URI", error)
    }.getOrNull()
}

/** The picker's display name for a document, so a shared file arrives titled rather than as a blob. */
internal fun displayNameOf(context: android.content.Context, uri: android.net.Uri): String? = try {
    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
        if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
    }
} catch (error: Exception) {
    Log.status("ConversationAttachments", "Failed querying attachment display name", error)
    null
}
