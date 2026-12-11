package com.vayunmathur.news.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconBookmarkBorder
import com.vayunmathur.news.R
import com.vayunmathur.news.data.CachedArticle
import com.vayunmathur.news.platform.NewsViewModel

/** Bookmarked articles; their bodies are cached, so they open offline. */
@Composable
fun SavedScreen(
    viewModel: NewsViewModel,
    onOpenArticle: (String) -> Unit,
    onBack: () -> Unit,
) {
    val saved by viewModel.bookmarked.collectAsStateWithLifecycle()
    SavedContent(
        saved = saved,
        onOpenArticle = onOpenArticle,
        onToggleBookmark = viewModel::toggleBookmark,
        onBack = onBack,
    )
}

/**
 * Stateless saved-articles body behind [SavedScreen]: every value is a parameter,
 * so Compose previews (src/screenshotTest) render the real screen from literal
 * fixtures with no ViewModel or database.
 */
@Composable
internal fun SavedContent(
    saved: List<CachedArticle>,
    onOpenArticle: (String) -> Unit,
    onToggleBookmark: (CachedArticle) -> Unit,
    onBack: () -> Unit,
) {
    AppScaffold(
        title = stringResource(R.string.saved_title),
        onNavigateBack = onBack,
    ) { padding ->
        if (saved.isEmpty()) {
            EmptyState(
                title = stringResource(R.string.saved_empty),
                icon = { IconBookmarkBorder() },
                modifier = Modifier.padding(padding),
            )
        } else {
            DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(saved, key = { it.url }) { article ->
                        ArticleRow(
                            article = article,
                            onClick = { onOpenArticle(article.url) },
                            onToggleBookmark = { onToggleBookmark(article) },
                        )
                    }
                }
            }
        }
    }
}
