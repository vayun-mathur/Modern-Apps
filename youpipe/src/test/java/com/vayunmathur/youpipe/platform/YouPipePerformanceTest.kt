package com.vayunmathur.youpipe.platform

import android.app.Application
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.WorkManager
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.youpipe.data.CachedRelatedVideo
import com.vayunmathur.youpipe.data.Subscription
import com.vayunmathur.youpipe.data.SubscriptionCategory
import com.vayunmathur.youpipe.data.SubscriptionDatabase
import com.vayunmathur.youpipe.data.SubscriptionRepository
import com.vayunmathur.youpipe.data.SubscriptionVideo
import com.vayunmathur.youpipe.domain.Candidate
import com.vayunmathur.youpipe.domain.RecSource
import com.vayunmathur.youpipe.ui.VideoInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.runner.RunWith
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import java.io.IOException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** Unit tests for startup pruning deferral, progressive recs, channel-id cache, and parallel sub fetches. */
@RunWith(AndroidJUnit4::class)
class YouPipePerformanceTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private lateinit var db: SubscriptionDatabase
    private lateinit var repo: SubscriptionRepository

    @BeforeTest
    fun setUp() {
        runCatching { WorkManager.initialize(app, Configuration.Builder().build()) }
        db =
            Room
                .inMemoryDatabaseBuilder(app, SubscriptionDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        repo = SubscriptionRepository(app, db)
        authorChannelIdCache.clear()
        runBlocking { DataStoreUtils.getInstance(app).setString(DEFAULT_PAGE_KEY, "") }
    }

    @AfterTest
    fun tearDown() {
        runBlocking { DataStoreUtils.getInstance(app).setString(DEFAULT_PAGE_KEY, "") }
        authorChannelIdCache.clear()
        db.close()
    }

    private fun video(
        id: Long,
        title: String = "Video $id",
        author: String = "Author $id",
    ) = VideoInfo(
        name = title,
        videoID = id,
        duration = 300,
        views = 1_000,
        uploadDate = FIXED_NOW,
        thumbnailURL = "",
        author = author,
    )

    // ===================== 1. Startup deferral =====================

    @Test
    fun startup_defersPruningAiWarmupAndWatchLaterUntilAfterHasLoaded(): Unit =
        runBlocking {
            val expiredAt = Instant.fromEpochSeconds(1_000_000L)
            val futureAt = Instant.fromEpochSeconds(4_000_000_000L)
            repo.recommendationStore.upsertCachedRelatedVideos(
                listOf(
                    CachedRelatedVideo(sourceVideoID = 1L, videoItem = video(101L), cachedAt = expiredAt),
                    CachedRelatedVideo(sourceVideoID = 1L, videoItem = video(102L), cachedAt = futureAt),
                ),
            )
            repo.recommendationStore.recordRecommendationImpression(
                videoID = 201L,
                channelKey = "oldchan",
                source = RecSource.TRENDING.name,
                now = expiredAt,
            )

            val maintenanceStarted = CompletableDeferred<Boolean>()
            val allowMaintenance = CompletableDeferred<Unit>()
            var hasLoadedAtMaintenanceStart = false

            val vm =
                YouPipeViewModel(app, repo) { seedWatchLater ->
                    hasLoadedAtMaintenanceStart = hasLoaded.value
                    maintenanceStarted.complete(seedWatchLater)
                    allowMaintenance.await()
                    runPostStartupMaintenance(seedWatchLater)
                }

            val shouldSeedWatchLater = withTimeout(10_000) { maintenanceStarted.await() }
            assertTrue(vm.hasLoaded.value, "hasLoaded should already be true before maintenance starts")
            assertTrue(hasLoadedAtMaintenanceStart, "hasLoaded must flip true before maintenance begins")
            assertTrue(shouldSeedWatchLater, "Home startup should defer Watch later seeding to maintenance")

            // Before maintenance runs, pruning deletes, Watch later seeding, and AI pre-warm have not run.
            assertEquals(2, repo.recommendationStore.getAllCachedRelatedVideos().size)
            assertEquals(1, repo.recommendationStore.getAllRecommendationImpressions().size)
            assertTrue(repo.playlistStore.getAllPlaylists().isEmpty())
            assertNull(vm.cachedAiModels())

            allowMaintenance.complete(Unit)
            withTimeout(10_000) { vm.startupMaintenanceJob?.join() }

            // After maintenance runs, expired rows are pruned, fresh rows stay, and Watch later is seeded.
            val remainingRelated = repo.recommendationStore.getAllCachedRelatedVideos()
            assertEquals(listOf(102L), remainingRelated.map { it.videoItem.videoID })
            assertTrue(repo.recommendationStore.getAllRecommendationImpressions().isEmpty())
            val playlists = repo.playlistStore.getAllPlaylists()
            assertEquals(1, playlists.size)
            assertEquals("Watch later", playlists.single().name)
            assertTrue(playlists.single().mandatory)
        }

    @Test
    fun startup_savedDefaultPageSeedsWatchLaterBeforeHasLoaded(): Unit =
        runBlocking {
            DataStoreUtils.getInstance(app).setString(DEFAULT_PAGE_KEY, DEFAULT_PAGE_SAVED)
            val maintenanceStarted = CompletableDeferred<Boolean>()
            val vm =
                YouPipeViewModel(app, repo) { seedWatchLater ->
                    maintenanceStarted.complete(seedWatchLater)
                }

            val shouldSeedInMaintenance = withTimeout(10_000) { maintenanceStarted.await() }
            assertTrue(vm.hasLoaded.value)
            assertFalse(shouldSeedInMaintenance, "Saved start route should seed Watch later before hasLoaded")
            assertTrue(repo.playlistStore.getAllPlaylists().any { it.mandatory })
        }

    // ===================== 2. Progressive local-first recommendations =====================

    @Test
    fun loadRecommendations_publishesLocalCandidatesBeforeRemoteSettles(): Unit =
        runBlocking {
            val subId =
                repo.subscriptionStore.upsertSubscription(
                    Subscription(name = "Local Sub", channelID = "UClocal", avatarURL = ""),
                )
            repo.subscriptionStore.upsertSubscriptionVideos(
                listOf(
                    SubscriptionVideo(
                        id = 11L,
                        name = "Local Sub Video",
                        duration = 300,
                        views = 500,
                        uploadDate = FIXED_NOW,
                        thumbnailURL = "",
                        author = "Local Sub",
                        channelID = subId,
                    ),
                ),
            )
            repo.recommendationStore.upsertCachedRelatedVideos(
                listOf(
                    CachedRelatedVideo(
                        sourceVideoID = 1L,
                        videoItem = video(12L, title = "Local Related Video", author = "Related Chan"),
                        cachedAt = FIXED_NOW,
                    ),
                ),
            )

            val vm = YouPipeViewModel(app, repo) { _ -> }
            withTimeout(10_000) { vm.hasLoaded.first { it } }

            val remoteGate = CompletableDeferred<List<Candidate>>()
            val loadJob =
                launch(Dispatchers.IO) {
                    vm.runRecommendationsLoad(
                        now = FIXED_NOW,
                        noise = { 0.0 },
                        fetchRemote = { _, _, _ -> remoteGate.await() },
                    )
                }

            // Local candidates must be published while remote fetch is still suspended.
            val localPublished =
                withTimeout(10_000) {
                    vm.recommendations.first { it.isNotEmpty() }
                }
            assertEquals(setOf(11L, 12L), localPublished.map { it.video.videoID }.toSet())
            assertTrue(
                vm.recommendationsLoading.value,
                "recommendationsLoading must stay true until remote finishes",
            )
            assertTrue(
                repo.recommendationStore.getAllRecommendationImpressions().isEmpty(),
                "impressions must wait for final merged publish to avoid double-counting",
            )

            // Now complete remote fetch and verify merged republish + loading state clear.
            val remoteVideo = video(13L, title = "Remote Trending Video", author = "Trending Chan")
            remoteGate.complete(listOf(Candidate(remoteVideo, RecSource.TRENDING)))
            withTimeout(10_000) { loadJob.join() }

            val finalIds =
                vm.recommendations.value
                    .map { it.video.videoID }
                    .toSet()
            assertEquals(setOf(11L, 12L, 13L), finalIds)
            assertFalse(vm.recommendationsLoading.value)
            assertTrue(vm.hasLoadedRecommendations.value)
            val impressions = repo.recommendationStore.getAllRecommendationImpressions()
            assertEquals(setOf(11L, 12L, 13L), impressions.map { it.videoID }.toSet())
            assertTrue(impressions.all { it.shownCount == 1 })
        }

    // ===================== 3. Cached author -> channelId resolution =====================

    @Test
    fun resolveChannelId_prefersSubscriptionWithoutRemoteSearch(): Unit =
        runBlocking {
            val subs = listOf(Subscription(id = 1L, name = "Veritasium", channelID = "UCveritasium", avatarURL = ""))
            var remoteCalls = 0
            val cache = ConcurrentHashMap<String, CachedChannelId>()

            val resolved =
                resolveChannelId(
                    authorName = "veritasium",
                    subs = subs,
                    cache = cache,
                    clock = { FIXED_NOW },
                    searchRemote = {
                        remoteCalls++
                        "UCwrong"
                    },
                )

            assertEquals("UCveritasium", resolved)
            assertEquals(0, remoteCalls)
            assertTrue(cache.isEmpty())
        }

    @Test
    fun resolveChannelId_cachesPositiveAndNegativeWithTtlAndDoesNotCacheErrors(): Unit =
        runBlocking {
            val cache = ConcurrentHashMap<String, CachedChannelId>()
            var currentTime = FIXED_NOW
            var remoteCalls = 0

            // 1. Positive result cached across case/whitespace differences within TTL.
            val first =
                resolveChannelId(
                    authorName = "Science Channel",
                    subs = emptyList(),
                    cache = cache,
                    clock = { currentTime },
                    searchRemote = {
                        remoteCalls++
                        "UCscience1"
                    },
                )
            val second =
                resolveChannelId(
                    authorName = "  science channel  ",
                    subs = emptyList(),
                    cache = cache,
                    clock = { currentTime },
                    searchRemote = {
                        remoteCalls++
                        "UCscience2"
                    },
                )
            assertEquals("UCscience1", first)
            assertEquals("UCscience1", second)
            assertEquals(1, remoteCalls)

            // 2. Positive cache expires after CHANNEL_ID_POSITIVE_TTL.
            currentTime += CHANNEL_ID_POSITIVE_TTL + 1.hours
            val refreshed =
                resolveChannelId(
                    authorName = "Science Channel",
                    subs = emptyList(),
                    cache = cache,
                    clock = { currentTime },
                    searchRemote = {
                        remoteCalls++
                        "UCscience2"
                    },
                )
            assertEquals("UCscience2", refreshed)
            assertEquals(2, remoteCalls)

            // 3. Negative result (no match) cached for CHANNEL_ID_NEGATIVE_TTL.
            var missingCalls = 0
            assertNull(
                resolveChannelId(
                    authorName = "Ghost Creator",
                    subs = emptyList(),
                    cache = cache,
                    clock = { currentTime },
                    searchRemote = {
                        missingCalls++
                        null
                    },
                ),
            )
            assertNull(
                resolveChannelId(
                    authorName = "ghost creator",
                    subs = emptyList(),
                    cache = cache,
                    clock = { currentTime },
                    searchRemote = {
                        missingCalls++
                        "UCghost"
                    },
                ),
            )
            assertEquals(1, missingCalls)

            currentTime += CHANNEL_ID_NEGATIVE_TTL + 1.hours
            assertEquals(
                "UCghost",
                resolveChannelId(
                    authorName = "Ghost Creator",
                    subs = emptyList(),
                    cache = cache,
                    clock = { currentTime },
                    searchRemote = {
                        missingCalls++
                        "UCghost"
                    },
                ),
            )
            assertEquals(2, missingCalls)

            // 4. Transient IOException is NOT cached so the next call retries.
            var flakyCalls = 0
            assertNull(
                resolveChannelId(
                    authorName = "Flaky Creator",
                    subs = emptyList(),
                    cache = cache,
                    clock = { currentTime },
                    searchRemote = {
                        flakyCalls++
                        throw IOException("timeout")
                    },
                ),
            )
            assertEquals(
                "UCflaky",
                resolveChannelId(
                    authorName = "Flaky Creator",
                    subs = emptyList(),
                    cache = cache,
                    clock = { currentTime },
                    searchRemote = {
                        flakyCalls++
                        "UCflaky"
                    },
                ),
            )
            assertEquals(2, flakyCalls)
        }

    // ===================== 4. Bounded parallel SubscriptionFetchTask =====================

    @Test
    fun fetchAllSubscriptions_runsInParallelWithinBoundAndReportsMonotonicProgress(): Unit =
        runBlocking {
            val subs =
                (1..12).map { idx ->
                    val id =
                        repo.subscriptionStore.upsertSubscription(
                            Subscription(name = "Chan $idx", channelID = "UCchan$idx", avatarURL = ""),
                        )
                    Subscription(id = id, name = "Chan $idx", channelID = "UCchan$idx", avatarURL = "")
                }

            val active = AtomicInteger(0)
            val peak = AtomicInteger(0)
            val progressSteps = mutableListOf<Float>()

            fetchAllSubscriptions(
                repository = repo,
                subscriptions = subs,
                maxConcurrency = MAX_CONCURRENT_CHANNEL_FETCHES,
                fetchVideos = { channelId ->
                    val cur = active.incrementAndGet()
                    peak.accumulateAndGet(cur, ::maxOf)
                    try {
                        delay(40)
                        val num = channelId.removePrefix("UCchan").toLong()
                        listOf(video(1_000L + num, title = "Vid $num", author = "Chan $num"))
                    } finally {
                        active.decrementAndGet()
                    }
                },
                onProgress = { progressSteps += it },
            )

            assertTrue(peak.get() >= 2, "expected concurrent fetches, peak was ${peak.get()}")
            assertTrue(
                peak.get() <= MAX_CONCURRENT_CHANNEL_FETCHES,
                "expected peak <= $MAX_CONCURRENT_CHANNEL_FETCHES, was ${peak.get()}",
            )
            assertEquals(12, repo.subscriptionStore.getAllSubscriptionVideos().size)
            assertEquals(12, progressSteps.size)
            assertEquals(1f, progressSteps.last())
            for (i in 1 until progressSteps.size) {
                assertTrue(progressSteps[i] > progressSteps[i - 1], "progress must increase monotonically")
            }
        }

    @Test
    fun fetchAllSubscriptions_persistsResolvedHandleWithoutCascadingAndSkipsReResolve(): Unit =
        runBlocking {
            val subId =
                repo.subscriptionStore.upsertSubscription(
                    Subscription(name = "Handle Chan", channelID = "@handlechan", avatarURL = ""),
                )
            db.subscriptionCategoryDao().upsertAll(listOf(SubscriptionCategory(subId, "Tech")))
            repo.subscriptionStore.upsertSubscriptionVideos(
                listOf(
                    SubscriptionVideo(
                        id = 500L,
                        name = "Older Video",
                        duration = 120,
                        views = 10,
                        uploadDate = FIXED_NOW,
                        thumbnailURL = "",
                        author = "Handle Chan",
                        channelID = subId,
                    ),
                ),
            )

            val resolveCalls = AtomicInteger(0)
            val fetchedIds = mutableListOf<String>()

            // Run 1: resolves @handlechan -> UCresolved99 and persists it.
            fetchAllSubscriptions(
                repository = repo,
                subscriptions = repo.subscriptionStore.getAllSubscriptions(),
                resolveHandle = { handle ->
                    resolveCalls.incrementAndGet()
                    assertEquals("@handlechan", handle)
                    "UCresolved99"
                },
                fetchVideos = { id ->
                    synchronized(fetchedIds) { fetchedIds += id }
                    listOf(video(501L, title = "New Video", author = "Handle Chan"))
                },
            )

            assertEquals(1, resolveCalls.get())
            val updatedSub = repo.subscriptionStore.getAllSubscriptions().single()
            assertEquals(subId, updatedSub.id)
            assertEquals("UCresolved99", updatedSub.channelID)
            // Foreign-key children must survive in-place @Upsert without ON DELETE CASCADE.
            val categories = db.subscriptionCategoryDao().getAllFlow().first()
            assertEquals(listOf("Tech"), categories.map { it.category })
            val allVideos =
                repo.subscriptionStore
                    .getAllSubscriptionVideos()
                    .map { it.id }
                    .toSet()
            assertEquals(setOf(500L, 501L), allVideos)

            // Run 2: already persisted as UCresolved99, so resolveHandle is not called again.
            fetchAllSubscriptions(
                repository = repo,
                subscriptions = repo.subscriptionStore.getAllSubscriptions(),
                resolveHandle = {
                    resolveCalls.incrementAndGet()
                    error("should not re-resolve persisted UC channel id")
                },
                fetchVideos = { id ->
                    synchronized(fetchedIds) { fetchedIds += id }
                    listOf(video(502L, title = "Second Run Video", author = "Handle Chan"))
                },
            )

            assertEquals(1, resolveCalls.get())
            assertEquals(listOf("UCresolved99", "UCresolved99"), fetchedIds)
        }

    @Test
    fun fetchAllSubscriptions_isolatesExtractionErrorAndPropagatesOfflineDnsError(): Unit =
        runBlocking {
            val sub1Id =
                repo.subscriptionStore.upsertSubscription(
                    Subscription(name = "Broken Chan", channelID = "UCbroken", avatarURL = ""),
                )
            val sub2Id =
                repo.subscriptionStore.upsertSubscription(
                    Subscription(name = "Healthy Chan", channelID = "UChealthy", avatarURL = ""),
                )
            val subs =
                listOf(
                    Subscription(id = sub1Id, name = "Broken Chan", channelID = "UCbroken", avatarURL = ""),
                    Subscription(id = sub2Id, name = "Healthy Chan", channelID = "UChealthy", avatarURL = ""),
                )
            val progress = mutableListOf<Float>()

            fetchAllSubscriptions(
                repository = repo,
                subscriptions = subs,
                fetchVideos = { id ->
                    if (id == "UCbroken") throw ExtractionException("channel parse failed")
                    listOf(video(777L, title = "Healthy Video", author = "Healthy Chan"))
                },
                onProgress = { progress += it },
            )

            assertEquals(listOf(777L), repo.subscriptionStore.getAllSubscriptionVideos().map { it.id })
            assertEquals(1f, progress.last())

            // Offline DNS error must propagate as IOException so WorkManager returns Result.retry().
            assertFailsWith<IOException> {
                fetchAllSubscriptions(
                    repository = repo,
                    subscriptions = subs,
                    fetchVideos = { throw UnknownHostException("offline") },
                )
            }
        }

    companion object {
        private val FIXED_NOW = Instant.fromEpochSeconds(1_700_000_000L)
    }
}
