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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Full-page Rageshake v2 [ModalBottomSheet] that animates up from the bottom:
 * concise bullets with upload URL, category chips, description input, inline
 * image previews (auto-captured screenshot by default + user-attached images),
 * image/video/audio attachment picker, expandable zip contents preview, and
 * Save / Share / Open upload actions.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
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
    var category by rememberSaveable { mutableStateOf(initialCategory) }
    var description by rememberSaveable { mutableStateOf("") }
    var includeScreenshot by rememberSaveable { mutableStateOf(screenshotPng != null) }
    var attachments by remember { mutableStateOf<List<RageShakeAttachment>>(emptyList()) }
    var mediaSkippedNotice by rememberSaveable { mutableStateOf(false) }
    var showContents by rememberSaveable { mutableStateOf(false) }
    var entrySummaries by remember { mutableStateOf<List<RageShakeEntrySummary>>(emptyList()) }
    var savedName by rememberSaveable { mutableStateOf<String?>(null) }
    var failed by rememberSaveable { mutableStateOf(false) }
    var pendingDescription by rememberSaveable { mutableStateOf("") }
    var pendingName by rememberSaveable { mutableStateOf("") }
    var pendingCategory by rememberSaveable { mutableStateOf(initialCategory) }
    var pendingIncludeScreenshot by rememberSaveable { mutableStateOf(screenshotPng != null) }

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

    LaunchedEffect(includeScreenshot, category, attachments) {
        entrySummaries =
            withContext(Dispatchers.IO) {
                RageShake.previewEntrySummaries(
                    context.applicationContext,
                    RageShakeOptions(
                        description = description,
                        category = category,
                        screenshotPng = screenshotPng,
                        includeScreenshot = includeScreenshot,
                        attachments = attachments,
                        activity = activity,
                    ),
                )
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
                    category = pendingCategory,
                    screenshotPng = screenshotPng,
                    includeScreenshot = pendingIncludeScreenshot,
                    attachments = attachments,
                    activity = activity,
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
                        Text(stringResource(R.string.rageshake_saved, saved), style = MaterialTheme.typography.titleMedium)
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
                        Text(
                            stringResource(R.string.rageshake_bullet_contents),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            stringResource(R.string.rageshake_bullet_upload, RageShake.UPLOAD_DISPLAY),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clickable { openUploadPage(context) },
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            for (item in RageShakeCategory.entries) {
                                FilterChip(
                                    selected = category == item,
                                    onClick = { category = item },
                                    label = { Text(stringResource(item.labelRes)) },
                                )
                            }
                        }
                        OutlinedTextField(
                            value = description,
                            onValueChange = { description = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.rageshake_description_label)) },
                            minLines = 4,
                        )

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

                        if (entrySummaries.isNotEmpty()) {
                            val totalBytes = entrySummaries.sumOf { it.sizeBytes }
                            TextButton(onClick = { showContents = !showContents }) {
                                Text(
                                    stringResource(
                                        R.string.rageshake_view_contents,
                                        entrySummaries.size,
                                        RageShake.formatBytes(totalBytes),
                                    ),
                                )
                            }
                            if (showContents) {
                                Column(
                                    modifier = Modifier.padding(start = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    for (entry in entrySummaries) {
                                        Text(
                                            "${entry.name} (${RageShake.formatBytes(entry.sizeBytes)})",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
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
                                    category = category,
                                    screenshotPng = screenshotPng,
                                    includeScreenshot = includeScreenshot,
                                    attachments = attachments,
                                    activity = activity,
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
                            pendingCategory = category
                            pendingIncludeScreenshot = includeScreenshot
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

private fun openUploadPage(context: Context) {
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
