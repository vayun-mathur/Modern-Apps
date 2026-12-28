package com.vayunmathur.podcasts.service

import android.content.Context
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.podcasts.data.Audiobook
import com.vayunmathur.podcasts.data.DownloadStatus
import com.vayunmathur.podcasts.data.MediaKind
import com.vayunmathur.podcasts.data.PodcastEpisode
import com.vayunmathur.podcasts.data.PodcastShow
import com.vayunmathur.podcasts.data.QueueItem
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PodcastLibraryTreeTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @OptIn(UnstableApi::class)
    @Test
    fun rootExposesFiveCarTabsWithExpectedMediaConstantsExtras() {
        val tree = PodcastLibraryTree()
        val root = tree.rootItem()
        assertEquals(PodcastLibraryTree.ROOT, root.mediaId)
        assertEquals(true, root.mediaMetadata.isBrowsable)
        assertEquals(false, root.mediaMetadata.isPlayable)
        assertEquals(
            MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
            root.mediaMetadata.extras?.getInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE),
        )
        assertEquals(
            MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM,
            root.mediaMetadata.extras?.getInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE),
        )

        val tabs = tree.children(PodcastLibraryTree.ROOT)
        assertEquals(
            listOf(
                PodcastLibraryTree.TAB_LATEST,
                PodcastLibraryTree.TAB_SHOWS,
                PodcastLibraryTree.TAB_DOWNLOADS,
                PodcastLibraryTree.TAB_AUDIOBOOKS,
                PodcastLibraryTree.TAB_QUEUE,
            ),
            tabs.map { it.mediaId },
        )
        val showsTab = tabs.first { it.mediaId == PodcastLibraryTree.TAB_SHOWS }
        assertEquals(
            MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
            showsTab.mediaMetadata.extras?.getInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE),
        )
        val downloadsTab = tabs.first { it.mediaId == PodcastLibraryTree.TAB_DOWNLOADS }
        assertEquals(
            MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM,
            downloadsTab.mediaMetadata.extras?.getInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE),
        )
    }

    @OptIn(UnstableApi::class)
    @Test
    fun populatedSnapshotServesShowsGridDownloadsAndAudiobooks() {
        val tree = samplePopulatedTree()

        val showNodes = tree.children(PodcastLibraryTree.TAB_SHOWS)
        assertEquals(1, showNodes.size)
        assertEquals(
            "https://static.maproj.org/podcasts/v1/art/99pi.jpg",
            showNodes[0].mediaMetadata.artworkUri.toString(),
        )
        assertEquals(
            MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
            showNodes[0].mediaMetadata.extras?.getInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_SINGLE_ITEM),
        )

        val showEps = tree.children("${PodcastLibraryTree.PREFIX_SHOW}show1")
        assertEquals(listOf("The Hidden Grid", "Curb Cuts"), showEps.map { it.mediaMetadata.title.toString() })

        val downloads = tree.children(PodcastLibraryTree.TAB_DOWNLOADS)
        assertEquals(1, downloads.size)
        assertEquals(
            MediaConstants.EXTRAS_VALUE_STATUS_DOWNLOADED,
            downloads[0].mediaMetadata.extras?.getLong(MediaConstants.EXTRAS_KEY_DOWNLOAD_STATUS),
        )
        assertEquals(
            MediaConstants.EXTRAS_VALUE_STATUS_NOT_DOWNLOADED,
            showEps[1].mediaMetadata.extras?.getLong(MediaConstants.EXTRAS_KEY_DOWNLOAD_STATUS),
        )

        val books = tree.children(PodcastLibraryTree.TAB_AUDIOBOOKS)
        assertEquals(1, books.size)
        assertEquals(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK, books[0].mediaMetadata.mediaType)
        assertEquals(
            MediaConstants.EXTRAS_VALUE_STATUS_DOWNLOADED,
            books[0].mediaMetadata.extras?.getLong(MediaConstants.EXTRAS_KEY_DOWNLOAD_STATUS),
        )
    }

    @Test
    fun populatedSnapshotServesQueuePlaybackResolutionAndSearch() {
        val tree = samplePopulatedTree()

        val queueItems = tree.children(PodcastLibraryTree.TAB_QUEUE)
        assertEquals(listOf("Curb Cuts", "Dune"), queueItems.map { it.mediaMetadata.title.toString() })

        val playableEp = tree.resolveForPlayback("${PodcastLibraryTree.PREFIX_EPISODE}ep1")
        assertNotNull(playableEp)
        assertEquals("https://cdn.example.com/ep1.mp3", playableEp.localConfiguration?.uri.toString())

        val playableBook = tree.resolveForPlayback("${PodcastLibraryTree.PREFIX_AUDIOBOOK}book1")
        assertNotNull(playableBook)
        assertEquals("content://media/external/audio/101", playableBook.localConfiguration?.uri.toString())

        assertTrue(tree.searchResults("Invisible").isNotEmpty())
        assertEquals(1, tree.searchPlayableItems("Dune").size)
        assertNull(tree.resolveForPlayback("unknown_item"))
    }

    private fun samplePopulatedTree(): PodcastLibraryTree {
        val tree = PodcastLibraryTree()
        val show =
            PodcastShow(
                id = "show1",
                title = "99% Invisible",
                author = "Roman Mars",
                feedUrl = "https://static.maproj.org/podcasts/v1/feeds/99pi.json",
                artworkUrl = "https://static.maproj.org/podcasts/v1/art/99pi.jpg",
                subscribed = true,
            )
        val epDownloaded =
            PodcastEpisode(
                id = "ep1",
                showId = show.id,
                title = "The Hidden Grid",
                audioUrl = "https://cdn.example.com/ep1.mp3",
                publishedAtMillis = FIXED_TIME,
                durationMs = 2_400_000L,
                downloadStatus = DownloadStatus.DOWNLOADED,
            )
        val epStreaming =
            PodcastEpisode(
                id = "ep2",
                showId = show.id,
                title = "Curb Cuts",
                audioUrl = "https://cdn.example.com/ep2.mp3",
                publishedAtMillis = FIXED_TIME - 3_600_000L,
                durationMs = 1_800_000L,
                downloadStatus = DownloadStatus.NONE,
            )
        val book =
            Audiobook(
                id = "book1",
                title = "Dune",
                author = "Frank Herbert",
                contentUri = "content://media/external/audio/101",
                durationMs = 28_800_000L,
                addedAtMillis = FIXED_TIME,
            )
        val queue =
            listOf(
                QueueItem(itemId = epStreaming.id, itemType = MediaKind.EPISODE, sortOrder = 0),
                QueueItem(itemId = book.id, itemType = MediaKind.AUDIOBOOK, sortOrder = 1),
            )
        tree.updateSnapshot(
            shows = listOf(show),
            episodes = listOf(epDownloaded, epStreaming),
            downloads = listOf(epDownloaded),
            audiobooks = listOf(book),
            queue = queue,
        )
        return tree
    }

    @OptIn(UnstableApi::class)
    @Test
    fun carSpeedCyclingIconsAndPaginationWorkCleanly() {
        assertEquals(1.25f, PodcastPlaybackService.nextCarSpeed(1.0f))
        assertEquals(1.5f, PodcastPlaybackService.nextCarSpeed(1.25f))
        assertEquals(2.0f, PodcastPlaybackService.nextCarSpeed(1.5f))
        assertEquals(1.0f, PodcastPlaybackService.nextCarSpeed(2.0f))
        assertEquals(1.25f, PodcastPlaybackService.nextCarSpeed(0.75f))

        assertEquals(CommandButton.ICON_PLAYBACK_SPEED_1_0, PodcastPlaybackService.speedIconFor(1.0f))
        assertEquals(CommandButton.ICON_PLAYBACK_SPEED_1_2, PodcastPlaybackService.speedIconFor(1.25f))
        assertEquals(CommandButton.ICON_PLAYBACK_SPEED_1_5, PodcastPlaybackService.speedIconFor(1.5f))
        assertEquals(CommandButton.ICON_PLAYBACK_SPEED_2_0, PodcastPlaybackService.speedIconFor(2.0f))

        val items = (1..5).map { MediaItem.Builder().setMediaId(it.toString()).build() }
        assertEquals(listOf("1", "2"), paginatePodcastItems(items, 0, 2).map { it.mediaId })
        assertEquals(listOf("5"), paginatePodcastItems(items, 2, 2).map { it.mediaId })
        assertEquals(emptyList(), paginatePodcastItems(items, 3, 2))
    }

    @OptIn(UnstableApi::class)
    @Test
    fun podcastPlaybackServiceExposesMediaLibraryAndCustomActions() {
        val controller = Robolectric.buildService(PodcastPlaybackService::class.java)
        val service = controller.create().get()
        try {
            val info =
                MediaSession.ControllerInfo.createTestOnlyControllerInfo(
                    context.packageName,
                    1,
                    1,
                    1,
                    1,
                    true,
                    Bundle.EMPTY,
                    true,
                )
            val session = service.onGetSession(info)
            assertNotNull(session)
            val implField = MediaSession::class.java.getDeclaredField("impl").apply { isAccessible = true }
            val impl = implField.get(session)
            val onConnect =
                impl.javaClass
                    .getMethod("onConnectOnHandler", MediaSession.ControllerInfo::class.java)
                    .apply { isAccessible = true }

            @Suppress("UNCHECKED_CAST")
            val result =
                (
                    onConnect.invoke(impl, info)
                        as com.google.common.util.concurrent.ListenableFuture<MediaSession.ConnectionResult>
                ).get()
            assertTrue(result.isAccepted)
            assertTrue(
                result.availableSessionCommands.contains(SessionCommand.COMMAND_CODE_LIBRARY_GET_LIBRARY_ROOT),
            )
            assertTrue(
                result.availableSessionCommands.contains(
                    SessionCommand(PodcastPlaybackService.ACTION_SKIP_BACK, Bundle.EMPTY),
                ),
            )
            assertTrue(
                result.availableSessionCommands.contains(
                    SessionCommand(PodcastPlaybackService.ACTION_SKIP_FORWARD, Bundle.EMPTY),
                ),
            )
            assertTrue(
                result.availableSessionCommands.contains(
                    SessionCommand(PodcastPlaybackService.ACTION_CYCLE_SPEED, Bundle.EMPTY),
                ),
            )
        } finally {
            controller.destroy()
        }
    }

    private companion object {
        const val FIXED_TIME = 1_760_000_000_000L
    }
}
