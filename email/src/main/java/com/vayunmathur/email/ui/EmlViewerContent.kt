package com.vayunmathur.email.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.email.R
import com.vayunmathur.email.platform.ParsedEml
import com.vayunmathur.library.ui.HtmlText
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton

/** Stateless parsed-.eml slice, rendered by previews with a fixed plain-text message. */
@Composable
fun EmlViewerContent(
    parsed: ParsedEml,
    onComposeForward: (subject: String, body: String) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val msg = parsed.message
    val emlAtts = parsed.emlAttachments
    val cidMap = parsed.inlineCidMap
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val attachmentsMaxHeight = maxHeight * EML_ATTACHMENTS_MAX_FRACTION
        Column(modifier = Modifier.fillMaxSize()) {
            EmlHeader(msg.from, msg.date, msg.to, msg.cc, msg.subject)
            if (msg.isHtml && msg.body != null) {
                val settings = remember(context) { com.vayunmathur.email.data.EmailSettings.get(context) }
                val loadRemoteByDefault by settings.loadRemoteImages.collectAsStateWithLifecycle()
                var loadImages by remember(msg.id, loadRemoteByDefault) { mutableStateOf(loadRemoteByDefault) }
                val hasRemoteRef = remember(msg.body) { REMOTE_CONTENT_REF.containsMatchIn(msg.body) }
                val remoteBlocked = !loadImages
                val showRemoteBanner = remoteBlocked && (hasRemoteRef || cidMap.isEmpty())
                if (showRemoteBanner) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(R.string.remote_images_blocked),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { loadImages = true }) { Text(stringResource(R.string.load_images)) }
                    }
                }
                HtmlText(
                    html = msg.body,
                    blockRemoteImages = remoteBlocked,
                    blockRemoteContent = remoteBlocked,
                    cidMap = cidMap,
                    javaScriptEnabled = false,
                    scrollInternally = true,
                    fitContentToWidth = true,
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp),
                )
                if (emlAtts.isNotEmpty()) {
                    Column(Modifier.fillMaxWidth().heightIn(max = attachmentsMaxHeight).verticalScroll(rememberScrollState())) {
                        EmlAttachments(emlAtts)
                    }
                }
            } else {
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                    Text(text = msg.body ?: stringResource(R.string.no_content), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
                    EmlAttachments(emlAtts)
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}
