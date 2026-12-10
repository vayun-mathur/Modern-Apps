package com.vayunmathur.news.platform

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.vayunmathur.news.data.CachedArticle
import com.vayunmathur.news.data.NewsPrefs
import com.vayunmathur.news.data.NewsRepository
import com.vayunmathur.news.data.toFeedArticle
import com.vayunmathur.news.domain.ExtractedArticle
import com.vayunmathur.news.domain.FeedRanking
import com.vayunmathur.news.domain.NewsCategory
import com.vayunmathur.news.domain.SourceCatalog
import com.vayunmathur.news.domain.Story
import com.vayunmathur.news.domain.StoryGrouping
import com.vayunmathur.news.domain.orderedBySearchHits
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Feed = stories. Grouping ([StoryGrouping]) is purely mechanical —
 * exact server `storyId` key only, no client-side grouping — computed
 * in-memory over the Room article cache per emission (the two server
 * story columns are the only v2 addition). A null category filter is
 * "All"; a story matches a category when ANY member does.
 * [FeedRanking] only *orders* stories: descending source count,
 * then newest first. Search hits surface their whole story and keep
 * search relevance order.
 */

/** UI state and actions for feed, reader and saved screens. */
class NewsViewModel(
    application: Application,
    private val repository: NewsRepository,
    private val prefs: NewsPrefs,
) : AndroidViewModel(application) {

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _refreshFailed = MutableStateFlow(false)
    val refreshFailed: StateFlow<Boolean> = _refreshFailed.asStateFlow()

    private val _categoryFilter = MutableStateFlow<NewsCategory?>(null)
    val categoryFilter: StateFlow<NewsCategory?> = _categoryFilter.asStateFlow()

    private val _hasLoaded = MutableStateFlow(false)

    /**
     * Flips true once the initial Room article cache and local-location preference
     * have emitted (even when empty), so startup navigation holds [com.vayunmathur.news.Route.Loading]
     * until cached stories are ready instead of flashing an empty feed.
     */
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    private val _localLocation = MutableStateFlow<String?>(null)

    /** Manually picked Local news location; null = unset (all locals equal). */
    val localLocation: StateFlow<String?> = _localLocation.asStateFlow()

    private val _allStories = MutableStateFlow<List<Story>>(emptyList())

    /**
     * All stories over the full cache (unfiltered), grouped once per
     * emission. Grouping (with its per-article catalog lookups) runs on
     * Dispatchers.Default via flowOn, never on Main: the cached feed's
     * first frame must not wait on it.
     */
    val allStories: StateFlow<List<Story>> = _allStories.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()
    private val _searchResults = MutableStateFlow<List<CachedArticle>>(emptyList())

    /**
     * Search composes with the category filter: the repository search
     * runs over the whole local corpus, and its results are then kept to
     * the selected category exactly like the feed. Search order is its
     * relevance ranking, not the feed's source-count order.
     * So searching searches *within* the selected category, and changing
     * the category while a query is active re-filters the visible
     * results without a new search.
     */
    val searchResults: StateFlow<List<CachedArticle>> = combine(
        _searchResults, _categoryFilter, localLocation,
    ) { results, category, location ->
        results.filter { article ->
            // Topic tabs also accept the server's headline topics, as in Story.matchesFeedFilter.
            if ((category == NewsCategory.SCIENCE || category == NewsCategory.TECHNOLOGY) &&
                category.name.lowercase() in article.topics.split(",").map { it.trim() }
            ) {
                true
            } else {
                SourceCatalog.matchesFeedFilter(article.sourceId, category, location)
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Search hits expanded to their whole stories, relevance order kept. */
    val searchStories: StateFlow<List<Story>> = combine(
        allStories, searchResults,
    ) { stories, hits ->
        stories.orderedBySearchHits(hits.map { it.url })
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    private var searchJob: kotlinx.coroutines.Job? = null

    /** Debounced on-device search (local corpus only); blank query clears results. */
    fun setSearchQuery(query: String) {
        _searchQuery.value = query
        searchJob?.cancel()
        if (query.isBlank()) {
            _searchResults.value = emptyList()
            return
        }
        searchJob = viewModelScope.launch {
            kotlinx.coroutines.delay(SEARCH_DEBOUNCE_MS)
            val results = try {
                repository.search(query)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            if (_searchQuery.value == query) {
                _searchResults.value = results
            }
        }
    }

    private val _stories = MutableStateFlow<List<Story>>(emptyList())

    /**
     * Feed stories: mechanical grouping, filter = any-member via
     * [Story.matchesFeedFilter] (Local = any member from the user's set
     * location only; unset location makes Local empty), then ranked.
     */
    val stories: StateFlow<List<Story>> = _stories.asStateFlow()

    private val _cachedByUrl = MutableStateFlow<Map<String, CachedArticle>>(emptyMap())

    /** Cached lookup by article URL, for story cards/pages. */
    val cachedByUrl: StateFlow<Map<String, CachedArticle>> = _cachedByUrl.asStateFlow()

    /** Representative articles in feed order (kept for existing callers/tests). */
    val articles: StateFlow<List<CachedArticle>> = combine(
        stories, cachedByUrl,
    ) { feedStories, byUrl ->
        feedStories.mapNotNull { byUrl[it.representative.url] }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Story by id from the full corpus, or null (story page lookup). */
    fun storyById(storyId: String): Story? = allStories.value.firstOrNull { it.id == storyId }

    val bookmarked: StateFlow<List<CachedArticle>> = repository.bookmarked
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val readerTextSp: StateFlow<Int> = prefs.readerTextSp
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NewsPrefs.DEFAULT_TEXT_SP)
    val readerSerif: StateFlow<Boolean> = prefs.readerSerif
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    private val _readerBody = MutableStateFlow<ExtractedArticle?>(null)
    val readerBody: StateFlow<ExtractedArticle?> = _readerBody.asStateFlow()
    private val _readerError = MutableStateFlow(false)
    val readerError: StateFlow<Boolean> = _readerError.asStateFlow()
    private val _readerBookmarked = MutableStateFlow(false)
    val readerBookmarked: StateFlow<Boolean> = _readerBookmarked.asStateFlow()
    private var readerUrl: String? = null
    private var readerJob: Job? = null

    init {
        viewModelScope.launch { prefs.clearLegacySourcePrefs() }
        viewModelScope.launch {
            val groupedCache = repository.articles
                .map { all ->
                    StoryGrouping.group(all.map { it.toFeedArticle() }) to all.associateBy { it.url }
                }
                .flowOn(Dispatchers.Default)
            combine(groupedCache, _categoryFilter, prefs.localLocation) { (grouped, byUrl), category, location ->
                val ranked = FeedRanking.rankGroupedStories(
                    grouped.filter { it.matchesFeedFilter(category, location) },
                )
                FeedCacheSnapshot(grouped, byUrl, ranked, location)
            }.catch { e ->
                if (e is CancellationException) throw e
                _hasLoaded.value = true
            }.collect { snapshot ->
                _allStories.value = snapshot.allStories
                _cachedByUrl.value = snapshot.cachedByUrl
                _localLocation.value = snapshot.localLocation
                _stories.value = snapshot.stories
                _hasLoaded.value = true
            }
        }
        refresh()
    }

    /** Single-select category filter; null is "All". */
    fun setCategoryFilter(category: NewsCategory?) {
        _categoryFilter.value = category
    }

    /** Persists the manual Local news location; null/blank clears it. */
    fun setLocalLocation(location: String?) {
        viewModelScope.launch { prefs.setLocalLocation(location) }
    }

    fun refresh() {
        if (_isRefreshing.value) return
        viewModelScope.launch {
            _isRefreshing.value = true
            try {
                val failed = try {
                    repository.refresh(SourceCatalog.sources)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    listOf("all")
                }
                _refreshFailed.value = failed.isNotEmpty()
            } finally {
                _isRefreshing.value = false
            }
        }
    }

    /** Loads (cached-first) the body for [url]; stale loads for other URLs are ignored. */
    fun openArticle(url: String) {
        readerUrl = url
        _readerBody.value = null
        _readerError.value = false
        readerJob?.cancel()
        readerJob = viewModelScope.launch {
            val bookmarked = repository.isBookmarked(url)
            if (readerUrl == url) _readerBookmarked.value = bookmarked
            try {
                val body = repository.articleBody(url)
                if (readerUrl == url) _readerBody.value = body
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (readerUrl == url) _readerError.value = true
            }
        }
    }

    fun toggleReaderBookmark() {
        val url = readerUrl ?: return
        viewModelScope.launch {
            val next = !repository.isBookmarked(url)
            repository.setBookmarked(url, next)
            if (readerUrl == url) _readerBookmarked.value = next
        }
    }

    fun toggleBookmark(article: CachedArticle) {
        viewModelScope.launch { repository.setBookmarked(article.url, !article.bookmarked) }
    }

    fun setReaderTextSp(sp: Int) {
        viewModelScope.launch { prefs.setReaderTextSp(sp) }
    }

    fun setReaderSerif(serif: Boolean) {
        viewModelScope.launch { prefs.setReaderSerif(serif) }
    }

    companion object {
        const val SEARCH_DEBOUNCE_MS = 250L
    }
}

private data class FeedCacheSnapshot(
    val allStories: List<Story>,
    val cachedByUrl: Map<String, CachedArticle>,
    val stories: List<Story>,
    val localLocation: String?,
)

/** Factory wiring the repository and prefs owners into [NewsViewModel]. */
class NewsViewModelFactory(
    private val application: Application,
    private val repository: NewsRepository,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        NewsViewModel(application, repository, NewsPrefs(application)) as T
}
