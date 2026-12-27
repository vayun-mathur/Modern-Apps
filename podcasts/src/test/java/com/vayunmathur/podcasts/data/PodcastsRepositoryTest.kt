package com.vayunmathur.podcasts.data

import android.content.Context
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.util.databases
import com.vayunmathur.podcasts.domain.ChapterMark
import com.vayunmathur.podcasts.domain.ChaptersParser
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class PodcastsRepositoryTest {
    private lateinit var context: Context
    private lateinit var repository: PodcastsRepository
    private lateinit var prefs: PodcastsPrefs

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        synchronized(databases) {
            databases[PodcastsDatabase::class] =
                Room
                    .inMemoryDatabaseBuilder(context, PodcastsDatabase::class.java)
                    .allowMainThreadQueries()
                    .build()
        }
        repository = PodcastsRepository.get(context)
        prefs = PodcastsPrefs(context)
    }

    @Test
    fun persistsShowsEpisodesAndQueueOrdering() =
        runTest {
            val (show, ep1, ep2) = sampleShowAndEpisodes()
            repository.upsertShowAndEpisodes(show, listOf(ep1, ep2))
            assertEquals(1, repository.subscribedShows.first().size)
            assertEquals(2, repository.subscribedEpisodes.first().size)

            repository.library.enqueue(ep1.id, MediaKind.EPISODE, playNext = false, nowMillis = FIXED_TIME)
            repository.library.enqueue(ep2.id, MediaKind.EPISODE, playNext = true, nowMillis = FIXED_TIME)
            assertEquals(
                listOf(ep2.id, ep1.id),
                repository.library.queue
                    .first()
                    .map { it.itemId },
            )

            repository.library.moveQueueItem(0, 1)
            assertEquals(
                listOf(ep1.id, ep2.id),
                repository.library.queue
                    .first()
                    .map { it.itemId },
            )
            repository.library.clearQueue()
            assertTrue(
                repository.library.queue
                    .first()
                    .isEmpty(),
            )
        }

    @Test
    fun persistsResumeProgressAudiobooksAndBookmarks() =
        runTest {
            val (show, ep1, _) = sampleShowAndEpisodes()
            repository.upsertShowAndEpisodes(show, listOf(ep1))

            repository.saveProgress(ep1.id, false, 400_000L, 1_800_000L, FIXED_TIME)
            assertEquals(400_000L, repository.episodeById(ep1.id)?.positionMs)
            assertFalse(repository.episodeById(ep1.id)?.played ?: true)

            repository.saveProgress(ep1.id, false, 1_790_000L, 1_800_000L, FIXED_TIME)
            assertEquals(0L, repository.episodeById(ep1.id)?.positionMs)
            assertTrue(repository.episodeById(ep1.id)?.played ?: false)

            val book =
                Audiobook(
                    id = "book:1",
                    title = "The Left Hand of Winter",
                    author = "N. K. Mercer",
                    contentUri = "content://example/book1.m4b",
                    durationMs = 10_000_000L,
                    chaptersJson = ChaptersParser.encodeChapters(listOf(ChapterMark("Part 1", 0L, 500_000L))),
                    addedAtMillis = FIXED_TIME,
                )
            repository.library.upsertAudiobook(book)
            repository.library.setAudiobookSpeed(book.id, 1.5f)
            assertEquals(1.5f, repository.library.audiobookById(book.id)?.playbackSpeed)

            repository.library.addBookmark(book.id, true, 123_000L, "Key quote", FIXED_TIME)
            val bookmarks = repository.library.observeBookmarksFor(book.id).first()
            assertEquals(1, bookmarks.size)
            assertEquals("Key quote", bookmarks.first().note)
        }

    @Test
    fun importsExportsOpmlAndPersistsPrefs() =
        runTest {
            val (show, ep1, _) = sampleShowAndEpisodes()
            repository.upsertShowAndEpisodes(show, listOf(ep1))

            val opml = repository.exportOpml()
            assertTrue(opml.contains("Signal &amp; Craft"))
            val added =
                repository.importOpml(
                    "<opml version=\"2.0\"><body>" +
                        "<outline text=\"Extra\" xmlUrl=\"https://example.com/extra.xml\" />" +
                        "</body></opml>",
                    nowMillis = FIXED_TIME,
                )
            assertEquals(1, added)

            prefs.setDefaultPlaybackSpeed(1.75f)
            prefs.setSkipBackSeconds(10)
            prefs.setSkipForwardSeconds(45)
            prefs.setAutoDeletePlayed(false)
            assertEquals(1.75f, prefs.defaultPlaybackSpeed.first())
            assertEquals(10, prefs.skipBackSeconds.first())
            assertEquals(45, prefs.skipForwardSeconds.first())
            assertFalse(prefs.autoDeletePlayed.first())
        }

    private fun sampleShowAndEpisodes(): Triple<PodcastShow, PodcastEpisode, PodcastEpisode> {
        val show =
            PodcastShow(
                id = "srv:signal",
                title = "Signal & Craft",
                author = "Mina Okafor",
                feedUrl = "https://static.maproj.org/podcasts/v1/feeds/signal.json",
                catalogId = "signal",
                subscribed = true,
                subscribedAtMillis = FIXED_TIME,
            )
        val ep1 =
            PodcastEpisode(
                id = "ep:1",
                showId = show.id,
                title = "Undersea Fiber",
                audioUrl = "https://example.com/ep1.mp3",
                publishedAtMillis = FIXED_TIME,
                durationMs = 1_800_000L,
            )
        val ep2 =
            PodcastEpisode(
                id = "ep:2",
                showId = show.id,
                title = "Acoustic Traps",
                audioUrl = "https://example.com/ep2.mp3",
                publishedAtMillis = FIXED_TIME - 3_600_000L,
                durationMs = 1_200_000L,
            )
        return Triple(show, ep1, ep2)
    }

    private companion object {
        const val FIXED_TIME = 1_760_000_000_000L
    }
}
