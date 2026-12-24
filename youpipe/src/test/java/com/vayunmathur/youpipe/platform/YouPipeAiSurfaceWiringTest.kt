package com.vayunmathur.youpipe.platform

import android.app.Application
import androidx.lifecycle.ViewModelStore
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.WorkManager
import com.vayunmathur.youpipe.data.AiLabelCache
import com.vayunmathur.youpipe.data.DownloadedVideo
import com.vayunmathur.youpipe.data.SubscriptionDatabase
import com.vayunmathur.youpipe.data.SubscriptionRepository
import com.vayunmathur.youpipe.domain.AiCategories
import com.vayunmathur.youpipe.domain.AiSegment
import com.vayunmathur.youpipe.domain.ClickbaitResult
import com.vayunmathur.youpipe.ui.VideoInfo
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant
import org.junit.runner.RunWith
import org.robolectric.Shadows

/**
 * Deterministic tests for v5 AI surface wiring:
 * - Watch-page `+CTX` / cached `AiLabelCache` results sync into `clickbaitCache` and override feed-only entries.
 * - `scoreClickbaitForVideos` prefers disk `AiLabelCache` entries over feed-only re-inference and deduplicates concurrent/repeated calls.
 * - Offline downloaded playback loads cached v5.1 SponsorBlock segments and honest titles.
 */
@RunWith(AndroidJUnit4::class)
class YouPipeAiSurfaceWiringTest {

    private lateinit var db: SubscriptionDatabase
    private lateinit var repo: SubscriptionRepository
    private lateinit var vm: YouPipeViewModel
    private val vmStore = ViewModelStore()
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @BeforeTest
    fun setUp() {
        runCatching { WorkManager.initialize(app, Configuration.Builder().build()) }
        File(app.filesDir, "ai_labels").deleteRecursively()
        db = Room.inMemoryDatabaseBuilder(app, SubscriptionDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = SubscriptionRepository(app, db)
        vm = YouPipeViewModel(app, repo)
        vmStore.put("vm", vm)
    }

    @AfterTest
    fun tearDown() {
        vmStore.clear()
        db.close()
        File(app.filesDir, "ai_labels").deleteRecursively()
    }

    private fun idle() {
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        Thread.sleep(20)
    }

    private fun await(cond: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8)
        while (!cond() && System.nanoTime() < deadline) {
            idle()
        }
        assertTrue(cond())
    }

    private fun videoInfo(id: Long, title: String, author: String = "Test Channel") = VideoInfo(
        name = title,
        videoID = id,
        duration = 300L,
        views = 1_000L,
        uploadDate = Instant.fromEpochSeconds(1_700_000_000L),
        thumbnailURL = "",
        author = author,
    )

    @Test
    fun publishAiLabels_updatesClickbaitCacheAndOverridesFeedOnlyEntry() {
        vm.videoStateMutable.value = YouPipeViewModel.VideoState(videoId = 101L)
        vm.clickbaitCacheMutable.value = mapOf(
            101L to ClickbaitResult(score = 0.81f, honestTitle = "Weaker feed-only title"),
        )

        val watchPageLabels = AiLabelCache.AiLabels(
            segments = listOf(AiSegment(AiCategories.SPONSOR, 5_000L, 25_000L, 0.95f)),
            clickbait = ClickbaitResult(score = 0.94f, honestTitle = "Richer watch-page +CTX title"),
            hasTranscript = true,
        )
        vm.publishAiLabels(101L, watchPageLabels)

        assertEquals("Richer watch-page +CTX title", vm.clickbaitCache.value[101L]?.honestTitle)
        assertEquals(0.94f, vm.clickbaitCache.value[101L]?.score)
        assertEquals("Richer watch-page +CTX title", vm.videoState.value.clickbait?.honestTitle)
        assertEquals(1, vm.videoState.value.sponsorSegments.size)
        assertTrue(vm.videoState.value.aiAnalyzed)
    }

    @Test
    fun launchAiAnalysis_cachedAiLabelCacheEntryOverridesFeedOnlyEntry() {
        val videoId = 202L
        vm.aiLabelCache().write(
            videoId,
            AiLabelCache.AiLabels(
                segments = listOf(AiSegment(AiCategories.SELFPROMO, 40_000L, 55_000L, 0.89f)),
                clickbait = ClickbaitResult(score = 0.93f, honestTitle = "Cached +CTX Watch Title"),
                hasTranscript = true,
            ),
        )
        vm.videoStateMutable.value = YouPipeViewModel.VideoState(videoId = videoId)
        vm.clickbaitCacheMutable.value = mapOf(
            videoId to ClickbaitResult(score = 0.80f, honestTitle = "Feed-only Title"),
        )

        vm.launchAiAnalysis(
            videoID = videoId,
            subtitles = emptyList(),
            chapters = emptyList(),
            durationSeconds = 300L,
            title = "YOU WON'T BELIEVE WHAT HAPPENED",
            channel = "Test Channel",
        )

        await { vm.videoState.value.aiAnalyzed }
        assertEquals("Cached +CTX Watch Title", vm.clickbaitCache.value[videoId]?.honestTitle)
        assertEquals("Cached +CTX Watch Title", vm.videoState.value.clickbait?.honestTitle)
        assertEquals(1, vm.videoState.value.sponsorSegments.size)
        assertEquals(AiCategories.SELFPROMO, vm.videoState.value.sponsorSegments.single().category)
    }

    @Test
    fun scoreClickbaitForVideos_prefersCachedAiLabelCacheOverFeedOnlyInference() {
        val dir = Files.createTempDirectory("youpipe-score-cache-test").toFile()
        try {
            val cache = AiLabelCache(dir)
            cache.write(
                301L,
                AiLabelCache.AiLabels(
                    clickbait = ClickbaitResult(score = 0.91f, honestTitle = "Disk +CTX Honest Title"),
                    hasTranscript = true,
                ),
            )
            val feedInferenceTitles = mutableListOf<String>()
            vm.scoreClickbaitForVideosInternal(
                videos = listOf(
                    videoInfo(301L, "SHOCKING TITLE 1"),
                    videoInfo(302L, "SHOCKING TITLE 2"),
                ),
                isEnabled = { true },
                labelCache = cache,
                hasNativeT5 = { true },
                rewriteFeedTitle = { title, _ ->
                    feedInferenceTitles.add(title)
                    ClickbaitResult(score = 0.86f, honestTitle = "Feed rewrite: $title")
                },
                fallbackModels = { null },
            )

            assertEquals(listOf("SHOCKING TITLE 2"), feedInferenceTitles)
            assertEquals("Disk +CTX Honest Title", vm.clickbaitCache.value[301L]?.honestTitle)
            assertEquals("Feed rewrite: SHOCKING TITLE 2", vm.clickbaitCache.value[302L]?.honestTitle)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun scoreClickbaitForVideos_deduplicatesConcurrentAndRepeatedCalls() {
        val dir = Files.createTempDirectory("youpipe-score-dedupe-test").toFile()
        try {
            val cache = AiLabelCache(dir)
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            val invocations = AtomicInteger(0)
            val videos = listOf(
                videoInfo(401L, "First Clickbait"),
                videoInfo(401L, "First Clickbait"),
                videoInfo(402L, "Second Clickbait"),
            )

            val firstThread = Thread {
                vm.scoreClickbaitForVideosInternal(
                    videos = videos,
                    isEnabled = { true },
                    labelCache = cache,
                    hasNativeT5 = { true },
                    rewriteFeedTitle = { title, _ ->
                        invocations.incrementAndGet()
                        entered.countDown()
                        release.await(5, TimeUnit.SECONDS)
                        ClickbaitResult(score = 0.90f, honestTitle = "Honest $title")
                    },
                    fallbackModels = { null },
                )
            }
            firstThread.start()
            assertTrue(entered.await(5, TimeUnit.SECONDS))

            // Concurrent call while firstThread holds 401 and 402 in-flight must skip both.
            vm.scoreClickbaitForVideosInternal(
                videos = videos,
                isEnabled = { true },
                labelCache = cache,
                hasNativeT5 = { true },
                rewriteFeedTitle = { title, _ ->
                    invocations.incrementAndGet()
                    ClickbaitResult(score = 0.90f, honestTitle = "Duplicate $title")
                },
                fallbackModels = { null },
            )
            assertEquals(1, invocations.get())

            release.countDown()
            firstThread.join(5_000)
            assertFalse(firstThread.isAlive)
            assertEquals(2, invocations.get())

            // Repeated call after completion must hit clickbaitCache and invoke 0 times.
            vm.scoreClickbaitForVideosInternal(
                videos = videos,
                isEnabled = { true },
                labelCache = cache,
                hasNativeT5 = { true },
                rewriteFeedTitle = { title, _ ->
                    invocations.incrementAndGet()
                    ClickbaitResult(score = 0.90f, honestTitle = "Repeated $title")
                },
                fallbackModels = { null },
            )
            assertEquals(2, invocations.get())
            assertEquals("Honest First Clickbait", vm.clickbaitCache.value[401L]?.honestTitle)
            assertEquals("Honest Second Clickbait", vm.clickbaitCache.value[402L]?.honestTitle)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun scoreClickbaitForVideos_inFlightFeedOnlyDoesNotOverwriteWatchPageCtx() {
        val dir = Files.createTempDirectory("youpipe-score-race-test").toFile()
        try {
            val cache = AiLabelCache(dir)
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)

            val feedThread = Thread {
                vm.scoreClickbaitForVideosInternal(
                    videos = listOf(videoInfo(501L, "Bait Video")),
                    isEnabled = { true },
                    labelCache = cache,
                    hasNativeT5 = { true },
                    rewriteFeedTitle = { _, _ ->
                        entered.countDown()
                        release.await(5, TimeUnit.SECONDS)
                        ClickbaitResult(score = 0.82f, honestTitle = "Stale feed-only title")
                    },
                    fallbackModels = { null },
                )
            }
            feedThread.start()
            assertTrue(entered.await(5, TimeUnit.SECONDS))

            // Watch-page +CTX result arrives while feed-only scoring is still running.
            vm.publishAiLabels(
                501L,
                AiLabelCache.AiLabels(
                    clickbait = ClickbaitResult(score = 0.97f, honestTitle = "Watch-page +CTX title"),
                    hasTranscript = true,
                ),
            )

            release.countDown()
            feedThread.join(5_000)
            assertEquals("Watch-page +CTX title", vm.clickbaitCache.value[501L]?.honestTitle)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun loadVideo_offlineDownloadedPlaybackLoadsCachedAiSegmentsAndTitle() {
        val videoId = 777L
        val cachedSegment = AiSegment(AiCategories.SPONSOR, 12_000L, 45_000L, 0.96f)
        vm.aiLabelCache().write(
            videoId,
            AiLabelCache.AiLabels(
                segments = listOf(cachedSegment),
                clickbait = ClickbaitResult(score = 0.95f, honestTitle = "Honest Offline Title"),
                hasTranscript = true,
            ),
        )
        val downloaded = DownloadedVideo(
            id = videoId,
            videoItem = videoInfo(videoId, "INSANE OFFLINE CLICKBAIT"),
            filePath = "/dl/777.mp4",
            audioPath = "/dl/777.m4a",
            timestamp = Instant.fromEpochSeconds(1_700_300_000L),
        )

        vm.loadVideo(videoId, downloaded)
        await { vm.videoState.value.data != null || vm.videoState.value.error }

        val state = vm.videoState.value
        assertFalse(state.error)
        assertEquals(videoId, state.videoId)
        assertEquals("INSANE OFFLINE CLICKBAIT", state.data?.title)
        assertEquals(listOf(cachedSegment), state.sponsorSegments)
        assertEquals("Honest Offline Title", state.clickbait?.honestTitle)
        assertTrue(state.hasTranscript)
        assertTrue(state.aiAnalyzed)
        assertEquals("Honest Offline Title", vm.clickbaitCache.value[videoId]?.honestTitle)
    }
}
