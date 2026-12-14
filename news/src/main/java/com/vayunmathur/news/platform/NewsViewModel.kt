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
import com.vayunmathur.news.data.toCachedArticle
import com.vayunmathur.news.data.toFeedArticle
import com.vayunmathur.news.domain.DeviceLanguages
import com.vayunmathur.news.domain.ExtractedArticle
import com.vayunmathur.news.domain.FeedArticle
import com.vayunmathur.news.domain.FeedRanking
import com.vayunmathur.news.domain.NewsCategory
import com.vayunmathur.news.domain.SourceCatalog
import com.vayunmathur.news.domain.Story
import com.vayunmathur.news.domain.StoryGrouping
import com.vayunmathur.news.domain.orderedBySearchHitsFromIndex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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

    private val corpusIndex = MutableStateFlow(CorpusIndex.EMPTY)
    private val _storiesById = MutableStateFlow<Map<String, Story>>(emptyMap())

    @Volatile private var lastPublishedRankKey: Triple<CorpusIndex, NewsCategory?, String?>? = null

    @Volatile private var lastHandledFeedRevision: Long = 0L

    private val _allStories = MutableStateFlow<List<Story>>(emptyList())

    /**
     * All stories over the loaded cache (unfiltered), grouped once per
     * corpus revision off the main thread.
     */
    val allStories: StateFlow<List<Story>> = _allStories.asStateFlow()

    private val _corpusNotEmpty = MutableStateFlow(false)

    /** True once the unfiltered corpus holds at least one story (avoids collecting [allStories] in UI). */
    val corpusNotEmpty: StateFlow<Boolean> = _corpusNotEmpty.asStateFlow()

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
            if (results.isEmpty()) return@combine emptyList()
            val localIds =
                if (category == NewsCategory.LOCAL) SourceCatalog.localSourceIdsFor(location) else null
            results.filter { article ->
                if (!DeviceLanguages.allows(
                        article.language ?: SourceCatalog.byId(article.sourceId)?.language,
                        allowedLanguages,
                    )
                ) {
                    return@filter false
                }
                // Topic tabs also accept the server's headline topics, as in Story.matchesFeedFilter.
                if (category == NewsCategory.LOCAL) {
                    localIds != null && article.sourceId in localIds
                } else if ((category == NewsCategory.SCIENCE || category == NewsCategory.TECHNOLOGY) &&
                    article.topics.isNotEmpty() &&
                    category.name.lowercase() in article.topics.split(",").map { it.trim() }
                ) {
                    true
                } else {
                    SourceCatalog.matchesFeedFilter(article.sourceId, category, location)
                }
            }
        }.flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Search hits expanded to their whole stories in O(hits) via the pre-built URL index. */
    val searchStories: StateFlow<List<Story>> =
        combine(
            corpusIndex,
            searchResults,
        ) { index, hits ->
            orderedBySearchHitsFromIndex(
                hitUrlsInRankOrder = hits.map { it.url },
                storiesByArticleUrl = index.storiesByArticleUrl,
                allowedLanguages = allowedLanguages,
            )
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
                        val loaded = corpusIndex.value.cachedByUrl.values
                        repository.search(query, inMemoryArticles = loaded.ifEmpty { null })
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

    /** O(1) story lookup by id from the loaded corpus, or null (story page lookup). */
    fun storyById(storyId: String): Story? = corpusIndex.value.storiesById[storyId]

    /** O(1) story-id index exposed for [com.vayunmathur.news.ui.StoryScreen]. */
    val storiesById: StateFlow<Map<String, Story>> = _storiesById.asStateFlow()

    /** Live set of bookmarked article URLs (backed by the tiny bookmarked index). */
    val bookmarkedUrls: StateFlow<Set<String>> =
        repository.bookmarkedUrls
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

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
        // Keep localLocation live from DataStore without blocking startup on it.
        viewModelScope.launch {
            prefs.localLocation
                .catch { e ->
                    if (e is CancellationException) throw e
                    Log.error(TAG, "Failed to observe local location", e)
                }.collect { _localLocation.value = it }
        }
        // Cancellable filter+rank pipeline: tapping a new category chip immediately
        // cancels any in-flight ranking work instead of queueing behind it.
        viewModelScope.launch {
            combine(corpusIndex, _categoryFilter, _localLocation) { index, category, location ->
                Triple(index, category, location)
            }.collectLatest { key ->
                val (index, category, location) = key
                if (index === CorpusIndex.EMPTY && !_hasLoaded.value) return@collectLatest
                if (key == lastPublishedRankKey) return@collectLatest
                val ranked =
                    withContext(Dispatchers.Default) {
                        filterAndRank(index.languageMatchedStories, category, location)
                    }
                lastPublishedRankKey = key
                _stories.value = ranked
            }
        }
        // Two-phase cold start: load a fast recent window first so cached stories
        // exit Route.Loading immediately, THEN launch refresh() and full-corpus
        // hydration in the background so saved data is visible while fetching.
        // On an empty DB, mark isRefreshing = true BEFORE flipping hasLoaded so
        // FeedScreen never flashes "No articles yet." before refresh starts.
        viewModelScope.launch {
            var needsFullHydration = false
            var startedEmpty = false
            try {
                val (initialLocation, recentRows) =
                    withContext(Dispatchers.Default) {
                        coroutineScope {
                            val locDeferred =
                                async {
                                    runCatching { prefs.localLocation.first() }.getOrNull()
                                }
                            val rowsDeferred =
                                async {
                                    repository.recentArticlesSnapshot(INITIAL_WINDOW_SIZE)
                                }
                            locDeferred.await() to rowsDeferred.await()
                        }
                    }
                _localLocation.value = initialLocation
                if (recentRows.isEmpty()) {
                    startedEmpty = true
                    _isRefreshing.value = true
                } else {
                    val phase1Index =
                        withContext(Dispatchers.Default) {
                            buildCorpusIndex(recentRows, allowedLanguages)
                        }
                    val phase1Category = _categoryFilter.value
                    val phase1Ranked =
                        withContext(Dispatchers.Default) {
                            filterAndRank(phase1Index.languageMatchedStories, phase1Category, initialLocation)
                        }
                    lastPublishedRankKey = Triple(phase1Index, phase1Category, initialLocation)
                    publishCorpusIndex(phase1Index)
                    _stories.value = phase1Ranked
                    needsFullHydration = recentRows.size >= INITIAL_WINDOW_SIZE
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SQLiteException) {
                Log.error(TAG, "Initial feed cache load failed", e)
            } catch (e: IOException) {
                Log.error(TAG, "Initial feed cache load failed", e)
            } finally {
                _hasLoaded.value = true
            }
            // Start background network refresh ONLY after cached data has rendered.
            refreshInternal(alreadyMarkedRefreshing = startedEmpty)
            if (needsFullHydration) {
                reloadFullCorpus()
            }
            // Reload once per externally committed feed revision (never on bookmark toggles
            // or revisions already published straight from memory during refresh).
            repository.feedRevision
                .drop(1)
                .collectLatest { rev ->
                    if (rev > lastHandledFeedRevision) {
                        reloadFullCorpus()
                        lastHandledFeedRevision = rev
                    }
                }
        }
        if (_searchQuery.value.isNotBlank()) {
            setSearchQuery(_searchQuery.value)
        }
    }

    private suspend fun reloadFullCorpus() {
        try {
            val index =
                withContext(Dispatchers.Default) {
                    buildCorpusIndex(repository.allArticlesSnapshot(), allowedLanguages)
                }
            publishCorpusIndex(index)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SQLiteException) {
            Log.error(TAG, "Full feed cache hydration failed", e)
        } catch (e: IOException) {
            Log.error(TAG, "Full feed cache hydration failed", e)
        }
    }

    private fun publishCorpusIndex(index: CorpusIndex) {
        corpusIndex.value = index
        _storiesById.value = index.storiesById
        _allStories.value = index.allStories
        _corpusNotEmpty.value = index.allStories.isNotEmpty()
        _cachedByUrl.value = index.cachedByUrl
    }

    private fun filterAndRank(
        languageMatchedStories: List<Story>,
        category: NewsCategory?,
        location: String?,
    ): List<Story> {
        if (languageMatchedStories.isEmpty()) return emptyList()
        val filtered =
            if (category == null) {
                languageMatchedStories
            } else {
                val localIds =
                    if (category == NewsCategory.LOCAL) SourceCatalog.localSourceIdsFor(location) else null
                if (category == NewsCategory.LOCAL && localIds.isNullOrEmpty()) {
                    return emptyList()
                }
                languageMatchedStories.filter { it.matchesFeedFilter(category, location, localIds) }
            }
        return FeedRanking.rankGroupedStories(filtered)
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
        refreshInternal(alreadyMarkedRefreshing = false)
    }

    private fun refreshInternal(alreadyMarkedRefreshing: Boolean) {
        if (!alreadyMarkedRefreshing && _isRefreshing.value) return
        viewModelScope.launch {
            _isRefreshing.value = true
            var publishedDirectly = false
            val revBefore = repository.feedRevision.value
            try {
                val failed =
                    try {
                        repository.refresh(
                            allowedLanguages = allowedLanguages,
                            onFreshFeedParsed = { freshArticles ->
                                publishFreshFeedArticles(freshArticles)
                                publishedDirectly = true
                            },
                        ) { SourceCatalog.sources }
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
                val revAfter = repository.feedRevision.value
                if (revAfter > revBefore) {
                    if (!publishedDirectly) {
                        // Fallback crawl or non-streaming path: reload BEFORE clearing isRefreshing
                        // so FeedScreen never flashes "No articles yet." while reloading.
                        reloadFullCorpus()
                    }
                    lastHandledFeedRevision = revAfter
                }
                _refreshFailed.value = failed.isNotEmpty()
            } finally {
                _isRefreshing.value = false
            }
        }
    }

    /** Publishes freshly parsed server articles straight to the UI before Room finishes persisting. */
    private suspend fun publishFreshFeedArticles(freshArticles: List<FeedArticle>) {
        val currentBookmarks = bookmarkedUrls.value
        val existingByUrl = corpusIndex.value.cachedByUrl
        val category = _categoryFilter.value
        val location = _localLocation.value
        val (index, ranked) =
            withContext(Dispatchers.Default) {
                val built =
                    buildCorpusIndexFromFreshFeed(
                        freshArticles = freshArticles,
                        existingByUrl = existingByUrl,
                        bookmarkedUrls = currentBookmarks,
                        allowedLanguages = allowedLanguages,
                    )
                val ordered = filterAndRank(built.languageMatchedStories, category, location)
                built to ordered
            }
        lastPublishedRankKey = Triple(index, category, location)
        publishCorpusIndex(index)
        _stories.value = ranked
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
        toggleBookmarkByUrl(article.url, currentBookmarked = article.bookmarked)
    }

    /** Toggles bookmark for [url] without copying or reloading the story corpus. */
    fun toggleBookmarkByUrl(
        url: String,
        currentBookmarked: Boolean? = null,
    ) {
        launchBookmarkWrite {
            val current = currentBookmarked ?: (url in bookmarkedUrls.value)
            val next = !current
            repository.setBookmarked(url, next)
            if (readerUrl == url) _readerBookmarked.value = next
        }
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
        internal const val INITIAL_WINDOW_SIZE = 3_000
        private const val KEY_CATEGORY_FILTER = "category_filter"
        private const val KEY_SEARCH_QUERY = "search_query"

        private fun restoreCategoryFilter(savedStateHandle: SavedStateHandle): NewsCategory? {
            val raw = savedStateHandle.get<String>(KEY_CATEGORY_FILTER) ?: return null
            return NewsCategory.entries.firstOrNull { it.name == raw }
        }
    }
}

private class CorpusIndex(
    val allStories: List<Story>,
    val languageMatchedStories: List<Story>,
    val storiesById: Map<String, Story>,
    val storiesByArticleUrl: Map<String, Story>,
    val cachedByUrl: Map<String, CachedArticle>,
) {
    companion object {
        val EMPTY =
            CorpusIndex(
                allStories = emptyList(),
                languageMatchedStories = emptyList(),
                storiesById = emptyMap(),
                storiesByArticleUrl = emptyMap(),
                cachedByUrl = emptyMap(),
            )
    }
}

private fun buildCorpusIndexFromFreshFeed(
    freshArticles: List<FeedArticle>,
    existingByUrl: Map<String, CachedArticle>,
    bookmarkedUrls: Set<String>,
    allowedLanguages: Set<String>,
): CorpusIndex {
    if (freshArticles.isEmpty()) return CorpusIndex.EMPTY
    val now = System.currentTimeMillis()
    val mergedCached = HashMap<String, CachedArticle>(((existingByUrl.size + freshArticles.size) * 4) / 3 + 1)
    mergedCached.putAll(existingByUrl)
    val mergedFeed = ArrayList<FeedArticle>(mergedCached.size + freshArticles.size)
    val freshUrls = HashSet<String>((freshArticles.size * 4) / 3 + 1)
    for (article in freshArticles) {
        freshUrls.add(article.url)
        val bookmarked = article.url in bookmarkedUrls || existingByUrl[article.url]?.bookmarked == true
        mergedCached[article.url] = article.toCachedArticle(fetchedAtMillis = now, bookmarked = bookmarked)
        mergedFeed.add(article)
    }
    if (existingByUrl.isNotEmpty()) {
        for ((url, oldRow) in existingByUrl) {
            if (url !in freshUrls) mergedFeed.add(oldRow.toFeedArticle())
        }
    }
    val allStories = StoryGrouping.group(mergedFeed)
    val languageMatched =
        if (allowedLanguages.isEmpty()) {
            allStories
        } else {
            allStories.filter { it.matchesLanguages(allowedLanguages) }
        }
    val storiesById = HashMap<String, Story>((allStories.size * 4) / 3 + 1)
    val storiesByArticleUrl = HashMap<String, Story>((mergedFeed.size * 4) / 3 + 1)
    for (story in allStories) {
        storiesById[story.id] = story
        for (article in story.articles) {
            storiesByArticleUrl[article.url] = story
        }
    }
    return CorpusIndex(
        allStories = allStories,
        languageMatchedStories = languageMatched,
        storiesById = storiesById,
        storiesByArticleUrl = storiesByArticleUrl,
        cachedByUrl = mergedCached,
    )
}

private fun buildCorpusIndex(
    rows: List<CachedArticle>,
    allowedLanguages: Set<String>,
): CorpusIndex {
    if (rows.isEmpty()) return CorpusIndex.EMPTY
    val feedArticles = ArrayList<com.vayunmathur.news.domain.FeedArticle>(rows.size)
    val cachedByUrl = HashMap<String, CachedArticle>((rows.size * 4) / 3 + 1)
    for (row in rows) {
        feedArticles.add(row.toFeedArticle())
        cachedByUrl[row.url] = row
    }
    val allStories = StoryGrouping.group(feedArticles)
    val languageMatched =
        if (allowedLanguages.isEmpty()) {
            allStories
        } else {
            allStories.filter { it.matchesLanguages(allowedLanguages) }
        }
    val storiesById = HashMap<String, Story>((allStories.size * 4) / 3 + 1)
    val storiesByArticleUrl = HashMap<String, Story>((rows.size * 4) / 3 + 1)
    for (story in allStories) {
        storiesById[story.id] = story
        for (article in story.articles) {
            storiesByArticleUrl[article.url] = story
        }
    }
    return CorpusIndex(
        allStories = allStories,
        languageMatchedStories = languageMatched,
        storiesById = storiesById,
        storiesByArticleUrl = storiesByArticleUrl,
        cachedByUrl = cachedByUrl,
    )
}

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
