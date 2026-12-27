package com.vayunmathur.podcasts.ui.components

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconPlayCircle
import com.vayunmathur.library.ui.LinearProgressIndicator
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.podcasts.R
import com.vayunmathur.podcasts.data.Audiobook
import com.vayunmathur.podcasts.domain.ChaptersParser
import com.vayunmathur.podcasts.domain.PlaybackDomain
import java.io.File

/** Local audiobook library row showing cover art, author, resume progress, chapter count, and speed. */
@Composable
fun AudiobookRow(
    book: Audiobook,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val coverUri = book.coverPath?.let { Uri.fromFile(File(it)).toString() }
    val chapterCount = ChaptersParser.decodeChapters(book.chaptersJson).size
    val progress =
        if (book.durationMs > 0L) {
            (book.positionMs.toFloat() / book.durationMs.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
    Column(modifier = modifier.fillMaxWidth().clickable(onClick = onOpen)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PodcastArtwork(artworkUri = coverUri, size = 56.dp, isAudiobook = true)
            Spacer(Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = book.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val metaParts = ArrayList<String>(4)
                if (book.author.isNotBlank()) metaParts += book.author
                if (book.durationMs > 0L) metaParts += PlaybackDomain.formatDuration(book.durationMs)
                if (chapterCount > 0) metaParts += stringResource(R.string.audiobook_chapters_count, chapterCount)
                metaParts += PlaybackDomain.formatSpeed(book.playbackSpeed)
                Text(
                    text = metaParts.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (book.positionMs > 0L && book.durationMs > 0L) {
                    val remaining = (book.durationMs - book.positionMs).coerceAtLeast(0L)
                    Text(
                        text = stringResource(R.string.remaining_time, PlaybackDomain.formatDuration(remaining)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                }
            }
            IconButton(onClick = onPlay) {
                IconPlayCircle(tint = MaterialTheme.colorScheme.primary)
            }
        }
        HorizontalDivider()
    }
}
