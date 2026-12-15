package com.vayunmathur.news.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconBookmark
import com.vayunmathur.library.ui.IconBookmarkBorder
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.news.R
import com.vayunmathur.news.data.CachedArticle
import com.vayunmathur.news.domain.FeedArticle
import com.vayunmathur.news.domain.SourceCatalog
import com.vayunmathur.news.domain.Story
import com.vayunmathur.news.platform.NewsViewModel

/**
 * Story page: how one event developed, most recent sources first. Every
 * story, singletons included, opens this page. The header identifies
 * the story by its source count, never by a lead source; each
 * article row (source, time, headline) keeps its own per-article
 * attribution and opens the existing Reader (which fetches its body
 * on-device). The server one-liner, when present, is shown as a
 * labelled summary; no server-extracted article text is ever
 * displayed.
 */
@Composable
fun StoryScreen(
    viewModel: NewsViewModel,
    storyId: String,
    onOpenArticle: (String) -> Unit,
    onBack: () -> Unit,
) {
    val storiesById by viewModel.storiesById.collectAsStateWithLifecycle()
    val bookmarkedUrls by viewModel.bookmarkedUrls.collectAsStateWithLifecycle()
    val story = remember(storiesById, storyId) { storiesById[storyId] }
    StoryContent(
        story = story,
        bookmarkedUrls = bookmarkedUrls,
        onOpenArticle = onOpenArticle,
        onToggleBookmarkUrl = { url -> viewModel.toggleBookmarkByUrl(url) },
        onBack = onBack,
    )
}

/**
 * Stateless story body behind [StoryScreen]: every value is a parameter, so
 * Compose previews (src/screenshotTest) render the real screen from literal
 * fixtures with no ViewModel or database.
 */
@Composable
internal fun StoryContent(
    story: Story?,
    cachedByUrl: Map<String, CachedArticle> = emptyMap(),
    bookmarkedUrls: Set<String>? = null,
    onOpenArticle: (String) -> Unit,
    onToggleBookmark: (CachedArticle) -> Unit = {},
    onToggleBookmarkUrl: ((String) -> Unit)? = null,
    onBack: () -> Unit,
) {
    AppScaffold(title = "", onNavigateBack = onBack) { padding ->
        if (story == null) {
            EmptyState(
                title = stringResource(R.string.story_not_found),
                modifier = Modifier.padding(padding),
            )
            return@AppScaffold
        }
        val single = story.articles.size == 1
        // Most recent sources first: readers land on the latest
        // development, then scroll back through how it unfolded.
        val newestFirst =
            remember(story) {
                story.articles.sortedWith(
                    compareByDescending<FeedArticle> {
                        if (it.publishedAtMillis > 0) it.publishedAtMillis else Long.MIN_VALUE
                    }.thenBy { it.url },
                )
            }
        DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                item {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text(
                            story.title,
                            style = MaterialTheme.typography.headlineSmall,
                            modifier = Modifier.semantics { heading() },
                        )
                        val sourcesLabel =
                            pluralStringResource(
                                R.plurals.story_sources,
                                story.sourceCount,
                                story.sourceCount,
                            )
                        val first = relativeTime(story.firstSeenMillis)
                        val latest = relativeTime(story.latestMillis)
                        val fromPart =
                            if (first.isNotEmpty()) {
                                stringResource(R.string.story_from, first)
                            } else {
                                null
                            }
                        val updatedPart =
                            if (latest.isNotEmpty() && latest != first) {
                                stringResource(R.string.story_updated, latest)
                            } else {
                                null
                            }
                        val parts = listOfNotNull(sourcesLabel, fromPart, updatedPart)
                        FlowRow(modifier = Modifier.padding(top = 6.dp)) {
                            parts.forEachIndexed { index, part ->
                                if (index > 0) {
                                    Text(
                                        " · ",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                    )
                                }
                                Text(
                                    part,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        story.oneLiner?.let { summary ->
                            Text(
                                stringResource(R.string.story_summary_label),
                                style = MaterialTheme.typography.labelMedium,
                                modifier =
                                    Modifier
                                        .padding(top = 10.dp)
                                        .semantics { heading() },
                            )
                            Text(summary, style = MaterialTheme.typography.bodyMedium)
                        }
                        if (!single) {
                            Text(
                                stringResource(R.string.story_timeline_label),
                                style = MaterialTheme.typography.labelLarge,
                                modifier =
                                    Modifier
                                        .padding(top = 14.dp, bottom = 4.dp)
                                        .semantics { heading() },
                            )
                        }
                    }
                }
                items(newestFirst, key = { it.url }, contentType = { "story-article" }) { article ->
                    val cached = if (bookmarkedUrls == null) cachedByUrl[article.url] else null
                    val showBookmark = onToggleBookmarkUrl != null || cached != null
                    val isBookmarked =
                        if (bookmarkedUrls != null) article.url in bookmarkedUrls else cached?.bookmarked == true
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable { onOpenArticle(article.url) }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            val sourceName = SourceCatalog.byId(article.sourceId)?.name ?: article.sourceId
                            val whenText = relativeTime(article.publishedAtMillis)
                            Row {
                                Text(
                                    sourceName,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                if (whenText.isNotEmpty()) {
                                    Text(
                                        " · ",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                    )
                                    Text(
                                        whenText,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                    )
                                }
                            }
                            Text(
                                article.title,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (showBookmark) {
                            val bookmarkDescription =
                                stringResource(
                                    if (isBookmarked) R.string.bookmark_remove else R.string.bookmark_save,
                                )
                            IconButton(
                                onClick = {
                                    if (onToggleBookmarkUrl != null) {
                                        onToggleBookmarkUrl(article.url)
                                    } else if (cached != null) {
                                        onToggleBookmark(cached)
                                    }
                                },
                                modifier = Modifier.semantics { contentDescription = bookmarkDescription },
                            ) {
                                Box(modifier = Modifier.clearAndSetSemantics {}) {
                                    if (isBookmarked) IconBookmark() else IconBookmarkBorder()
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
