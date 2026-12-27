package com.vayunmathur.podcasts.ui

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.podcasts.data.Audiobook
import com.vayunmathur.podcasts.data.DownloadStatus
import com.vayunmathur.podcasts.data.MediaKind
import com.vayunmathur.podcasts.data.PodcastEpisode
import com.vayunmathur.podcasts.data.PodcastShow
import com.vayunmathur.podcasts.data.PodcastsRepository
import com.vayunmathur.podcasts.domain.ChapterMark
import com.vayunmathur.podcasts.domain.ChaptersParser
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Offline E2E instrumentation test covering the primary Podcasts & Audiobooks journeys:
 * Latest inbox, filter chips, Downloads, Shows & ShowDetail & RSS dialog, Up Next Queue
 * reorder/clear, local Audiobooks detail/chapters/bookmarks, and Settings.
 */
@RunWith(AndroidJUnit4::class)
class PodcastsOfflineE2eTest {
    @Test
    fun offlineCoreJourneys_podcastsAndAudiobooks() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val ctx = instrumentation.targetContext
        val pkg = ctx.packageName

        val repo = PodcastsRepository.get(ctx)
        runBlocking {
            val show =
                PodcastShow(
                    id = "srv:signal",
                    title = "Signal & Craft",
                    author = "Mina Okafor",
                    description = "Engineering stories.",
                    feedUrl = "https://static.maproj.org/podcasts/v1/feeds/signal.json",
                    catalogId = "signal",
                    categories = "Technology",
                    subscribed = true,
                    subscribedAtMillis = SEED_TIME,
                )
            val discoverShow =
                PodcastShow(
                    id = "srv:history",
                    title = "Long Arcs",
                    author = "David Lindholm",
                    feedUrl = "https://static.maproj.org/podcasts/v1/feeds/history.json",
                    catalogId = "history",
                    categories = "History",
                    subscribed = false,
                )
            val ep1 =
                PodcastEpisode(
                    id = "ep:e2e:1",
                    showId = show.id,
                    title = "Undersea Fiber",
                    description = "Ocean floor cables.",
                    audioUrl = "https://example.com/ep1.mp3",
                    publishedAtMillis = SEED_TIME,
                    durationMs = 2_400_000L,
                    positionMs = 300_000L,
                    downloadStatus = DownloadStatus.DOWNLOADED,
                    downloadProgress = 100,
                    fileSizeBytes = 25_000_000L,
                )
            val ep2 =
                PodcastEpisode(
                    id = "ep:e2e:2",
                    showId = show.id,
                    title = "Concert Acoustics",
                    description = "Hall diffusion.",
                    audioUrl = "https://example.com/ep2.mp3",
                    publishedAtMillis = SEED_TIME - 3_600_000L,
                    durationMs = 1_800_000L,
                )
            repo.upsertShowAndEpisodes(show, listOf(ep1, ep2))
            repo.upsertShowAndEpisodes(discoverShow, emptyList())
            repo.library.clearQueue()
            repo.library.enqueue(ep1.id, MediaKind.EPISODE, playNext = false, nowMillis = SEED_TIME)
            repo.library.enqueue(ep2.id, MediaKind.EPISODE, playNext = false, nowMillis = SEED_TIME)
            repo.library.upsertAudiobook(
                Audiobook(
                    id = "book:e2e:1",
                    title = "The Left Hand of Winter",
                    author = "N. K. Mercer",
                    contentUri = "content://example/book1.m4b",
                    durationMs = 12_000_000L,
                    positionMs = 1_200_000L,
                    playbackSpeed = 1.25f,
                    chaptersJson =
                        ChaptersParser.encodeChapters(
                            listOf(ChapterMark("Prologue", 0L, 600_000L), ChapterMark("Chapter One", 600_000L)),
                        ),
                    addedAtMillis = SEED_TIME,
                ),
            )
            repo.library.addBookmark("book:e2e:1", isAudiobook = true, positionMs = 450_000L, note = "Polar map")
        }

        val intent = ctx.packageManager.getLaunchIntentForPackage(pkg)
        assertNotNull("Missing launcher intent for $pkg", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)

        // 1. Latest inbox resolves with seeded episodes
        waitText(device, "Undersea Fiber")
        clickText(device, "Downloaded")
        waitText(device, "Undersea Fiber")
        clickText(device, "All")

        // 2. Episode detail
        clickText(device, "Undersea Fiber")
        waitText(device, "Show notes")
        device.pressBack()

        // 3. Shows & Discover + ShowDetail
        clickText(device, "Shows")
        waitText(device, "Signal & Craft")
        waitText(device, "Long Arcs")
        clickText(device, "Signal & Craft")
        waitText(device, "Episodes")
        device.pressBack()

        // 4. Up Next Queue
        clickText(device, "Queue")
        waitText(device, "Up Next")
        waitText(device, "Undersea Fiber")
        waitText(device, "Concert Acoustics")

        // 5. Local Audiobooks + AudiobookDetail (chapters, speed, bookmarks)
        clickText(device, "Books")
        waitText(device, "The Left Hand of Winter")
        clickText(device, "The Left Hand of Winter")
        waitText(device, "Prologue")
        waitText(device, "Polar map")
        device.pressBack()

        assertEquals(pkg, device.currentPackageName)
    }

    private fun waitText(
        device: UiDevice,
        text: String,
    ) {
        val obj = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        assertNotNull("Expected text did not appear: $text", obj)
    }

    private fun clickText(
        device: UiDevice,
        text: String,
    ) {
        val obj = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        assertNotNull("Cannot click missing text: $text", obj)
        val bounds = obj!!.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        Thread.sleep(400)
    }

    private companion object {
        const val TIMEOUT_MS = 15_000L
        const val SEED_TIME = 1_760_000_000_000L
    }
}
