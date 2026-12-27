package com.vayunmathur.books.ui.dialogs

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.books.R
import com.vayunmathur.books.domain.BookmarkItem
import com.vayunmathur.books.domain.HighlightItem
import com.vayunmathur.books.domain.TocEntry
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.PrimaryTabRow
import com.vayunmathur.library.ui.Tab
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton

/** Data shown inside [EpubTocDialog]. */
data class EpubTocContent(
    val toc: List<TocEntry>,
    val currentChapter: Int,
    val bookmarks: List<BookmarkItem>,
    val highlights: List<HighlightItem>,
)

/** Callbacks for [EpubTocDialog]. */
data class EpubTocActions(
    val onSelectChapter: (Int, Int) -> Unit,
    val onDeleteBookmark: (Long) -> Unit,
    val onDeleteHighlight: (Long) -> Unit,
    val onDismiss: () -> Unit,
)

/** Tabbed navigation dialog for EPUB chapters (TOC), saved bookmarks, and highlights/notes. */
@Composable
fun EpubTocDialog(
    content: EpubTocContent,
    actions: EpubTocActions,
    initialTab: Int = 0,
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(initialTab.coerceIn(0, 2)) }

    AlertDialog(
        onDismissRequest = actions.onDismiss,
        title = { Text(stringResource(R.string.toc_dialog_title)) },
        text = {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PrimaryTabRow(selectedTabIndex = selectedTab) {
                    Tab(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        text = {
                            Text(
                                stringResource(R.string.tab_chapters),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        text = {
                            Text(
                                stringResource(R.string.tab_bookmarks),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                    Tab(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        text = {
                            Text(
                                stringResource(R.string.tab_highlights),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                }

                when (selectedTab) {
                    0 -> ChaptersTabList(content.toc, content.currentChapter, actions.onSelectChapter)
                    1 -> BookmarksTabList(content.bookmarks, actions.onSelectChapter, actions.onDeleteBookmark)
                    else -> HighlightsTabList(content.highlights, actions.onSelectChapter, actions.onDeleteHighlight)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = actions.onDismiss) {
                Text(stringResource(R.string.done))
            }
        },
    )
}

@Composable
private fun ChaptersTabList(
    toc: List<TocEntry>,
    currentChapter: Int,
    onSelectChapter: (Int, Int) -> Unit,
) {
    LazyColumn(modifier = Modifier.fillMaxWidth()) {
        items(toc, key = { "${it.chapterIndex}:${it.title}" }) { entry ->
            val isCurrent = entry.chapterIndex == currentChapter
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clickable { onSelectChapter(entry.chapterIndex, 0) }
                        .padding(
                            start = (8 + entry.depth.coerceAtMost(3) * 14).dp,
                            end = 8.dp,
                            top = 10.dp,
                            bottom = 10.dp,
                        ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = entry.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                    color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun BookmarksTabList(
    bookmarks: List<BookmarkItem>,
    onJump: (Int, Int) -> Unit,
    onDelete: (Long) -> Unit,
) {
    if (bookmarks.isEmpty()) {
        Text(
            text = stringResource(R.string.empty_bookmarks),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(12.dp),
        )
        return
    }
    LazyColumn(modifier = Modifier.fillMaxWidth()) {
        items(bookmarks, key = { it.id }) { bookmark ->
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clickable { onJump(bookmark.chapterIndex, bookmark.offsetIndex) }
                        .padding(vertical = 8.dp, horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = bookmark.label,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text =
                            stringResource(
                                R.string.bookmark_position,
                                bookmark.chapterIndex + 1,
                                bookmark.offsetIndex + 1,
                            ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { onDelete(bookmark.id) }) {
                    IconDelete()
                }
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun HighlightsTabList(
    highlights: List<HighlightItem>,
    onJump: (Int, Int) -> Unit,
    onDelete: (Long) -> Unit,
) {
    if (highlights.isEmpty()) {
        Text(
            text = stringResource(R.string.empty_highlights),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(12.dp),
        )
        return
    }
    LazyColumn(modifier = Modifier.fillMaxWidth()) {
        items(highlights, key = { it.id }) { item ->
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clickable { onJump(item.chapterIndex, item.paragraphIndex) }
                        .padding(vertical = 8.dp, horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Box(
                    modifier =
                        Modifier
                            .padding(top = 4.dp)
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(Color(item.color.argb).copy(alpha = 1f)),
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = item.excerpt,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (item.note.isNotBlank()) {
                        Text(
                            text = item.note,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(onClick = { onDelete(item.id) }) {
                    IconDelete()
                }
            }
            HorizontalDivider()
        }
    }
}
