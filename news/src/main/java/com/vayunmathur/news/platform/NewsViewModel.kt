package com.vayunmathur.news.platform

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.sqlite.SQLiteException
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.news.R
import com.vayunmathur.news.data.CachedArticle
import com.vayunmathur.news.data.NewsPrefs
import com.vayunmathur.news.data.NewsRepository
import com.vayunmathur.news.data.toFeedArticle
import com.vayunmathur.news.domain.DeviceLanguages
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
import kotlinx.coroutines.delay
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
import java.io.IOException

/**
 * UI state and actions for feed, reader and saved screens.
 *
 * Feed = stories. Grouping ([StoryGrouping]) is purely mechanical —
 * exact server `storyId` key only, no client-side grouping — computed
 * in-memory over the Room article cache per emission (the two server
 * story columns are the only v2 addition). A null category filter is
 * "All"; a story matches a category when ANY member does.
 * [FeedRanking] only *orders* stories: descending source count,
 * then newest first. Search hits surface their whole story and keep
 * search relevance order.
 */
class NewsViewModel(
    application: Application,
    private val repository: NewsRepository,
    private val prefs: NewsPrefs,
    private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
    /** Every language installed on the device (not just the selected UI language). */
    val allowedLanguages: Set<String> = deviceLanguagePrimaries(application),
) : AndroidViewModel(application) {
    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _refreshFailed = MutableStateFlow(false)
    val refreshFailed: StateFlow<Boolean> = _refreshFailed.asStateFlow()

    private val _categoryFilter = MutableStateFlow(restoreCategoryFilter(savedStateHandle))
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

    private val _searchQuery = MutableStateFlow(savedStateHandle.get<String>(KEY_SEARCH_QUERY).orEmpty())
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
    val searchResults: StateFlow<List<CachedArticle>> =
        combine(
            _searchResults,
            _categoryFilter,
            localLocation,
        ) { results, category, location ->
            results.filter { article ->
                if (!DeviceLanguages.allows(
                        article.language ?: SourceCatalog.byId(article.sourceId)?.language,
                        allowedLanguages,
                    )
                ) {
                    return@filter false
                }
                // Topic tabs also accept the server's headline topics, as in Story.matchesFeedFilter.
                if ((category == NewsCategory.SCIENCE || category == NewsCategory.TECHNOLOGY) &&
                    category.name.lowercase() in article.topics.split(",").map { it.trim() }
                ) {
                    true
                } else {
                    SourceCatalog.matchesFeedFilter(article.sourceId, category, location)
                }
            }
        }.flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Search hits expanded to their whole stories, relevance order kept. */
    val searchStories: StateFlow<List<Story>> =
        combine(
            allStories,
            searchResults,
        ) { stories, hits ->
            stories
                .filter { it.matchesLanguages(allowedLanguages) }
                .orderedBySearchHits(hits.map { it.url })
        }.flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    private var searchJob: Job? = null

    /** Debounced on-device search (local corpus only); blank query clears results. */
    fun setSearchQuery(query: String) {
        _searchQuery.value = query
        savedStateHandle[KEY_SEARCH_QUERY] = query
        searchJob?.cancel()
        if (query.isBlank()) {
            _searchResults.value = emptyList()
            return
        }
        searchJob =
            viewModelScope.launch {
                delay(SEARCH_DEBOUNCE_MS)
                val results =
                    try {
                        repository.search(query)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: SQLiteException) {
                        Log.error(TAG, "Local article search failed", e)
                        emptyList()
                    } catch (e: IOException) {
                        Log.error(TAG, "Local article search failed", e)
                        emptyList()
                    } catch (e: IllegalStateException) {
                        Log.error(TAG, "Local article search failed", e)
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
    val articles: StateFlow<List<CachedArticle>> =
        combine(
            stories,
            cachedByUrl,
        ) { feedStories, byUrl ->
            feedStories.mapNotNull { byUrl[it.representative.url] }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Story by id from the full corpus, or null (story page lookup). */
    fun storyById(storyId: String): Story? = allStories.value.firstOrNull { it.id == storyId }

    val bookmarked: StateFlow<List<CachedArticle>> =
        repository.bookmarked
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val readerTextSp: StateFlow<Int> =
        prefs.readerTextSp
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NewsPrefs.DEFAULT_TEXT_SP)
    val readerSerif: StateFlow<Boolean> =
        prefs.readerSerif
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
        viewModelScope.launch {
            try {
                prefs.clearLegacySourcePrefs()
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                Log.error(TAG, "Failed to clear legacy preferences", e)
            }
        }
        viewModelScope.launch {
            val groupedCache =
                repository.articles
                    .map { all ->
                        StoryGrouping.group(all.map { it.toFeedArticle() }) to all.associateBy { it.url }
                    }
            combine(groupedCache, _categoryFilter, prefs.localLocation) { (grouped, byUrl), category, location ->
                val ranked =
                    FeedRanking.rankGroupedStories(
                        grouped.filter {
                            it.matchesFeedFilter(category, location) && it.matchesLanguages(allowedLanguages)
                        },
                    )
                FeedCacheSnapshot(grouped, byUrl, ranked, location)
            }.flowOn(Dispatchers.Default)
                .catch { e ->
                    if (e is CancellationException) throw e
                    Log.error(TAG, "Feed cache stream failed", e)
                    _hasLoaded.value = true
                }.collect { snapshot ->
                    _allStories.value = snapshot.allStories
                    _cachedByUrl.value = snapshot.cachedByUrl
                    _localLocation.value = snapshot.localLocation
                    _stories.value = snapshot.stories
                    _hasLoaded.value = true
                }
        }
        if (_searchQuery.value.isNotBlank()) {
            setSearchQuery(_searchQuery.value)
        }
        refresh()
    }

    /** Single-select category filter; null is "All". */
    fun setCategoryFilter(category: NewsCategory?) {
        _categoryFilter.value = category
        savedStateHandle[KEY_CATEGORY_FILTER] = category?.name
    }

    /** Persists the manual Local news location; null/blank clears it. */
    fun setLocalLocation(location: String?) {
        launchPrefWrite("localLocation") { prefs.setLocalLocation(location) }
    }

    fun refresh() {
        if (_isRefreshing.value) return
        viewModelScope.launch {
            _isRefreshing.value = true
            try {
                val failed =
                    try {
                        repository.refresh { SourceCatalog.sources }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: IOException) {
                        Log.error(TAG, "Feed refresh failed", e)
                        listOf("all")
                    } catch (e: SQLiteException) {
                        Log.error(TAG, "Feed refresh database write failed", e)
                        listOf("all")
                    } catch (e: IllegalStateException) {
                        Log.error(TAG, "Feed refresh failed", e)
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
        readerJob =
            viewModelScope.launch {
                val bookmarked =
                    try {
                        repository.isBookmarked(url)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: SQLiteException) {
                        Log.error(TAG, "Failed to read bookmark state", e)
                        false
                    }
                if (readerUrl == url) _readerBookmarked.value = bookmarked
                try {
                    val body = repository.articleBody(url)
                    if (readerUrl == url) _readerBody.value = body
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    Log.error(TAG, "Failed to load article body", e)
                    if (readerUrl == url) _readerError.value = true
                } catch (e: SQLiteException) {
                    Log.error(TAG, "Failed to read or cache article body", e)
                    if (readerUrl == url) _readerError.value = true
                } catch (e: IllegalArgumentException) {
                    Log.error(TAG, "Invalid article URL", e)
                    if (readerUrl == url) _readerError.value = true
                } catch (e: IllegalStateException) {
                    Log.error(TAG, "Failed to load article body", e)
                    if (readerUrl == url) _readerError.value = true
                }
            }
    }

    fun toggleReaderBookmark() {
        val url = readerUrl ?: return
        launchBookmarkWrite {
            val next = !repository.isBookmarked(url)
            repository.setBookmarked(url, next)
            if (readerUrl == url) _readerBookmarked.value = next
        }
    }

    fun toggleBookmark(article: CachedArticle) {
        launchBookmarkWrite { repository.setBookmarked(article.url, !article.bookmarked) }
    }

    fun setReaderTextSp(sp: Int) {
        launchPrefWrite("readerTextSp") { prefs.setReaderTextSp(sp) }
    }

    fun setReaderSerif(serif: Boolean) {
        launchPrefWrite("readerSerif") { prefs.setReaderSerif(serif) }
    }

    private fun launchPrefWrite(
        label: String,
        block: suspend () -> Unit,
    ) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                Log.error(TAG, "Failed to save $label preference", e)
                AppMessages.show(getApplication<Application>().getString(R.string.error_save_preference))
            }
        }
    }

    private fun launchBookmarkWrite(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: SQLiteException) {
                Log.error(TAG, "Failed to update bookmark", e)
                AppMessages.show(getApplication<Application>().getString(R.string.error_update_bookmark))
            }
        }
    }

    /** Constants and saved-state keys for [NewsViewModel]. */
    companion object {
        private const val TAG = "NewsViewModel"
        const val SEARCH_DEBOUNCE_MS = 250L
        private const val KEY_CATEGORY_FILTER = "category_filter"
        private const val KEY_SEARCH_QUERY = "search_query"

        private fun restoreCategoryFilter(savedStateHandle: SavedStateHandle): NewsCategory? {
            val raw = savedStateHandle.get<String>(KEY_CATEGORY_FILTER) ?: return null
            return NewsCategory.entries.firstOrNull { it.name == raw }
        }
    }
}

private data class FeedCacheSnapshot(
    val allStories: List<Story>,
    val cachedByUrl: Map<String, CachedArticle>,
    val stories: List<Story>,
    val localLocation: String?,
)

/**
 * Every language installed on the device, as primary subtags: the
 * system locale list (Settings → Languages / region settings), which
 * carries all installed languages in user order — not only the
 * currently selected UI language (the app/resources locale alone
 * would give just the selected one).
 */
internal fun deviceLanguagePrimaries(context: android.content.Context): Set<String> {
    val localeList =
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            context.getSystemService(android.app.LocaleManager::class.java)?.systemLocales
                ?: android.content.res.Resources
                    .getSystem()
                    .configuration.locales
        } else {
            @Suppress("DEPRECATION")
            android.content.res.Resources
                .getSystem()
                .configuration.locales
        }
    val tags =
        (0 until localeList.size()).mapNotNull { i ->
            localeList.get(i)?.let { locale -> locale.toLanguageTag() + "|" + locale.language }
        }
    // Both the BCP-47 tag and the legacy Java code are fed through
    // the normaliser so e.g. Hebrew matches whether the OS reports
    // `he` or `iw`.
    return DeviceLanguages.primaryLanguages(tags.flatMap { it.split('|') })
}

/** Factory wiring the repository, prefs, and saved-state handle into [NewsViewModel]. */
class NewsViewModelFactory(
    private val application: Application,
    private val repository: NewsRepository,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(
        modelClass: Class<T>,
        extras: CreationExtras,
    ): T =
        NewsViewModel(
            application = application,
            repository = repository,
            prefs = NewsPrefs(application),
            savedStateHandle = extras.createSavedStateHandle(),
        ) as T

    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        NewsViewModel(application, repository, NewsPrefs(application)) as T
}
