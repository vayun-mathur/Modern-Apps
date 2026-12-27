package com.vayunmathur.news.platform

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.sqlite.SQLiteException
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.news.R
import com.vayunmathur.news.data.CachedArticle
import com.vayunmathur.news.data.FeedPrefsSnapshot
import com.vayunmathur.news.data.NewsPrefs
import com.vayunmathur.news.data.NewsRepository
import com.vayunmathur.news.domain.ArticleExtra
import com.vayunmathur.news.domain.CuratedFeed
import com.vayunmathur.news.domain.CuratedFeedExpr
import com.vayunmathur.news.domain.CuratedFeedQuery
import com.vayunmathur.news.domain.DeviceLanguages
import com.vayunmathur.news.domain.ExtractedArticle
import com.vayunmathur.news.domain.FeedArticle
import com.vayunmathur.news.domain.FeedRanking
import com.vayunmathur.news.domain.NewsCategory
import com.vayunmathur.news.domain.ParseResult
import com.vayunmathur.news.domain.SourceCatalog
import com.vayunmathur.news.domain.Story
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
import java.util.UUID

/**
 * UI state and actions for feed, curated feeds, reader and saved screens.
 *
 * Feed = stories. Grouping (`StoryGrouping`) is purely mechanical —
 * exact server `storyId` key only, no client-side grouping — computed
 * in-memory over the Room article cache per emission. A null category
 * filter with no active curated feed is "All". [FeedRanking] orders
 * stories by freshness-decayed coverage importance. Search hits surface
 * their whole story and keep search relevance order.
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

    private val _curatedFeeds = MutableStateFlow<List<CuratedFeed>>(emptyList())

    /** User-defined saved boolean curated feeds persisted in [NewsPrefs]. */
    val curatedFeeds: StateFlow<List<CuratedFeed>> = _curatedFeeds.asStateFlow()

    private val _activeCuratedFeedId =
        MutableStateFlow(savedStateHandle.get<String>(KEY_CURATED_FEED_ID)?.takeIf { it.isNotBlank() })

    /** Currently selected curated feed id, or null when browsing a built-in category / All. */
    val activeCuratedFeedId: StateFlow<String?> = _activeCuratedFeedId.asStateFlow()

    private val articleExtras = MutableStateFlow<Map<String, ArticleExtra>>(emptyMap())

    private val _suggestedSources = MutableStateFlow<List<String>>(emptyList())

    /** Top loaded source display names for clickable query builder suggestions. */
    val suggestedSources: StateFlow<List<String>> = _suggestedSources.asStateFlow()

    private val _suggestedTopics = MutableStateFlow(CorpusIndex.DEFAULT_SUGGESTED_TOPICS)

    /** Available category/topic slugs for clickable query builder suggestions. */
    val suggestedTopics: StateFlow<List<String>> = _suggestedTopics.asStateFlow()

    private val _hasLoaded = MutableStateFlow(false)

    /**
     * Flips true once the initial Room article cache and preferences have
     * emitted (even when empty), so startup navigation holds `Route.Loading`
     * until cached stories are ready instead of flashing an empty feed.
     */
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    private val _localLocation = MutableStateFlow<String?>(null)

    /** Manually picked Local news location; null = unset (all locals equal). */
    val localLocation: StateFlow<String?> = _localLocation.asStateFlow()

    private val corpusIndex = MutableStateFlow(CorpusIndex.EMPTY)
    private val _storiesById = MutableStateFlow<Map<String, Story>>(emptyMap())

    @Volatile private var lastPublishedFilterKey: FeedFilterKey? = null

    @Volatile private var lastHandledFeedRevision: Long = 0L

    private val _allStories = MutableStateFlow<List<Story>>(emptyList())

    /** All stories over the loaded cache (unfiltered), grouped once per corpus revision. */
    val allStories: StateFlow<List<Story>> = _allStories.asStateFlow()

    private val _corpusNotEmpty = MutableStateFlow(false)

    /** True once the unfiltered corpus holds at least one story (avoids collecting [allStories] in UI). */
    val corpusNotEmpty: StateFlow<Boolean> = _corpusNotEmpty.asStateFlow()

    private val _searchQuery = MutableStateFlow(savedStateHandle.get<String>(KEY_SEARCH_QUERY).orEmpty())
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()
    private val _searchResults = MutableStateFlow<List<CachedArticle>>(emptyList())

    private val activeCuratedState =
        combine(_curatedFeeds, _activeCuratedFeedId, articleExtras) { feeds, activeId, extras ->
            val feed = if (activeId != null) feeds.firstOrNull { it.id == activeId } else null
            CuratedFilterState(
                activeFeed = feed,
                articleExtras = if (feed != null) extras else emptyMap(),
            )
        }

    /**
     * Search composes with the category filter (and active curated feed via [searchStories]).
     * Search order stays relevance-ranked.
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

    /** Search hits expanded to their whole stories in O(hits), filtered by any active curated feed. */
    val searchStories: StateFlow<List<Story>> =
        combine(
            corpusIndex,
            searchResults,
            activeCuratedState,
        ) { index, hits, curated ->
            val expanded =
                orderedBySearchHitsFromIndex(
                    hitUrlsInRankOrder = hits.map { it.url },
                    storiesByArticleUrl = index.storiesByArticleUrl,
                    allowedLanguages = allowedLanguages,
                )
            val feed = curated.activeFeed ?: return@combine expanded
            when (val parsed = CuratedFeedQuery.parse(feed.query)) {
                is ParseResult.Error -> emptyList()
                is ParseResult.Success -> {
                    val now = System.currentTimeMillis()
                    expanded.filter { parsed.expr.matches(it, now, curated.articleExtras) }
                }
            }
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

    /** Feed stories filtered by active category or curated feed query, then ranked. */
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

    /** O(1) story-id index exposed for `StoryScreen`. */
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
        viewModelScope.launch {
            prefs.feedPrefs
                .catch { e ->
                    if (e is CancellationException) throw e
                    Log.error(TAG, "Failed to observe feed preferences", e)
                }.collect { snapshot ->
                    _localLocation.value = snapshot.localLocation
                    _curatedFeeds.value = snapshot.curatedFeeds
                    val activeId = _activeCuratedFeedId.value
                    if (activeId != null && snapshot.curatedFeeds.none { it.id == activeId }) {
                        _activeCuratedFeedId.value = null
                        savedStateHandle[KEY_CURATED_FEED_ID] = null
                    }
                }
        }
        viewModelScope.launch {
            combine(corpusIndex, _categoryFilter, _localLocation, activeCuratedState) {
                index,
                category,
                location,
                curated,
                ->
                FeedFilterKey(index, category, location, curated)
            }.collectLatest { key ->
                if (key.index === CorpusIndex.EMPTY && !_hasLoaded.value) return@collectLatest
                if (key == lastPublishedFilterKey) return@collectLatest
                val ranked =
                    withContext(Dispatchers.Default) {
                        filterAndRank(
                            languageMatchedStories = key.index.languageMatchedStories,
                            category = key.category,
                            location = key.location,
                            curated = key.curated,
                        )
                    }
                lastPublishedFilterKey = key
                _stories.value = ranked
            }
        }
        viewModelScope.launch {
            var needsFullHydration = false
            var startedEmpty = false
            try {
                val (initialPrefs, recentRows) =
                    withContext(Dispatchers.Default) {
                        coroutineScope {
                            val prefsDeferred =
                                async {
                                    runCatching { prefs.feedPrefs.first() }
                                        .getOrDefault(FeedPrefsSnapshot())
                                }
                            val rowsDeferred = async { repository.recentArticlesSnapshot(INITIAL_WINDOW_SIZE) }
                            prefsDeferred.await() to rowsDeferred.await()
                        }
                    }
                val initialLocation = initialPrefs.localLocation
                val initialCurated = initialPrefs.curatedFeeds
                _localLocation.value = initialLocation
                _curatedFeeds.value = initialCurated
                val activeId = _activeCuratedFeedId.value
                val activeFeed = if (activeId != null) initialCurated.firstOrNull { it.id == activeId } else null
                if (activeId != null && activeFeed == null) {
                    _activeCuratedFeedId.value = null
                    savedStateHandle[KEY_CURATED_FEED_ID] = null
                }
                if (recentRows.isEmpty()) {
                    startedEmpty = true
                    _isRefreshing.value = true
                } else {
                    val phase1Index =
                        withContext(Dispatchers.Default) {
                            buildCorpusIndex(recentRows, allowedLanguages)
                        }
                    val phase1Category = _categoryFilter.value
                    val phase1Curated =
                        CuratedFilterState(
                            activeFeed = activeFeed,
                            articleExtras = if (activeFeed != null) articleExtras.value else emptyMap(),
                        )
                    val phase1Ranked =
                        withContext(Dispatchers.Default) {
                            filterAndRank(
                                languageMatchedStories = phase1Index.languageMatchedStories,
                                category = phase1Category,
                                location = initialLocation,
                                curated = phase1Curated,
                            )
                        }
                    lastPublishedFilterKey = FeedFilterKey(phase1Index, phase1Category, initialLocation, phase1Curated)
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
            refreshInternal(alreadyMarkedRefreshing = startedEmpty)
            loadArticleExtras()
            if (needsFullHydration) {
                reloadFullCorpus()
            }
            viewModelScope.launch {
                repository.bodyRevision.drop(1).collectLatest { loadArticleExtras() }
            }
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

    private suspend fun loadArticleExtras() {
        try {
            articleExtras.value = withContext(Dispatchers.Default) { repository.articleExtrasSnapshot() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SQLiteException) {
            Log.error(TAG, "Failed to load cached bylines", e)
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
        _suggestedSources.value = index.suggestedSources
        _suggestedTopics.value = index.suggestedTopics
    }

    private fun filterAndRank(
        languageMatchedStories: List<Story>,
        category: NewsCategory?,
        location: String?,
        curated: CuratedFilterState,
    ): List<Story> {
        if (languageMatchedStories.isEmpty()) return emptyList()
        val activeFeed = curated.activeFeed
        val filtered =
            if (activeFeed != null) {
                when (val parsed = CuratedFeedQuery.parse(activeFeed.query)) {
                    is ParseResult.Error -> return emptyList()
                    is ParseResult.Success -> {
                        val now = System.currentTimeMillis()
                        languageMatchedStories.filter {
                            parsed.expr.matches(it, now, curated.articleExtras)
                        }
                    }
                }
            } else if (category == null) {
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

    /** Single-select category filter; null is "All". Clears any active curated feed selection. */
    fun setCategoryFilter(category: NewsCategory?) {
        _activeCuratedFeedId.value = null
        savedStateHandle[KEY_CURATED_FEED_ID] = null
        _categoryFilter.value = category
        savedStateHandle[KEY_CATEGORY_FILTER] = category?.name
    }

    /** Selects the curated feed with [id] (clears category filter), or clears curated selection when null. */
    fun selectCuratedFeed(id: String?) {
        val clean = id?.takeIf { it.isNotBlank() }
        if (clean != null) {
            _categoryFilter.value = null
            savedStateHandle[KEY_CATEGORY_FILTER] = null
        }
        _activeCuratedFeedId.value = clean
        savedStateHandle[KEY_CURATED_FEED_ID] = clean
    }

    /** Looks up a saved curated feed by [id], or null if absent. */
    fun curatedFeedById(id: String?): CuratedFeed? =
        if (id == null) null else _curatedFeeds.value.firstOrNull { it.id == id }

    /** Counts how many currently loaded language-matched stories match [expr]. */
    fun countCuratedFeedMatches(
        expr: CuratedFeedExpr,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): Int {
        val stories = corpusIndex.value.languageMatchedStories
        if (stories.isEmpty()) return 0
        val extras = articleExtras.value
        var count = 0
        for (story in stories) {
            if (expr.matches(story, nowEpochMs, extras)) count++
        }
        return count
    }

    /** Creates or updates a curated feed, selects it, and persists it in [NewsPrefs]. */
    fun saveCuratedFeed(
        id: String?,
        name: String,
        query: String,
    ): String {
        val cleanName = name.trim()
        val cleanQuery = query.trim()
        val existing = id?.let { target -> _curatedFeeds.value.firstOrNull { it.id == target } }
        val targetId = existing?.id ?: id?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        val feed =
            CuratedFeed(
                id = targetId,
                name = cleanName,
                query = cleanQuery,
                createdAt = existing?.createdAt ?: System.currentTimeMillis(),
            )
        val current = _curatedFeeds.value
        val idx = current.indexOfFirst { it.id == targetId }
        _curatedFeeds.value =
            if (idx >= 0) {
                current.toMutableList().apply { this[idx] = feed }
            } else {
                current + feed
            }
        selectCuratedFeed(targetId)
        launchPrefWrite("curatedFeeds") { prefs.upsertCuratedFeed(feed) }
        return targetId
    }

    /** Deletes the curated feed with [id], clearing selection if it was active. */
    fun deleteCuratedFeed(id: String) {
        if (_activeCuratedFeedId.value == id) {
            _activeCuratedFeedId.value = null
            savedStateHandle[KEY_CURATED_FEED_ID] = null
        }
        _curatedFeeds.value = _curatedFeeds.value.filterNot { it.id == id }
        launchPrefWrite("curatedFeeds") { prefs.deleteCuratedFeed(id) }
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
                val refreshed =
                    try {
                        repository.refresh(
                            allowedLanguages = allowedLanguages,
                            onFreshFeedParsed = { freshArticles ->
                                publishFreshFeedArticles(freshArticles)
                                publishedDirectly = true
                            },
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: IOException) {
                        Log.error(TAG, "Feed refresh failed", e)
                        false
                    } catch (e: SQLiteException) {
                        Log.error(TAG, "Feed refresh database write failed", e)
                        false
                    } catch (e: IllegalStateException) {
                        Log.error(TAG, "Feed refresh failed", e)
                        false
                    }
                val revAfter = repository.feedRevision.value
                if (revAfter > revBefore) {
                    if (!publishedDirectly) {
                        reloadFullCorpus()
                    }
                    lastHandledFeedRevision = revAfter
                }
                _refreshFailed.value = !refreshed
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
        val activeId = _activeCuratedFeedId.value
        val activeFeed = if (activeId != null) _curatedFeeds.value.firstOrNull { it.id == activeId } else null
        val curated =
            CuratedFilterState(
                activeFeed = activeFeed,
                articleExtras = if (activeFeed != null) articleExtras.value else emptyMap(),
            )
        val (index, ranked) =
            withContext(Dispatchers.Default) {
                val built =
                    buildCorpusIndexFromFreshFeed(
                        freshArticles = freshArticles,
                        existingByUrl = existingByUrl,
                        bookmarkedUrls = currentBookmarks,
                        allowedLanguages = allowedLanguages,
                    )
                val ordered = filterAndRank(built.languageMatchedStories, category, location, curated)
                built to ordered
            }
        lastPublishedFilterKey = FeedFilterKey(index, category, location, curated)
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
        private const val KEY_CURATED_FEED_ID = "curated_feed_id"
        private const val KEY_SEARCH_QUERY = "search_query"

        private fun restoreCategoryFilter(savedStateHandle: SavedStateHandle): NewsCategory? {
            val raw = savedStateHandle.get<String>(KEY_CATEGORY_FILTER) ?: return null
            return NewsCategory.entries.firstOrNull { it.name == raw }
        }
    }
}

private data class CuratedFilterState(
    val activeFeed: CuratedFeed?,
    val articleExtras: Map<String, ArticleExtra>,
)

private data class FeedFilterKey(
    val index: CorpusIndex,
    val category: NewsCategory?,
    val location: String?,
    val curated: CuratedFilterState,
)
