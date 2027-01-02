package com.vayunmathur.youpipe.platform

import androidx.lifecycle.viewModelScope
import com.vayunmathur.library.log.Log
import com.vayunmathur.youpipe.data.CachedRelatedVideo
import com.vayunmathur.youpipe.data.HistoryVideo
import com.vayunmathur.youpipe.data.RecommendationPreferences
import com.vayunmathur.youpipe.data.Subscription
import com.vayunmathur.youpipe.data.SubscriptionRepository
import com.vayunmathur.youpipe.domain.Candidate
import com.vayunmathur.youpipe.domain.ChannelImpressionStat
import com.vayunmathur.youpipe.domain.ChannelPref
import com.vayunmathur.youpipe.domain.ContentFilters
import com.vayunmathur.youpipe.domain.InterestProfile
import com.vayunmathur.youpipe.domain.RankedVideo
import com.vayunmathur.youpipe.domain.RecSource
import com.vayunmathur.youpipe.domain.RecommendationWeights
import com.vayunmathur.youpipe.domain.buildInterestProfile
import com.vayunmathur.youpipe.domain.channelNameMatches
import com.vayunmathur.youpipe.domain.rankRecommendations
import com.vayunmathur.youpipe.network.channelURLtoID
import com.vayunmathur.youpipe.network.getChannelVideos
import com.vayunmathur.youpipe.network.getTrendingVideos
import com.vayunmathur.youpipe.network.searchVideos
import com.vayunmathur.youpipe.ui.VideoInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private const val TAG = "YouPipeViewModel"

private const val MAX_TOP_CHANNELS = 5
private const val TOP_CHANNEL_VIDEOS = 5
private const val MAX_SEARCH_KEYWORDS = 2

internal const val CUSTOM_PRESET = "CUSTOM"
internal const val DEMOTE_MULTIPLIER = 0.3
internal const val BOOST_MULTIPLIER = 3.0
private const val REFRESH_NOISE = 0.15
private const val QUERY_TRIGRAM_KEYWORDS = 3

internal val CHANNEL_ID_POSITIVE_TTL = 24.hours
internal val CHANNEL_ID_NEGATIVE_TTL = 1.hours
private const val MAX_CHANNEL_ID_CACHE_ENTRIES = 512

internal data class CachedChannelId(
    val channelId: String?,
    val cachedAt: Instant,
)

/** In-memory TTL cache for author-name -> YouTube channel-id resolutions. */
internal val authorChannelIdCache = ConcurrentHashMap<String, CachedChannelId>()

private data class LocalRecommendationContext(
    val history: List<HistoryVideo>,
    val subs: List<Subscription>,
    val subNames: Set<String>,
    val prefs: RecommendationPreferences,
    val weights: RecommendationWeights,
    val filters: ContentFilters,
    val channelPrefs: Map<String, ChannelPref>,
    val mutedKeywords: Set<String>,
    val channelStats: Map<String, ChannelImpressionStat>,
    val recentlyShown: Map<Long, Instant>,
    val profile: InterestProfile,
    val localCandidates: List<Candidate>,
)

fun YouPipeViewModel.loadRecommendations() {
    recommendationsJob?.cancel()
    recommendationsJob =
        viewModelScope.launch(Dispatchers.IO) {
            runRecommendationsLoad()
        }
}

/**
 * Loads recommendations progressively: reads local Room tables concurrently, publishes
 * ranked local candidates (`RELATED` + `SUBSCRIPTION`) immediately if non-empty while
 * keeping `recommendationsLoading` true, then merges and republishes once remote
 * candidates (`TRENDING` + `TOP_CHANNEL` + `SEARCH`) settle.
 */
internal suspend fun YouPipeViewModel.runRecommendationsLoad(
    now: Instant = Clock.System.now(),
    noise: (VideoInfo) -> Double = { Random.nextDouble(0.0, REFRESH_NOISE) },
    fetchRemote: suspend (InterestProfile, RecommendationPreferences, List<Subscription>) -> List<Candidate> =
        { profile, prefs, subs -> gatherRemoteCandidates(profile, prefs, subs) },
) {
    val thisJob = currentCoroutineContext().job
    recommendationsLoadingMutable.value = true
    try {
        val ctx = loadLocalRecommendationContext(now)
        coroutineScope {
            val remoteDeferred =
                async(Dispatchers.IO) {
                    fetchRemote(ctx.profile, ctx.prefs, ctx.subs)
                }

            val localRanked =
                if (ctx.localCandidates.isNotEmpty()) {
                    rankWithContext(ctx, ctx.localCandidates, now, noise)
                } else {
                    emptyList()
                }
            if (localRanked.isNotEmpty()) {
                recommendationsMutable.value = localRanked
                enrichRecommendationVideos(localRanked)
            }

            val remoteCandidates = remoteDeferred.await()
            val finalRanked =
                if (remoteCandidates.isEmpty() && localRanked.isNotEmpty()) {
                    localRanked
                } else {
                    rankWithContext(ctx, ctx.localCandidates + remoteCandidates, now, noise)
                }

            recommendationsMutable.value = finalRanked
            recordImpressions(finalRanked, now)
            enrichRecommendationVideos(finalRanked)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: java.io.IOException) {
        Log.error(TAG, "Recommendation error", e)
    } catch (e: IllegalStateException) {
        Log.error(TAG, "Recommendation error", e)
    } catch (e: org.schabi.newpipe.extractor.exceptions.ExtractionException) {
        Log.error(TAG, "Recommendation error", e)
    } finally {
        if (recommendationsJob == null || recommendationsJob === thisJob) {
            hasLoadedRecommendationsMutable.value = true
            recommendationsLoadingMutable.value = false
        }
    }
}

private fun YouPipeViewModel.enrichRecommendationVideos(ranked: List<RankedVideo>) {
    val videos = ranked.map { it.video }
    viewModelScope.launch(Dispatchers.Default) {
        scoreClickbaitForVideos(videos)
    }
    fetchDeArrowThumbnailsForVideos(
        videos.map { it.videoID },
        videos.associate { it.videoID to it.duration },
    )
}

private fun rankWithContext(
    ctx: LocalRecommendationContext,
    candidates: List<Candidate>,
    now: Instant,
    noise: (VideoInfo) -> Double,
): List<RankedVideo> =
    rankRecommendations(
        candidates = candidates,
        history = ctx.history,
        subNames = ctx.subNames,
        now = now,
        weights = ctx.weights,
        channelPrefs = ctx.channelPrefs,
        mutedKeywords = ctx.mutedKeywords,
        contentFilters = ctx.filters,
        channelStats = ctx.channelStats,
        recentlyShown = ctx.recentlyShown,
        noise = noise,
    )

private suspend fun YouPipeViewModel.loadLocalRecommendationContext(now: Instant): LocalRecommendationContext =
    coroutineScope {
        // Read directly from the DAOs concurrently so a cold Home screen (with no active
        // collector on the history/sub flows) sees persisted data without serializing 8 queries.
        val historyDeferred = async(Dispatchers.IO) { repository.historyStore.getAllHistoryVideos() }
        val subsDeferred = async(Dispatchers.IO) { repository.subscriptionStore.getAllSubscriptions() }
        val prefsDeferred =
            async(Dispatchers.IO) {
                repository.recommendationStore.getRecommendationPreferences() ?: RecommendationPreferences()
            }
        val channelPrefsDeferred =
            async(Dispatchers.IO) {
                repository.recommendationStore.getAllChannelPreferences()
            }
        val keywordPrefsDeferred =
            async(Dispatchers.IO) {
                repository.recommendationStore.getAllKeywordPreferences()
            }
        val impressionsDeferred =
            async(Dispatchers.IO) {
                repository.recommendationStore.getAllRecommendationImpressions()
            }

        val prefs = prefsDeferred.await()
        val relatedDeferred =
            async(Dispatchers.IO) {
                if (!prefs.sourceRelated) return@async emptyList()
                loadCachedRelatedRows(repository)
            }
        val subVideosDeferred =
            async(Dispatchers.IO) {
                if (!prefs.sourceSubscription) return@async emptyList()
                loadSubscriptionCandidates(repository)
            }

        val history = historyDeferred.await()
        val subs = subsDeferred.await()
        val subNames = subs.map { it.name.lowercase() }.toSet()
        val weights = RecommendationWeights.fromPreferences(prefs)
        val filters =
            ContentFilters(
                hideShorts = prefs.hideShorts,
                hideLive = prefs.hideLive,
                hidePaid = prefs.hidePaid,
                minDurationSec = prefs.minDurationSec,
                maxDurationSec = prefs.maxDurationSec,
            )
        val channelPrefs =
            channelPrefsDeferred.await().associate {
                it.channelKey to ChannelPref(it.multiplier, it.blocked, it.pinned)
            }
        val mutedKeywords =
            keywordPrefsDeferred
                .await()
                .filter { it.muted }
                .map { it.keyword }
                .toSet()
        val impressions = impressionsDeferred.await()
        val watchedIds = history.map { it.id }.toSet()
        val channelStats =
            impressions.groupBy { it.channelKey }.mapValues { (_, imps) ->
                ChannelImpressionStat(
                    shownCount = imps.sumOf { it.shownCount },
                    watched = imps.any { it.videoID in watchedIds },
                )
            }
        val recentlyShown = impressions.associate { it.videoID to it.lastShownAt }
        val profile = buildInterestProfile(history, now, weights)

        val sourceTimestamps = history.associate { it.id to it.timestamp }
        val sourceTitles = history.associate { it.id to it.videoItem.name }
        val relatedCandidates =
            relatedDeferred.await().map { item ->
                Candidate(
                    item.videoItem,
                    RecSource.RELATED,
                    sourceTimestamps[item.sourceVideoID],
                    sourceTitles[item.sourceVideoID],
                )
            }
        val subscriptionCandidates = subVideosDeferred.await()

        LocalRecommendationContext(
            history = history,
            subs = subs,
            subNames = subNames,
            prefs = prefs,
            weights = weights,
            filters = filters,
            channelPrefs = channelPrefs,
            mutedKeywords = mutedKeywords,
            channelStats = channelStats,
            recentlyShown = recentlyShown,
            profile = profile,
            localCandidates = relatedCandidates + subscriptionCandidates,
        )
    }

internal suspend fun YouPipeViewModel.recordImpressions(
    ranked: List<RankedVideo>,
    now: Instant,
) {
    try {
        ranked.forEach { rv ->
            repository.recommendationStore.recordRecommendationImpression(
                rv.video.videoID,
                rv.video.author.lowercase(),
                rv.source.name,
                now,
            )
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: IllegalStateException) {
        Log.error(TAG, "Impression record error", e)
    } catch (e: android.database.sqlite.SQLiteException) {
        Log.error(TAG, "Impression record error", e)
    }
}

/**
 * Pulls remote candidates from all enabled network sources in parallel and merges them.
 * Each source is isolated in its own try/catch so one failing network call never blanks
 * the feed. Disabled sources (per [prefs]) are skipped entirely.
 */
internal suspend fun YouPipeViewModel.gatherRemoteCandidates(
    profile: InterestProfile,
    prefs: RecommendationPreferences,
    subs: List<Subscription>,
): List<Candidate> =
    coroutineScope {
        val trendingDeferred =
            async(Dispatchers.IO) {
                if (!prefs.sourceTrending) return@async emptyList()
                loadTrendingCandidates()
            }
        val topChannelDeferred =
            async(Dispatchers.IO) {
                if (!prefs.sourceTopChannel) return@async emptyList()
                loadTopChannelCandidates(profile, subs)
            }
        val searchDeferred =
            async(Dispatchers.IO) {
                if (!prefs.sourceSearch) return@async emptyList()
                loadSearchCandidates(profile)
            }
        trendingDeferred.await() + topChannelDeferred.await() + searchDeferred.await()
    }

private suspend fun loadCachedRelatedRows(repository: SubscriptionRepository): List<CachedRelatedVideo> =
    try {
        repository.recommendationStore.getAllCachedRelatedVideos()
    } catch (e: CancellationException) {
        throw e
    } catch (e: IllegalStateException) {
        Log.error(TAG, "Related candidates error", e)
        emptyList()
    } catch (e: android.database.sqlite.SQLiteException) {
        Log.error(TAG, "Related candidates error", e)
        emptyList()
    }

private suspend fun loadSubscriptionCandidates(repository: SubscriptionRepository): List<Candidate> =
    try {
        repository.subscriptionStore.getAllSubscriptionVideos().map {
            Candidate(
                VideoInfo(it.name, it.id, it.duration, it.views, it.uploadDate, it.thumbnailURL, it.author),
                RecSource.SUBSCRIPTION,
            )
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: IllegalStateException) {
        Log.error(TAG, "Subscription candidates error", e)
        emptyList()
    } catch (e: android.database.sqlite.SQLiteException) {
        Log.error(TAG, "Subscription candidates error", e)
        emptyList()
    }

/**
 * Runs one candidate source, logging and returning empty on any extractor,
 * IO, or unchecked extractor failure so one source cannot blank the feed.
 */
@Suppress("TooGenericExceptionCaught") // Extractor failures arrive as unchecked exceptions too.
internal suspend fun YouPipeViewModel.candidatesOrEmpty(
    label: String,
    block: suspend () -> List<Candidate>,
): List<Candidate> =
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: org.schabi.newpipe.extractor.exceptions.ExtractionException) {
        Log.error(TAG, "$label candidates error", e)
        emptyList()
    } catch (e: java.io.IOException) {
        Log.error(TAG, "$label candidates error", e)
        emptyList()
    } catch (e: RuntimeException) {
        Log.error(TAG, "$label candidates error", e)
        emptyList()
    }

internal suspend fun YouPipeViewModel.loadTrendingCandidates(): List<Candidate> =
    candidatesOrEmpty("Trending") {
        cachedTrending().map { Candidate(it, RecSource.TRENDING) }
    }

/** Top-channel candidates; one failing channel must not blank the feed. */
internal suspend fun YouPipeViewModel.loadTopChannelCandidates(
    profile: InterestProfile,
    subs: List<Subscription>,
): List<Candidate> =
    candidatesOrEmpty("Top-channel") {
        coroutineScope {
            val authors =
                profile.authorWeights.entries
                    .sortedByDescending { it.value }
                    .take(MAX_TOP_CHANNELS)
                    .map { it.key }
            authors
                .map { author ->
                    async(Dispatchers.IO) {
                        val channelId = resolveChannelId(author, subs) ?: return@async emptyList()
                        getChannelVideos(channelId)
                            .take(TOP_CHANNEL_VIDEOS)
                            .map { Candidate(it, RecSource.TOP_CHANNEL, sourceLabel = it.author) }
                            .toList()
                    }
                }.awaitAll()
                .flatten()
        }
    }

/** Search candidates; a network failure here must not blank the feed. */
internal suspend fun YouPipeViewModel.loadSearchCandidates(profile: InterestProfile): List<Candidate> =
    candidatesOrEmpty("Search") {
        coroutineScope {
            searchQueries(profile)
                .map { query ->
                    async(Dispatchers.IO) {
                        searchVideos(query).map { Candidate(it, RecSource.SEARCH) }
                    }
                }.awaitAll()
                .flatten()
        }
    }

/** Trending results from the TTL cache, refetching only when stale. */
internal suspend fun YouPipeViewModel.cachedTrending(): List<VideoInfo> {
    val now = Clock.System.now()
    trendingCache?.let { (cachedAt, list) ->
        if (now - cachedAt < YouPipeViewModel.TRENDING_TTL) return list
    }
    val fresh = getTrendingVideos()
    trendingCache = now to fresh
    return fresh
}

/**
 * Derives SEARCH queries from the interest profile, preferring bigrams of the
 * top co-occurring keywords over single broad tokens.
 */
internal fun searchQueries(profile: InterestProfile): List<String> {
    val top =
        profile.keywordWeights.entries
            .sortedByDescending { it.value }
            .map { it.key }
    if (top.isEmpty()) return emptyList()
    if (top.size == 1) return listOf(top[0])
    val queries = mutableListOf("${top[0]} ${top[1]}")
    if (top.size >= QUERY_TRIGRAM_KEYWORDS) queries.add("${top[0]} ${top[2]}")
    return queries.take(MAX_SEARCH_KEYWORDS)
}

/**
 * Resolves an author name to a YouTube channel id, preferring a matching
 * subscription, then an in-memory TTL cache, and falling back to a bounded
 * channel search. The search hit is only accepted when its channel name closely
 * matches [authorName], so a homonym channel can't pollute the top-channel source.
 * Transient network/extractor errors are not cached so later refreshes can retry.
 */
internal suspend fun resolveChannelId(
    authorName: String,
    subs: List<Subscription>,
    cache: ConcurrentHashMap<String, CachedChannelId> = authorChannelIdCache,
    clock: () -> Instant = { Clock.System.now() },
    searchRemote: suspend (String) -> String? = ::searchChannelIdRemote,
): String? {
    subs.firstOrNull { it.name.equals(authorName, ignoreCase = true) }?.let { return it.channelID }
    val key = authorName.trim().lowercase(Locale.ROOT)
    if (key.isEmpty()) return null
    val now = clock()
    cache[key]?.let { entry ->
        val ttl = if (entry.channelId != null) CHANNEL_ID_POSITIVE_TTL else CHANNEL_ID_NEGATIVE_TTL
        if (now - entry.cachedAt < ttl) return entry.channelId
    }
    val resolved =
        try {
            searchRemote(authorName)
        } catch (e: org.schabi.newpipe.extractor.exceptions.ExtractionException) {
            // Best-effort fallback: no channel id simply means no top-channel candidates.
            Log.status(TAG, "Channel search failed for $authorName", e)
            return null
        } catch (e: java.io.IOException) {
            Log.status(TAG, "Channel search failed for $authorName", e)
            return null
        }
    if (cache.size >= MAX_CHANNEL_ID_CACHE_ENTRIES) {
        evictStaleChannelIds(cache, now)
    }
    cache[key] = CachedChannelId(resolved, now)
    return resolved
}

private fun searchChannelIdRemote(authorName: String): String? {
    val ex = ServiceList.YouTube.getSearchExtractor(authorName)
    ex.fetchPage()
    return ex
        .getInitialPage()
        .getItems()
        .filterIsInstance<ChannelInfoItem>()
        .firstOrNull { channelNameMatches(it.name, authorName) }
        ?.let { channelURLtoID(it.url) }
}

private fun evictStaleChannelIds(
    cache: ConcurrentHashMap<String, CachedChannelId>,
    now: Instant,
) {
    cache.entries.removeIf { (_, entry) ->
        val ttl = if (entry.channelId != null) CHANNEL_ID_POSITIVE_TTL else CHANNEL_ID_NEGATIVE_TTL
        now - entry.cachedAt >= ttl
    }
    if (cache.size >= MAX_CHANNEL_ID_CACHE_ENTRIES) {
        cache.entries.minByOrNull { it.value.cachedAt }?.let { cache.remove(it.key) }
    }
}
