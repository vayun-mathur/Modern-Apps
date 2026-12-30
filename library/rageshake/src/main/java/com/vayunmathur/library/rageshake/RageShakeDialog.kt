package com.vayunmathur.library.rageshake

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Full-page Rageshake v2 [ModalBottomSheet] that animates up from the bottom:
 * a single clickable "Upload at <link>" line, description input, inline image
 * previews (auto-captured screenshot by default + user-attached images),
 * image/video/audio attachment picker, and Save / Share / Open upload actions.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RageShakeDialog(
    onDismiss: () -> Unit,
    initialCategory: RageShakeCategory = RageShakeCategory.OTHER,
    screenshotPng: ByteArray? = null,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var description by rememberSaveable { mutableStateOf("") }
    var includeScreenshot by rememberSaveable { mutableStateOf(screenshotPng != null) }
    var encryptReport by rememberSaveable { mutableStateOf(true) }
    var attachments by remember { mutableStateOf<List<RageShakeAttachment>>(emptyList()) }
    var mediaSkippedNotice by rememberSaveable { mutableStateOf(false) }
    var savedName by rememberSaveable { mutableStateOf<String?>(null) }
    var failed by rememberSaveable { mutableStateOf(false) }
    var pendingDescription by rememberSaveable { mutableStateOf("") }
    var pendingName by rememberSaveable { mutableStateOf("") }
    var pendingIncludeScreenshot by rememberSaveable { mutableStateOf(screenshotPng != null) }
    var pendingEncryptReport by rememberSaveable { mutableStateOf(true) }

    val previewBitmap = remember(screenshotPng) { decodeThumbnail(screenshotPng) }
    val attachmentThumbnails =
        remember(attachments) {
            attachments
                .filter { it.isImage }
                .associate { att -> att.id to decodeThumbnail(att.bytes) }
        }

    val mediaPickerLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.OpenMultipleDocuments(),
        ) { uris ->
            if (uris.isEmpty()) return@rememberLauncherForActivityResult
            val appContext = context.applicationContext
            val currentBytes = attachments.sumOf { it.bytes.size }
            scope.launch {
                val res =
                    withContext(Dispatchers.IO) {
                        RageShakeAttachmentLoader.loadFromUris(appContext, uris, currentBytes)
                    }
                if (res.loaded.isNotEmpty()) {
                    attachments = attachments + res.loaded
                }
                mediaSkippedNotice = res.skippedTooLarge > 0
            }
        }

    val saveLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("application/zip"),
        ) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            val appContext = context.applicationContext
            val opts =
                RageShakeOptions(
                    description = pendingDescription,
                    category = initialCategory,
                    screenshotPng = screenshotPng,
                    includeScreenshot = pendingIncludeScreenshot,
                    attachments = attachments,
                    activity = activity,
                    encryptReport = pendingEncryptReport,
                )
            scope.launch {
                val ok = withContext(Dispatchers.IO) { RageShake.writeReportTo(appContext, uri, opts) }
                if (ok) {
                    savedName = pendingName
                    failed = false
                } else {
                    failed = true
                }
            }
        }

    val saved = savedName
    val title = stringResource(R.string.rageshake_title)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.fillMaxSize().semantics { paneTitle = title },
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = 20.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(title, style = MaterialTheme.typography.headlineSmall)
                TextButton(onClick = onDismiss) {
                    Text(stringResource(if (saved != null) R.string.rageshake_done else R.string.rageshake_cancel))
                }
            }

            Column(
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when {
                    saved != null -> {
                        Text(
                            stringResource(R.string.rageshake_saved, saved),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            stringResource(R.string.rageshake_upload_at, RageShake.UPLOAD_URL),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Button(onClick = { openUploadPage(context) }) {
                            Text(stringResource(R.string.rageshake_open_upload))
                        }
                    }
                    failed -> {
                        Text(
                            stringResource(R.string.rageshake_failed),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    else -> {
                        val uploadDisplay = RageShake.UPLOAD_DISPLAY
                        val uploadText = stringResource(R.string.rageshake_upload_at, uploadDisplay)
                        val linkColor = MaterialTheme.colorScheme.primary
                        val uploadAnnotated =
                            remember(uploadText, linkColor, context) {
                                buildUploadLinkText(
                                    fullText = uploadText,
                                    linkText = uploadDisplay,
                                    url = RageShake.UPLOAD_URL,
                                    linkColor = linkColor,
                                    onOpenUpload = { openUploadPage(context) },
                                )
                            }
                        Text(
                            text = uploadAnnotated,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        OutlinedTextField(
                            value = description,
                            onValueChange = { description = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.rageshake_description_label)) },
                            minLines = 4,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { encryptReport = !encryptReport },
                        ) {
                            Checkbox(
                                checked = encryptReport,
                                onCheckedChange = { encryptReport = it },
                            )
                            Text(
                                stringResource(R.string.rageshake_encrypt_report),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }

                        Text(
                            stringResource(R.string.rageshake_attachments),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        if (previewBitmap != null) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable { includeScreenshot = !includeScreenshot },
                            ) {
                                Checkbox(
                                    checked = includeScreenshot,
                                    onCheckedChange = { includeScreenshot = it },
                                )
                                Text(
                                    stringResource(R.string.rageshake_include_screenshot),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                            if (includeScreenshot) {
                                Image(
                                    bitmap = previewBitmap,
                                    contentDescription = stringResource(R.string.rageshake_screenshot_preview_cd),
                                    contentScale = ContentScale.Fit,
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .height(180.dp)
                                            .clip(RoundedCornerShape(12.dp)),
                                )
                            }
                        }
                        for (att in attachments) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    val kindTag =
                                        when {
                                            att.isVideo -> "${stringResource(R.string.rageshake_media_video)} · "
                                            att.isAudio -> "${stringResource(R.string.rageshake_media_audio)} · "
                                            else -> ""
                                        }
                                    Text(
                                        "$kindTag${att.displayName} (${RageShake.formatBytes(att.bytes.size)})",
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(
                                        onClick = { attachments = attachments.filterNot { it.id == att.id } },
                                    ) {
                                        Text(stringResource(R.string.rageshake_remove))
                                    }
                                }
                                val thumb = attachmentThumbnails[att.id]
                                if (thumb != null) {
                                    Image(
                                        bitmap = thumb,
                                        contentDescription =
                                            stringResource(R.string.rageshake_attachment_preview_cd, att.displayName),
                                        contentScale = ContentScale.Fit,
                                        modifier =
                                            Modifier
                                                .fillMaxWidth()
                                                .height(180.dp)
                                                .clip(RoundedCornerShape(12.dp)),
                                    )
                                }
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                mediaSkippedNotice = false
                                mediaPickerLauncher.launch(arrayOf("image/*", "video/*", "audio/*"))
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.rageshake_add_media))
                        }
                        if (mediaSkippedNotice) {
                            Text(
                                stringResource(R.string.rageshake_media_too_large),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }

            if (saved == null) {
                HorizontalDivider()
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedButton(
                        modifier = Modifier.weight(1f),
                        onClick = {
                            val appContext = context.applicationContext
                            val opts =
                                RageShakeOptions(
                                    description = description,
                                    category = initialCategory,
                                    screenshotPng = screenshotPng,
                                    includeScreenshot = includeScreenshot,
                                    attachments = attachments,
                                    activity = activity,
                                    encryptReport = encryptReport,
                                )
                            scope.launch {
                                val uri = withContext(Dispatchers.IO) { RageShake.buildShareableUri(appContext, opts) }
                                if (uri != null) {
                                    val share =
                                        Intent(Intent.ACTION_SEND).apply {
                                            type = "application/zip"
                                            putExtra(Intent.EXTRA_STREAM, uri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                    runCatching {
                                        context.startActivity(Intent.createChooser(share, title))
                                        onDismiss()
                                    }.onFailure { failed = true }
                                } else {
                                    failed = true
                                }
                            }
                        },
                    ) { Text(stringResource(R.string.rageshake_share)) }
                    Button(
                        modifier = Modifier.weight(1f),
                        onClick = {
                            pendingDescription = description
                            pendingIncludeScreenshot = includeScreenshot
                            pendingEncryptReport = encryptReport
                            pendingName = RageShake.suggestedFileName()
                            failed = false
                            saveLauncher.launch(pendingName)
                        },
                    ) { Text(stringResource(R.string.rageshake_save)) }
                }
            }
        }
    }
}

internal fun buildUploadLinkText(
    fullText: String,
    linkText: String,
    url: String,
    linkColor: Color,
    onOpenUpload: () -> Unit,
): AnnotatedString =
    buildAnnotatedString {
        append(fullText)
        val linkStart = fullText.indexOf(linkText)
        if (linkStart >= 0) {
            addLink(
                url =
                    LinkAnnotation.Url(
                        url = url,
                        styles =
                            TextLinkStyles(
                                style =
                                    SpanStyle(
                                        color = linkColor,
                                        textDecoration = TextDecoration.Underline,
                                    ),
                            ),
                        linkInteractionListener = { onOpenUpload() },
                    ),
                start = linkStart,
                end = linkStart + linkText.length,
            )
        }
    }

private fun decodeThumbnail(bytes: ByteArray?): ImageBitmap? {
    if (bytes == null || bytes.isEmpty()) return null
    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (maxSide / sample > 720) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
    }.getOrNull()
}

internal fun openUploadPage(context: Context) {
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(RageShake.UPLOAD_URL))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

private tailrec fun Context.findActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
