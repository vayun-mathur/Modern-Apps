package com.vayunmathur.uniflix.platform

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.friendlyError
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.uniflix.data.AddonPrefs
import com.vayunmathur.uniflix.data.AddonStreamProvider
import com.vayunmathur.uniflix.data.JsStreamProvider
import com.vayunmathur.uniflix.data.ContinueWatchingEntry
import com.vayunmathur.uniflix.data.TitleNote
import com.vayunmathur.uniflix.data.TmdbApi
import com.vayunmathur.uniflix.data.UniflixRepository
import com.vayunmathur.uniflix.data.WatchlistEntry
import com.vayunmathur.uniflix.data.watchKey
import com.vayunmathur.uniflix.domain.Episode
import com.vayunmathur.uniflix.domain.AddonKind
import com.vayunmathur.uniflix.domain.InstalledAddon
import com.vayunmathur.uniflix.domain.JsPluginManifest
import com.vayunmathur.uniflix.domain.MediaDetail
import com.vayunmathur.uniflix.domain.MediaType
import com.vayunmathur.uniflix.domain.PluginRegistry
import com.vayunmathur.uniflix.domain.ResolutionResult
import com.vayunmathur.uniflix.domain.StreamProvider
import com.vayunmathur.uniflix.domain.VideoSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Builds the live [PluginRegistry] from installed addons. Public
 * implementations stay pure-HTTP; a private native-plugin overlay can swap
 * this factory to also register its own provider.
 */
fun interface RegistryFactory {
    suspend fun current(repository: UniflixRepository, prefs: AddonPrefs): PluginRegistry

    /** Shared constants and helpers for RegistryFactory. */
    companion object {
        val HttpAddons = RegistryFactory { repository, prefs ->
            val entities = repository.enabledAddons.first()
            val defaultId = prefs.defaultAddonDbId.first()
            PluginRegistry.ordered(
                entities = entities.map {
                    InstalledAddon(
                        dbId = it.dbId,
                        addonId = it.addonId,
                        enabled = it.enabled,
                        baseUrl = it.baseUrl,
                        name = it.name,
                        version = it.version,
                        priority = it.priority,
                    )
                },
                defaultDbId = defaultId,
                // Manifests were validated at install/refresh time; playback
                // uses only the stored base URL + name, no network fetch here.
                build = { installed ->
                    AddonStreamProvider(baseUrl = installed.baseUrl, displayName = installed.name)
                },
            )
        }

        /** Installed addons of both kinds: HTTP URL addons + JS plugins. */
        val AllInstalled: RegistryFactory = allInstalled()

        /**
         * [AllInstalled] with a caller-supplied catalog title lookup, so a
         * caller that already has the detail on screen can serve the
         * plugin's title/year from it instead of re-fetching (and silently
         * losing the title when that re-fetch fails).
         */
        fun allInstalled(
            titleFor: suspend (tmdbId: Int, mediaType: MediaType) -> Pair<String, Int?>? =
                { tmdbId, mediaType ->
                    val api = TmdbApi()
                    val detail = when (mediaType) {
                        MediaType.MOVIE -> api.movieDetail(tmdbId)
                        MediaType.TV -> api.tvDetail(tmdbId)
                    }
                    detail.title to detail.year
                },
        ): RegistryFactory = RegistryFactory { repository, prefs ->
            val entities = repository.enabledAddons.first()
            val defaultId = prefs.defaultAddonDbId.first()
            PluginRegistry.ordered(
                entities = entities.map {
                    InstalledAddon(
                        dbId = it.dbId,
                        addonId = it.addonId,
                        enabled = it.enabled,
                        baseUrl = it.baseUrl,
                        name = it.name,
                        version = it.version,
                        priority = it.priority,
                        kind = it.kind,
                        jsSource = it.jsSource,
                        configJson = it.configJson,
                    )
                },
                defaultDbId = defaultId,
                build = { installed ->
                    if (installed.kind == AddonKind.JS) {
                        runCatching {
                            val manifest = JsPluginManifest.parse(installed.jsSource)
                            JsStreamProvider(
                                manifest = manifest,
                                displayName = installed.name,
                                configJson = installed.configJson,
                                // Persist a session refreshed inside resolve()
                                // (re-login) into this addon's stored config;
                                // the saver re-reads the current config, so
                                // this captured snapshot is never written back.
                                onSaveConfig = addonConfigSaver(repository, installed.dbId)::save,
                                // Keyless catalog: the TMDB key stays on the
                                // server proxy; plugins only ever see titles.
                                titleFor = titleFor,
                            )
                        }.getOrNull()
                    } else {
                        AddonStreamProvider(baseUrl = installed.baseUrl, displayName = installed.name)
                    }
                },
            )
        }
    }
}

/** Cap for [DetailUiState.resolveError], matching the `pluginErrorText` cap. */
private const val MAX_RESOLVE_ERROR_CHARS = 280
private const val ELLIPSIS_RESERVE_CHARS = 3

/**
 * Caps detail-path error text like `pluginErrorText`: verbatim up to
 * [MAX_RESOLVE_ERROR_CHARS], truncated with an ellipsis beyond. Applied
 * after the provider-actionable mapping in `toStateError`, so authored
 * provider reasons keep their wording, only bounded in length.
 */
internal fun capDetailErrorText(text: String): String =
    if (text.length > MAX_RESOLVE_ERROR_CHARS) {
        text.take(MAX_RESOLVE_ERROR_CHARS - ELLIPSIS_RESERVE_CHARS).trimEnd() + "…"
    } else {
        text
    }
/**
 * Resolve-failure text: a single addon keeps its (authored) reason, while
 * several failures list every provider's short reason so the viewer can tell
 * which addons to fix instead of seeing only the first one's failure.
 */
/** Per-provider reason cap in [allFailedMessage], mirroring the plugin error cap. */
private const val MAX_PROVIDER_REASON_CHARS = 280

/**
 * One provider reason for display: single line (the multi-provider list is
 * newline-joined) and capped. Provider text is surfaced only through the
 * caller's mapping, and this bound keeps an unbounded provider string from
 * flooding the error panel.
 */
private fun providerReason(reason: String): String =
    reason.replace(Regex("\\s*\\n\\s*"), " ").trim().take(MAX_PROVIDER_REASON_CHARS)

internal fun allFailedMessage(
    errorsByAddon: Map<String, String>,
    failuresByAddon: Map<String, Throwable>,
    describe: (Throwable) -> String,
): String {
    if (errorsByAddon.isEmpty()) return "Unknown error"
    if (errorsByAddon.size == 1) {
        return providerReason(
            failuresByAddon.values.firstOrNull()?.let(describe)
                ?: errorsByAddon.values.first(),
        )
    }
    return errorsByAddon.entries.joinToString("\n") { (addonId, error) ->
        "$addonId: ${providerReason(failuresByAddon[addonId]?.let(describe) ?: error)}"
    }
}

/** Detail: TMDB detail + seasons, watchlist toggle, provider resolution, local notes. */
data class DetailUiState(
    val loading: Boolean = false,
    val detail: MediaDetail? = null,
    val episodes: List<Episode> = emptyList(),
    val selectedSeason: Int = 1,
    val watchlisted: Boolean = false,
    val source: VideoSource? = null,
    /** Addon that produced [source]; null before the first successful resolve. */
    val sourceAddonId: String? = null,
    /** Whether the one automatic next-provider fallback was already spent. */
    val providerFallbackAttempted: Boolean = false,
    val resolving: Boolean = false,
    val providerMissing: Boolean = false,
    /** Healthy servers for the in-player server picker. */
    val servers: List<String> = emptyList(),
    /** Server pinned by the picker; null means the provider's default. */
    val selectedServer: String? = null,
    /** Last resolve failure, surfaced in the player instead of a bare spinner. */
    val resolveError: String? = null,
    /** Why the automatic provider fallback failed, shown beside the original error. */
    val fallbackError: String? = null,
    /** Saved position to start from; Navigation fills this before resolve. */
    val startPositionMs: Long = 0L,
    /** Viewer's persisted subtitle language; null means subtitles default Off. */
    val preferredSubtitleLanguage: String? = null,
    /** Viewer's persisted audio language; null means the player's default track. */
    val preferredAudioLanguage: String? = null,
)

/** Detail View Model: a application implementation for detail view model. */
class DetailViewModel(app: Application) : AndroidViewModel(app) {
    private val api = TmdbApi()
    private val repository = UniflixRepository.get(app)
    private val addonPrefs = AddonPrefs(app)

    /** Shared constants and helpers for DetailViewModel. */
    companion object {
        private const val TAG = "DetailViewModel"
    }

    /** Builds the live registry from installed addons; override in tests. */
    var registryFactory: RegistryFactory = RegistryFactory.AllInstalled

    /** Back-compat hook for tests: bypasses installed addons with a fixed set. */
    var streamProviders: List<StreamProvider>? = null

    private var loadJob: Job? = null
    private var seasonJob: Job? = null
    private var resolveJob: Job? = null

    /** Last detail this ViewModel loaded, kept for plugin resolution. */
    private var lastLoadedDetail: MediaDetail? = null

    /** Title/year of the loaded detail for [tmdbId], or null when not loaded. */
    fun cachedCatalogTitle(tmdbId: Int, mediaType: MediaType): Pair<String, Int?>? =
        lastLoadedDetail
            ?.takeIf { it.tmdbId == tmdbId && it.mediaType == mediaType }
            ?.let { it.title to it.year }

    /**
     * Catalog title/year for a plugin resolve: the detail already on
     * screen when there is one, otherwise a fresh catalog fetch.
     * Null when neither is available (the plugin then gets no title).
     */
    suspend fun catalogTitleForResolve(tmdbId: Int, mediaType: MediaType): Pair<String, Int?>? {
        cachedCatalogTitle(tmdbId, mediaType)?.let { return it }
        return try {
            val detail = when (mediaType) {
                MediaType.MOVIE -> api.movieDetail(tmdbId)
                MediaType.TV -> api.tvDetail(tmdbId)
            }
            detail.title to detail.year
        } catch (e: CancellationException) {
            throw e
        } catch (
            @Suppress("TooGenericExceptionCaught")
            e: Throwable,
        ) {
            Log.status(TAG, "Catalog title fallback fetch failed for $mediaType:$tmdbId: ${e.message}")
            null
        }
    }

    var state by mutableStateOf(DetailUiState())
        private set

    init {
        viewModelScope.launch {
            addonPrefs.subtitleLanguage.collect {
                state = state.copy(preferredSubtitleLanguage = it)
            }
        }
        viewModelScope.launch {
            addonPrefs.audioLanguage.collect {
                state = state.copy(preferredAudioLanguage = it)
            }
        }
    }

    /** Persists the viewer's subtitle language choice for the next stream. */
    fun setPreferredSubtitleLanguage(language: String?) {
        state = state.copy(preferredSubtitleLanguage = language)
        viewModelScope.launch { addonPrefs.setSubtitleLanguage(language) }
    }

    /** Persists the viewer's audio language choice for the next stream. */
    fun setPreferredAudioLanguage(language: String?) {
        state = state.copy(preferredAudioLanguage = language)
        viewModelScope.launch { addonPrefs.setAudioLanguage(language) }
    }

    /**
     * Maps a resolve failure to the text stored in [DetailUiState.resolveError].
     *
     * Providers raise their known conditions with `error(...)`
     * (AddonStreamProvider's "Addon 'X' has no streams for this title",
     * "returned <status>: <server reason>", JsStreamProvider's wrapped
     * reasons): those are addon/server-authored and actionable, so keep
     * them verbatim. Every other throwable is a genuine caught exception -
     * never surface its raw text, map it through [friendlyError] instead.
     * (Same contract as securemail's toStateError.)
     */
    private fun Throwable.toStateError(): String = capDetailErrorText(
        (this as? IllegalStateException)?.message?.takeIf { it.isNotBlank() }
            ?: getApplication<Application>().friendlyError(this),
    )

    fun notesFor(tmdbId: Int, mediaType: MediaType) =
        repository.notesFor(tmdbId, mediaType.name.lowercase())

    private data class InitialSeasonResult(
        val selectedSeason: Int,
        val episodes: List<Episode>,
        val error: Throwable?,
    )

    private suspend fun loadInitialSeason(
        mediaType: MediaType,
        tmdbId: Int,
        detail: MediaDetail,
        preferredSeason: Int?,
    ): InitialSeasonResult {
        if (mediaType != MediaType.TV) return InitialSeasonResult(1, emptyList(), null)
        val savedSeason = preferredSeason?.takeIf { pref -> detail.seasons.any { it.seasonNumber == pref } }
        val selectedSeason = savedSeason
            ?: detail.seasons.firstOrNull { it.seasonNumber > 0 }?.seasonNumber
            ?: detail.seasons.firstOrNull()?.seasonNumber ?: 1
        return try {
            InitialSeasonResult(selectedSeason, api.seasonEpisodes(tmdbId, selectedSeason), null)
        } catch (e: CancellationException) {
            throw e
        } catch (
            @Suppress("TooGenericExceptionCaught")
            e: Throwable,
        ) {
            InitialSeasonResult(selectedSeason, emptyList(), e)
        }
    }

    fun load(mediaType: MediaType, tmdbId: Int, preferredSeason: Int? = null) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            state = state.copy(loading = true)
            try {
                val detail = when (mediaType) {
                    MediaType.MOVIE -> api.movieDetail(tmdbId)
                    MediaType.TV -> api.tvDetail(tmdbId)
                }
                val watchlisted = repository.isWatchlisted(
                    watchKey(tmdbId, mediaType.name.lowercase()),
                )
                // Episodes are isolated from the detail itself: one
                // season's fetch failing must not kill the whole page.
                val initialSeason = loadInitialSeason(mediaType, tmdbId, detail, preferredSeason)
                currentCoroutineContext().ensureActive()
                lastLoadedDetail = detail
                state = state.copy(
                    loading = false,
                    detail = detail,
                    episodes = initialSeason.episodes,
                    selectedSeason = initialSeason.selectedSeason,
                    watchlisted = watchlisted,
                )
                initialSeason.error?.let { error ->
                    Log.error(TAG, "Season failed to load: ${error.message}", error)
                    AppMessages.show(
                        "Season failed to load: ${getApplication<Application>().friendlyError(error)}",
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (
                @Suppress("TooGenericExceptionCaught")
                e: Throwable,
            ) {
                state = state.copy(loading = false)
                Log.error(TAG, "Detail failed to load: ${e.message}", e)
                AppMessages.show("Detail failed to load: ${getApplication<Application>().friendlyError(e)}")
            }
        }
    }

    fun selectSeason(tmdbId: Int, season: Int) {
        seasonJob?.cancel()
        seasonJob = viewModelScope.launch {
            try {
                val episodes = api.seasonEpisodes(tmdbId, season)
                currentCoroutineContext().ensureActive()
                state = state.copy(selectedSeason = season, episodes = episodes)
            } catch (e: CancellationException) {
                throw e
            } catch (
                @Suppress("TooGenericExceptionCaught")
                e: Throwable,
            ) {
                AppMessages.show("Season failed to load: ${getApplication<Application>().friendlyError(e)}")
                Log.error(TAG, "Season failed to load: ${e.message}", e)
            }
        }
    }

    fun toggleWatchlist() {
        val detail = state.detail ?: return
        viewModelScope.launch {
            val key = watchKey(detail.tmdbId, detail.mediaType.name.lowercase())
            if (state.watchlisted) {
                repository.removeWatchlist(key)
                state = state.copy(watchlisted = false)
            } else {
                repository.upsertWatchlist(
                    WatchlistEntry(
                        key = key,
                        tmdbId = detail.tmdbId,
                        mediaType = detail.mediaType.name.lowercase(),
                        title = detail.title,
                        posterPath = detail.posterPath,
                        addedAt = System.currentTimeMillis(),
                    ),
                )
                state = state.copy(watchlisted = true)
            }
        }
    }

    /** Resolve via installed addons: default first, then priority fallbacks. */
    fun resolve(mediaType: MediaType, tmdbId: Int, season: Int = 0, episode: Int = 0) {
        state = state.copy(providerFallbackAttempted = false)
        resolveInternal(mediaType, tmdbId, season, episode, excludeAddonIds = emptySet(), isFallback = false)
    }

    /**
     * Retry after a playback failure: re-resolve fresh through the registry
     * (a new provider session/licence is minted) instead of replaying the
     * dead [DetailUiState.source]. The old source is dropped first so the
     * player cannot rebuild around it while the resolve runs.
     */
    fun retryResolve(mediaType: MediaType, tmdbId: Int, season: Int = 0, episode: Int = 0) {
        // A resolve is already running (e.g. the automatic fallback): a
        // second one would only interleave with it. The fallback-attempted
        // flag is kept, so a retry mid-chain cannot re-arm the fallback.
        if (state.resolving) return
        state = state.copy(
            source = null,
            sourceAddonId = null,
        )
        resolveInternal(mediaType, tmdbId, season, episode, excludeAddonIds = emptySet(), isFallback = false)
    }

    /**
     * The one automatic provider fallback after a licence/HTTP-class player
     * failure: resolve once more excluding the addon that produced the
     * failing source. Bounded by [DetailUiState.providerFallbackAttempted] —
     * a second failure surfaces the error panel instead of looping. The
     * current source is kept while the attempt runs and only replaced on
     * success, so a failed fallback leaves the original error panel intact.
     */
    fun tryProviderFallback(mediaType: MediaType, tmdbId: Int, season: Int = 0, episode: Int = 0) {
        if (state.resolving || state.providerFallbackAttempted) return
        val failingAddonId = state.sourceAddonId ?: return
        state = state.copy(providerFallbackAttempted = true)
        resolveInternal(
            mediaType, tmdbId, season, episode,
            excludeAddonIds = setOf(failingAddonId),
            isFallback = true,
        )
    }

    /** Monotonic resolve generation: only the newest resolve may write state. */
    private var resolveGeneration: Int = 0

    private fun resolveInternal(
        mediaType: MediaType,
        tmdbId: Int,
        season: Int,
        episode: Int,
        excludeAddonIds: Set<String>,
        isFallback: Boolean,
    ) {
        val generation = ++resolveGeneration
        resolveJob?.cancel()
        resolveJob = viewModelScope.launch {
            state = state.copy(
                resolving = true,
                resolveError = null,
                providerMissing = false,
                fallbackError = if (isFallback) state.fallbackError else null,
            )
            val registry = currentRegistry()
            val result = registry.resolve(
                tmdbId, mediaType, season, episode, state.selectedServer,
                excludeAddonIds = excludeAddonIds,
            )
            // Superseded by a newer resolve (retry, server switch, fallback):
            // this result must not overwrite the newer attempt's state.
            if (generation != resolveGeneration) return@launch
            when (result) {
                is ResolutionResult.Success -> {
                    state = state.copy(
                        resolving = false,
                        source = result.source,
                        sourceAddonId = result.addonId,
                        fallbackError = null,
                    )
                }
                ResolutionResult.NoPluginsEnabled -> {
                    state = state.copy(resolving = false, providerMissing = !isFallback)
                }
                is ResolutionResult.AllFailed -> {
                    val message = allFailedMessage(
                        result.errorsByAddon,
                        result.failuresByAddon,
                    ) { it.toStateError() }
                    // A failed fallback keeps the failing source and its
                    // error panel; only a primary resolve surfaces this.
                    state = if (isFallback) {
                        state.copy(resolving = false, fallbackError = message)
                    } else {
                        state.copy(resolving = false, resolveError = message)
                    }
                    Log.error(TAG, "Stream failed to resolve: $message")
                    if (!isFallback) AppMessages.show("Stream failed to resolve: $message")
                }
            }
        }
    }

    /** Healthy servers for the in-player server picker. */
    fun loadServers() {
        viewModelScope.launch {
            try {
                val servers = currentRegistry().servers()
                currentCoroutineContext().ensureActive()
                state = state.copy(servers = servers)
            } catch (e: CancellationException) {
                throw e
            } catch (
                @Suppress("TooGenericExceptionCaught")
                e: Throwable,
            ) {
                Log.error(TAG, "Servers failed to load: ${e.message}", e)
            }
        }
    }

    private suspend fun currentRegistry(): PluginRegistry {
        val override = streamProviders
        if (override != null) {
            return PluginRegistry(override.mapIndexed { index, provider -> "test-$index" to provider })
        }
        // The default factory would re-fetch the catalog title for every
        // plugin resolve and silently pass an empty title when that fetch
        // fails; serve it from the detail already loaded here instead.
        val factory = if (registryFactory === RegistryFactory.AllInstalled) {
            RegistryFactory.allInstalled(titleFor = { id, type -> catalogTitleForResolve(id, type) })
        } else {
            registryFactory
        }
        return factory.current(repository, addonPrefs)
    }

    /** Saved resume position for this title/episode, for the player to start from. */
    suspend fun startPosition(mediaType: MediaType, tmdbId: Int, season: Int, episode: Int): Long {
        return try {
            repository.positionFor(watchKey(tmdbId, mediaType.name.lowercase(), season, episode))
        } catch (e: CancellationException) {
            throw e
        } catch (
            @Suppress("TooGenericExceptionCaught")
            e: Throwable,
        ) {
            Log.status(TAG, "Failed to read saved resume position: ${e.message}")
            0L
        }
    }

    /** Pin a server and re-resolve the current title against it. */
    fun selectServer(mediaType: MediaType, tmdbId: Int, season: Int, episode: Int, server: String) {
        if (state.selectedServer == server) return
        state = state.copy(selectedServer = server, source = null)
        resolve(mediaType, tmdbId, season, episode)
    }

    fun addNote(mediaType: MediaType, tmdbId: Int, body: String, score: Int) {
        if (body.isBlank()) return
        viewModelScope.launch {
            repository.upsertNote(
                TitleNote(
                    tmdbId = tmdbId,
                    mediaType = mediaType.name.lowercase(),
                    body = body.trim(),
                    score = score,
                    createdAt = System.currentTimeMillis(),
                ),
            )
        }
    }

    fun deleteNote(note: TitleNote) {
        viewModelScope.launch { repository.deleteNote(note) }
    }

    fun savePosition(
        mediaType: MediaType,
        tmdbId: Int,
        title: String,
        posterPath: String?,
        season: Int,
        episode: Int,
        positionMs: Long,
        durationMs: Long,
    ) {
        viewModelScope.launch {
            repository.savePosition(
                ContinueWatchingEntry(
                    key = watchKey(tmdbId, mediaType.name.lowercase(), season, episode),
                    tmdbId = tmdbId,
                    mediaType = mediaType.name.lowercase(),
                    title = title,
                    posterPath = posterPath,
                    season = season,
                    episode = episode,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    updatedAt = System.currentTimeMillis(),
                ),
            )
        }
    }

    /** Clears the saved resume position: a finished title restarts from the beginning. */
    fun clearPosition(mediaType: MediaType, tmdbId: Int, season: Int, episode: Int) {
        viewModelScope.launch {
            repository.clearPosition(watchKey(tmdbId, mediaType.name.lowercase(), season, episode))
        }
    }

    fun userLists() = repository.userLists

    /** Files the current detail title into an existing user list (idempotent). */
    fun addToList(listId: Long) {
        val detail = state.detail ?: return
        viewModelScope.launch {
            repository.addToList(
                listId = listId,
                tmdbId = detail.tmdbId,
                mediaType = detail.mediaType.name.lowercase(),
                title = detail.title,
                posterPath = detail.posterPath,
            )
        }
    }

    /** Creates a new user list with the current detail title already filed in it. */
    fun createListAndAdd(name: String) {
        if (name.isBlank()) return
        val detail = state.detail ?: return
        viewModelScope.launch {
            repository.createListAndAdd(
                name = name.trim(),
                tmdbId = detail.tmdbId,
                mediaType = detail.mediaType.name.lowercase(),
                title = detail.title,
                posterPath = detail.posterPath,
            )
        }
    }
}
