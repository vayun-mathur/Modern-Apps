package com.vayunmathur.youpipe.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.image.ImageRequest
import com.vayunmathur.library.image.compose.AsyncImage
import com.vayunmathur.library.ui.LinearProgressIndicator
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconDownload
import com.vayunmathur.library.ui.IconSave
import com.vayunmathur.library.ui.IconShare
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.sharedText
import com.vayunmathur.youpipe.platform.VideoDetailActions
import com.vayunmathur.youpipe.platform.VideoDetailUiState

@Composable
fun VideoDetails(
    state: VideoDetailUiState,
    actions: VideoDetailActions,
    titleSharedKey: Any? = null,
) {
    Column {
        ListItem(modifier = Modifier, overlineContent = {}, supportingContent = {
            Text(state.byline)
        }, leadingContent = {
            // Block behind the avatar: the placeholder while it loads, and the whole of it
            // in a preview, where there is no network to load it from.
            Box(
                Modifier.size(32.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .clickable { actions.openChannel() }
            ) {
                if (state.authorThumbnailURL.isNotEmpty()) {
                    AsyncImage(
                        model = ImageRequest.Builder(LocalContext.current)
                            .data(state.authorThumbnailURL)
                            .memoryCacheKey("author-thumb-${state.authorURL}")
                            .build(),
                        contentDescription = null,
                        Modifier.fillMaxSize()
                    )
                }
            }
        }) {
            Text(
                state.title,
                style = MaterialTheme.typography.titleMedium,
                modifier = if (titleSharedKey == null) Modifier else Modifier.sharedText(titleSharedKey),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { actions.share() }) {
                IconShare()
            }
            IconButton(onClick = { actions.addToPlaylist() }) {
                IconSave()
            }
            val downloadProgress = state.downloadProgress
            if (downloadProgress != null) {
                LinearProgressIndicator(
                    progress = { downloadProgress },
                    modifier = Modifier.width(64.dp)
                )
                Text("${(downloadProgress * 100).toInt()}%")
                IconButton(onClick = { actions.cancelDownload() }) {
                    IconClose()
                }
            } else if (!state.downloaded) {
                IconButton(onClick = { actions.openDownloadOptions() }) {
                    IconDownload()
                }
            } else {
                IconButton(onClick = { actions.deleteDownload() }) {
                    IconDelete(tint = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}
