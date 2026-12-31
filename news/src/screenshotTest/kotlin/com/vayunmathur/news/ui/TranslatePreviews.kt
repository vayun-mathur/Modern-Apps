package com.vayunmathur.news.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.news.R
import com.vayunmathur.news.data.CachedArticle
import com.vayunmathur.news.domain.CuratedFeed
import com.vayunmathur.news.domain.FeedArticle
import com.vayunmathur.news.domain.NewsCategory
import com.vayunmathur.news.domain.Story
import com.vayunmathur.news.ui.dialogs.CuratedFeedEditorDialog
import com.vayunmathur.news.ui.dialogs.DeleteCuratedFeedDialog

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val FIXED_NOW_MILLIS = 1_760_000_000_000L
private const val THREE_HOURS_MILLIS = 3L * 3_600_000L

/**
 * Non-store screenshot captures (`group = "translate"`) covering empty states,
 * error banners, snackbars, detail placeholders, and relative timestamps so
 * `metadata_data/photos/news/strings.json` provides exact red-box context for
 * every translatable UI string in `:news`.
 */
class TranslatePreviews {
    @PreviewTest
    @Preview(name = "90-feed-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90FeedEmpty() {
        TranslateTheme {
            TranslateFeed(stories = emptyList())
        }
    }

    @PreviewTest
    @Preview(name = "91-feed-refresh-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91FeedRefreshFailed() {
        TranslateTheme {
            TranslateFeed(
                stories = translateStories,
                refreshFailed = true,
                localLocation = "Leeds, United Kingdom",
                chipIndex = 5,
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-feed-search-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92FeedSearchEmpty() {
        TranslateTheme {
            TranslateFeed(
                stories = translateStories,
                searchQuery = "quantum",
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-feed-empty-languages", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93FeedEmptyLanguages() {
        TranslateTheme {
            TranslateFeed(
                stories = emptyList(),
                corpusNotEmpty = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-feed-local-no-location", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94FeedLocalNoLocation() {
        TranslateTheme {
            TranslateFeed(
                stories = emptyList(),
                categoryFilter = NewsCategory.LOCAL,
                localLocation = null,
                chipIndex = 5,
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-feed-local-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95FeedLocalEmpty() {
        TranslateTheme {
            TranslateFeed(
                stories = emptyList(),
                categoryFilter = NewsCategory.LOCAL,
                localLocation = "Leeds, United Kingdom",
                chipIndex = 5,
            )
        }
    }

    @PreviewTest
    @Preview(name = "96-feed-detail-placeholder", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96FeedDetailPlaceholder() {
        TranslateTheme {
            Surface(modifier = Modifier.fillMaxSize()) {
                NewsDetailPlaceholder(saved = false)
            }
        }
    }

    @PreviewTest
    @Preview(name = "97-saved-detail-placeholder", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97SavedDetailPlaceholder() {
        TranslateTheme {
            Surface(modifier = Modifier.fillMaxSize()) {
                NewsDetailPlaceholder(saved = true)
            }
        }
    }

    @PreviewTest
    @Preview(name = "98-saved-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98SavedEmpty() {
        TranslateTheme {
            SavedContent(
                saved = emptyList(),
                onOpenArticle = {},
                onToggleBookmark = {},
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99-story-timeline", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99StoryTimeline() {
        TranslateTheme {
            CompositionLocalProvider(LocalRelativeNowMillis provides FIXED_NOW_MILLIS) {
                val earliest =
                    FeedArticle(
                        url = "https://example.com/s1",
                        sourceId = "bbc",
                        title = "City approves the new riverfront plan after a long night of debate",
                        publishedAtMillis = FIXED_NOW_MILLIS - THREE_HOURS_MILLIS,
                        serverStoryId = "s1",
                        storyOneLiner = "Councillors backed the scheme 8-3, with construction due to start in spring.",
                    )
                val latest =
                    FeedArticle(
                        url = "https://example.com/s1b",
                        sourceId = "npr",
                        title = "Riverfront plan wins final approval in late vote",
                        publishedAtMillis = FIXED_NOW_MILLIS,
                        serverStoryId = "s1",
                        storyOneLiner = earliest.storyOneLiner,
                    )
                StoryContent(
                    story =
                        Story(
                            id = "srv:s1",
                            representative = earliest,
                            articles = listOf(earliest, latest),
                        ),
                    cachedByUrl = translateCached,
                    onOpenArticle = {},
                    onToggleBookmark = {},
                    onBack = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "100-story-not-found", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview100StoryNotFound() {
        TranslateTheme {
            StoryContent(
                story = null,
                onOpenArticle = {},
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "101-reader-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview101ReaderError() {
        TranslateTheme {
            ReaderContent(
                body = null,
                error = true,
                bookmarked = false,
                textSp = 18,
                serif = true,
                onToggleBookmark = {},
                onTextSp = {},
                onSerif = {},
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "102-local-location-save-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview102LocalLocationSaveError() {
        TranslateTheme {
            WithSnackbar(message = stringResource(R.string.error_save_preference)) {
                LocalLocationContent(
                    current = null,
                    onSelect = {},
                    onBack = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "103-local-location-typed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview103LocalLocationTyped() {
        TranslateTheme {
            LocalLocationContent(
                current = null,
                onSelect = {},
                onBack = {},
                initialQuery = "Reykjavik",
            )
        }
    }

    @PreviewTest
    @Preview(name = "104-local-location-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview104LocalLocationEmpty() {
        TranslateTheme {
            LocalLocationContent(
                current = null,
                onSelect = {},
                onBack = {},
                groupedRegions = emptyList(),
                isLoadingRegions = false,
            )
        }
    }

    @PreviewTest
    @Preview(name = "105-feed-bookmark-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview105FeedBookmarkError() {
        TranslateTheme {
            WithSnackbar(message = stringResource(R.string.error_update_bookmark)) {
                TranslateFeed(stories = translateStories)
            }
        }
    }

    @PreviewTest
    @Preview(name = "106-curated-feed-editor-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview106CuratedFeedEditorDialog() {
        TranslateTheme {
            CuratedFeedEditorDialog(
                existing = null,
                suggestedSources = listOf("BBC News", "TechCrunch", "NPR"),
                suggestedTopics = listOf("world", "us", "technology", "science"),
                countMatches = { 12 },
                onSave = { _, _ -> },
                onDismiss = {},
                initialName = "Tech & World",
                initialQuery = "source=bbc OR topic=technology",
            )
        }
    }

    @PreviewTest
    @Preview(name = "107-curated-feed-editor-dialog-edit", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview107CuratedFeedEditorDialogEdit() {
        TranslateTheme {
            val feed =
                CuratedFeed(
                    id = "cf-1",
                    name = "Tech Watch",
                    query = "topic=technology AND NOT source=bbc",
                )
            CuratedFeedEditorDialog(
                existing = feed,
                suggestedSources = listOf("BBC News", "TechCrunch"),
                suggestedTopics = listOf("technology", "science"),
                countMatches = { 1 },
                onSave = { _, _ -> },
                onRequestDelete = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "108-curated-feed-editor-dialog-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview108CuratedFeedEditorDialogError() {
        TranslateTheme {
            CuratedFeedEditorDialog(
                existing = null,
                suggestedSources = listOf("BBC News", "TechCrunch"),
                suggestedTopics = listOf("world", "technology"),
                countMatches = { 0 },
                onSave = { _, _ -> },
                onDismiss = {},
                initialName = "Broken",
                initialQuery = "(source=bbc OR topic=tech",
            )
        }
    }

    @PreviewTest
    @Preview(name = "109-curated-feed-editor-dialog-hint", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview109CuratedFeedEditorDialogHint() {
        TranslateTheme {
            CuratedFeedEditorDialog(
                existing = null,
                suggestedSources = listOf("BBC News"),
                suggestedTopics = listOf("world"),
                countMatches = { 0 },
                onSave = { _, _ -> },
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "110-delete-curated-feed-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview110DeleteCuratedFeedDialog() {
        TranslateTheme {
            DeleteCuratedFeedDialog(
                feedName = "Tech Watch",
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "111-feed-curated-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview111FeedCuratedEmpty() {
        val sampleFeed =
            CuratedFeed(
                id = "cf-1",
                name = "Tech Watch",
                query = "source=techcrunch AND topic=technology",
            )
        TranslateTheme {
            FeedContent(
                stories = emptyList(),
                corpusNotEmpty = true,
                searchStories = emptyList(),
                cachedByUrl = translateCached,
                isRefreshing = false,
                refreshFailed = false,
                categoryFilter = null,
                curatedFeeds = listOf(sampleFeed),
                activeCuratedFeedId = sampleFeed.id,
                localLocation = null,
                searchQuery = "",
                onSearchQueryChange = {},
                onRefresh = {},
                onCategoryFilterChange = {},
                onSelectCuratedFeed = {},
                onCreateCuratedFeed = {},
                onEditCuratedFeed = {},
                onToggleBookmark = {},
                onOpenSaved = {},
                onOpenStory = {},
                onOpenLocalLocation = {},
                chipListState = rememberLazyListState(initialFirstVisibleItemIndex = 5),
            )
        }
    }

    @PreviewTest
    @Preview(name = "112-reader-browser-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview112ReaderBrowserError() {
        TranslateTheme {
            WithSnackbar(message = stringResource(R.string.reader_open_in_browser_failed)) {
                ReaderContent(
                    body = null,
                    error = true,
                    bookmarked = false,
                    textSp = 18,
                    serif = true,
                    onToggleBookmark = {},
                    onTextSp = {},
                    onSerif = {},
                    onBack = {},
                )
            }
        }
    }
}

@Composable
private fun TranslateTheme(content: @Composable () -> Unit) {
    DynamicTheme(darkTheme = true) { content() }
}

@Composable
private fun TranslateFeed(
    stories: List<Story>,
    corpusNotEmpty: Boolean = false,
    refreshFailed: Boolean = false,
    categoryFilter: NewsCategory? = null,
    localLocation: String? = null,
    searchQuery: String = "",
    chipIndex: Int = 0,
) {
    FeedContent(
        stories = stories,
        corpusNotEmpty = corpusNotEmpty,
        searchStories = emptyList(),
        cachedByUrl = translateCached,
        isRefreshing = false,
        refreshFailed = refreshFailed,
        categoryFilter = categoryFilter,
        localLocation = localLocation,
        searchQuery = searchQuery,
        onSearchQueryChange = {},
        onRefresh = {},
        onCategoryFilterChange = {},
        onToggleBookmark = {},
        onOpenSaved = {},
        onOpenStory = {},
        onOpenLocalLocation = {},
        chipListState = rememberLazyListState(initialFirstVisibleItemIndex = chipIndex),
    )
}

@Composable
private fun WithSnackbar(
    message: String,
    content: @Composable () -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        content()
        Surface(
            color = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            shape = RoundedCornerShape(4.dp),
            shadowElevation = 6.dp,
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 24.dp),
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            )
        }
    }
}

private fun translateStory(
    id: String,
    sourceId: String,
    title: String,
    oneLiner: String? = null,
): Story {
    val article =
        FeedArticle(
            url = "https://example.com/$id",
            sourceId = sourceId,
            title = title,
            publishedAtMillis = 0L,
            serverStoryId = id,
            storyOneLiner = oneLiner,
        )
    return Story(id = "srv:$id", representative = article, articles = listOf(article))
}

private val translateStories =
    listOf(
        translateStory(
            "s1",
            "bbc",
            "City approves the new riverfront plan after a long night of debate",
            "Councillors backed the scheme 8-3, with construction due to start in spring.",
        ),
        translateStory("s2", "techcrunch", "A small chip startup says its new accelerator sips power", null),
        translateStory("s3", "npr", "Morning markets: what to watch before the opening bell", null),
    )

private val translateCached: Map<String, CachedArticle> =
    translateStories.associate { story ->
        val a = story.representative
        a.url to CachedArticle(url = a.url, sourceId = a.sourceId, title = a.title, publishedAtMillis = 0L)
    }
