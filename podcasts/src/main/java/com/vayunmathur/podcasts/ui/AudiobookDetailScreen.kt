package com.vayunmathur.podcasts.ui

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DetailScaffold
import com.vayunmathur.library.ui.DetailSection
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconBook
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.LinearProgressIndicator
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.podcasts.R
import com.vayunmathur.podcasts.data.Audiobook
import com.vayunmathur.podcasts.data.Bookmark
import com.vayunmathur.podcasts.domain.ChapterMark
import com.vayunmathur.podcasts.domain.ChaptersParser
import com.vayunmathur.podcasts.domain.PlaybackDomain
import com.vayunmathur.podcasts.platform.PodcastAction
import com.vayunmathur.podcasts.ui.components.PodcastArtwork
import java.io.File
import kotlin.math.abs

/** Navigation callbacks for [AudiobookDetailScreen]. */
data class AudiobookDetailNav(
    val onAddBookmark: (bookId: String, positionMs: Long) -> Unit,
    val onBack: () -> Unit,
)

/** Local audiobook detail screen with resume bar, per-book speed, chapter jumps, and bookmarks. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AudiobookDetailScreen(
    book: Audiobook?,
    bookmarks: List<Bookmark>,
    onAction: (PodcastAction) -> Unit,
    nav: AudiobookDetailNav,
) {
    DetailScaffold(
        title = book?.title ?: stringResource(R.string.audiobooks_title),
        onNavigateBack = nav.onBack,
    ) {
        if (book == null) {
            EmptyState(title = stringResource(R.string.audiobook_not_found), icon = { IconBook() })
        } else {
            val coverUri = book.coverPath?.let { Uri.fromFile(File(it)).toString() }
            val chapters = ChaptersParser.decodeChapters(book.chaptersJson)
            AudiobookHeader(book = book, coverUri = coverUri)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(onClick = { onAction(PodcastAction.PlayAudiobook(book)) }) {
                    Text(stringResource(if (book.positionMs > 0L) R.string.resume else R.string.play))
                }
                FilledTonalButton(onClick = { nav.onAddBookmark(book.id, book.positionMs) }) {
                    Text(stringResource(R.string.dialog_bookmarks_add))
                }
                OutlinedButton(
                    onClick = {
                        onAction(PodcastAction.DeleteAudiobook(book.id))
                        nav.onBack()
                    },
                ) {
                    Text(stringResource(R.string.audiobook_remove))
                }
            }
            AudiobookSpeedSection(book = book, onAction = onAction)
            AudiobookChaptersSection(book = book, chapters = chapters, onAction = onAction)
            AudiobookBookmarksSection(book = book, bookmarks = bookmarks, onAction = onAction)
        }
    }
}

@Composable
private fun AudiobookHeader(
    book: Audiobook,
    coverUri: String?,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            PodcastArtwork(artworkUri = coverUri, size = 88.dp, cornerRadius = 14.dp, isAudiobook = true)
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(text = book.title, style = MaterialTheme.typography.titleLarge)
                if (book.author.isNotBlank()) {
                    Text(
                        text = book.author,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (book.durationMs > 0L) {
                    Text(
                        text =
                            "${PlaybackDomain.formatDuration(book.positionMs)} / " +
                                PlaybackDomain.formatDuration(book.durationMs),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        if (book.durationMs > 0L) {
            val progress = (book.positionMs.toFloat() / book.durationMs.toFloat()).coerceIn(0f, 1f)
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AudiobookSpeedSection(
    book: Audiobook,
    onAction: (PodcastAction) -> Unit,
) {
    DetailSection(
        title = stringResource(R.string.audiobook_speed_label, PlaybackDomain.formatSpeed(book.playbackSpeed)),
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            PlaybackDomain.SPEED_PRESETS.forEach { preset ->
                FilterChip(
                    selected = abs(book.playbackSpeed - preset) < 0.02f,
                    onClick = { onAction(PodcastAction.SetAudiobookSpeed(book.id, preset)) },
                    label = { Text(PlaybackDomain.formatSpeed(preset)) },
                )
            }
        }
    }
}

@Composable
private fun AudiobookChaptersSection(
    book: Audiobook,
    chapters: List<ChapterMark>,
    onAction: (PodcastAction) -> Unit,
) {
    DetailSection(title = stringResource(R.string.player_chapters)) {
        if (chapters.isEmpty()) {
            Text(
                text = stringResource(R.string.dialog_chapters_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            chapters.forEach { ch ->
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                onAction(PodcastAction.PlayAudiobook(book.copy(positionMs = ch.startMs)))
                            },
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = ch.title,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(end = 12.dp),
                        )
                        Text(
                            text = PlaybackDomain.formatDuration(ch.startMs),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun AudiobookBookmarksSection(
    book: Audiobook,
    bookmarks: List<Bookmark>,
    onAction: (PodcastAction) -> Unit,
) {
    DetailSection(title = stringResource(R.string.player_bookmarks)) {
        if (bookmarks.isEmpty()) {
            Text(
                text = stringResource(R.string.dialog_bookmarks_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            bookmarks.forEach { bm ->
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                onAction(PodcastAction.PlayAudiobook(book.copy(positionMs = bm.positionMs)))
                            }.padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = PlaybackDomain.formatDuration(bm.positionMs),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        if (bm.note.isNotBlank()) {
                            Text(text = bm.note, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    IconButton(onClick = { onAction(PodcastAction.DeleteBookmark(bm.id)) }) {
                        IconDelete()
                    }
                }
                HorizontalDivider()
            }
        }
    }
}
