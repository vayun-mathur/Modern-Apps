package com.vayunmathur.news

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.news.platform.NewsViewModel
import com.vayunmathur.news.ui.FeedScreen
import com.vayunmathur.news.ui.LocalLocationScreen
import com.vayunmathur.news.ui.NewsDetailPlaceholder
import com.vayunmathur.news.ui.NewsLoadingScreen
import com.vayunmathur.news.ui.ReaderScreen
import com.vayunmathur.news.ui.SavedScreen
import com.vayunmathur.news.ui.StoryScreen
import com.vayunmathur.news.ui.dialogs.CuratedFeedEditorDialog
import com.vayunmathur.news.ui.dialogs.DeleteCuratedFeedDialog

@Composable
fun Navigation(viewModel: NewsViewModel) {
    val hasLoaded by viewModel.hasLoaded.collectAsStateWithLifecycle()
    val backStack = rememberLoadingNavBackStack(Route.Loading, hasLoaded, target = { Route.Feed })
    MainNavigation(backStack) {
        entry<Route.Loading>(metadata = LoadingPage()) {
            val categoryFilter by viewModel.categoryFilter.collectAsStateWithLifecycle()
            val localLocation by viewModel.localLocation.collectAsStateWithLifecycle()
            NewsLoadingScreen(
                categoryFilter = categoryFilter,
                localLocation = localLocation,
                onCategoryFilterChange = viewModel::setCategoryFilter,
                onOpenSaved = { backStack.add(Route.Saved) },
                onOpenLocalLocation = { backStack.add(Route.LocalLocation) },
            )
        }
        entry<Route.Feed>(metadata = ListPage(detailPlaceholder = { NewsDetailPlaceholder() })) {
            FeedScreen(
                viewModel = viewModel,
                onOpenStory = { id ->
                    backStack.pushOrReplace(Route.Story(id)) { it is Route.Story || it is Route.Reader }
                },
                onOpenSaved = { backStack.add(Route.Saved) },
                onOpenLocalLocation = {
                    backStack.pushOrReplace(Route.LocalLocation) { it is Route.LocalLocation }
                },
                onCreateCuratedFeed = { backStack.add(Route.CuratedFeedEditorDialog(feedId = null)) },
                onEditCuratedFeed = { id -> backStack.add(Route.CuratedFeedEditorDialog(feedId = id)) },
            )
        }
        entry<Route.Story>(metadata = ListDetailPage()) {
            StoryScreen(
                viewModel = viewModel,
                storyId = it.storyId,
                onOpenArticle = { url -> backStack.add(Route.Reader(url)) },
                onBack = { backStack.pop() },
            )
        }
        entry<Route.Reader>(metadata = ListDetailPage()) {
            ReaderScreen(viewModel = viewModel, url = it.url, onBack = { backStack.pop() })
        }
        entry<Route.LocalLocation>(metadata = ListDetailPage()) {
            LocalLocationScreen(viewModel = viewModel, onBack = { backStack.pop() })
        }
        entry<Route.Saved>(metadata = ListPage(detailPlaceholder = { NewsDetailPlaceholder(saved = true) })) {
            SavedScreen(
                viewModel = viewModel,
                onOpenArticle = { url ->
                    backStack.pushOrReplace(Route.Reader(url)) { it is Route.Reader }
                },
                onBack = { backStack.pop() },
            )
        }
        entry<Route.CuratedFeedEditorDialog>(metadata = DialogPage()) { route ->
            val feeds by viewModel.curatedFeeds.collectAsStateWithLifecycle()
            val suggestedSources by viewModel.suggestedSources.collectAsStateWithLifecycle()
            val suggestedTopics by viewModel.suggestedTopics.collectAsStateWithLifecycle()
            val existing = route.feedId?.let { id -> feeds.firstOrNull { it.id == id } }
            CuratedFeedEditorDialog(
                existing = existing,
                suggestedSources = suggestedSources,
                suggestedTopics = suggestedTopics,
                countMatches = { expr -> viewModel.countCuratedFeedMatches(expr) },
                onSave = { name, query -> viewModel.saveCuratedFeed(existing?.id, name, query) },
                onRequestDelete =
                    existing?.let { feed ->
                        { backStack.add(Route.DeleteCuratedFeedDialog(feedId = feed.id, feedName = feed.name)) }
                    },
                onDismiss = backStack::pop,
            )
        }
        entry<Route.DeleteCuratedFeedDialog>(metadata = DialogPage()) { route ->
            DeleteCuratedFeedDialog(
                feedName = route.feedName,
                onConfirm = {
                    viewModel.deleteCuratedFeed(route.feedId)
                    if (backStack.backStack.lastOrNull() is Route.CuratedFeedEditorDialog) {
                        backStack.pop()
                    }
                },
                onDismiss = backStack::pop,
            )
        }
    }
}
