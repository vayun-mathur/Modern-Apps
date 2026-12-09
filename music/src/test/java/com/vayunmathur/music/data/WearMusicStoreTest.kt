package com.vayunmathur.music.data

import com.vayunmathur.library.wearlink.music.WearAlbum
import com.vayunmathur.library.wearlink.music.WearMusicOp
import com.vayunmathur.library.wearlink.music.WearMusicProtocol
import com.vayunmathur.library.wearlink.music.WearOpKind
import com.vayunmathur.library.wearlink.music.WearPageId
import com.vayunmathur.library.wearlink.music.WearPageKey
import com.vayunmathur.library.wearlink.music.WearPageSnapshot
import com.vayunmathur.library.wearlink.music.WearPlaybackState
import com.vayunmathur.library.wearlink.music.WearPlaylist
import com.vayunmathur.library.wearlink.music.WearTrack
import com.vayunmathur.library.wearlink.music.WearWatchState
import kotlinx.serialization.encodeToString
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Regression tests for [WearMusicStore]:
 * - Conduit replay dedupe + cursor-gated merge + stale generation rejection
 * - Atomic temp-file persistence off caller thread
 * - Search snapshots kept in memory only (not written to wear-music-pages.json)
 * - Cross-thread synchronization across concurrent page/playback/op mutations
 */
class WearMusicStoreTest {

    private fun tempDir(): File = Files.createTempDirectory("wear-music-store-test").toFile()

    private val directExecutor = Executor { runnable -> runnable.run() }

    private fun newStore(
        dir: File,
        sentOps: MutableList<WearMusicOp> = mutableListOf(),
        watchStates: MutableList<WearWatchState> = mutableListOf(),
        executor: Executor = directExecutor,
    ): WearMusicStore = WearMusicStore(
        filesDir = dir,
        sendOp = { synchronized(sentOps) { sentOps += it } },
        publishState = { synchronized(watchStates) { watchStates += it } },
        persistExecutor = executor,
    )

    @Test
    fun conduitReplayOfFirstPageReplacesWithoutDuplicating() {
        val page = WearPageId(WearPageKey.HOME)
        val first = WearPageSnapshot(
            page = page,
            generation = 1_700_000_001_000L,
            tracks = listOf(WearTrack(1L, "Alpha"), WearTrack(2L, "Beta")),
            nextCursor = "2",
            totalCount = 4,
            cursor = "",
        )
        val merged1 = mergePageSnapshot(null, first)
        val replayed = mergePageSnapshot(merged1, first)
        assertNotNull(replayed)
        assertEquals(listOf(1L, 2L), replayed.tracks.map { it.id })
        assertEquals("2", replayed.nextCursor)
        assertEquals(4, replayed.totalCount)
    }

    @Test
    fun cursorPageAppendsDeduplicatesAndUpdatesTotalCount() {
        val page = WearPageId(WearPageKey.ALBUMS)
        val page1 = WearPageSnapshot(
            page = page,
            generation = 1_700_000_001_000L,
            albums = listOf(WearAlbum(1L, "A"), WearAlbum(2L, "B")),
            nextCursor = "2",
            totalCount = 3,
            cursor = "",
        )
        val page2 = WearPageSnapshot(
            page = page,
            generation = 1_700_000_002_000L,
            albums = listOf(WearAlbum(2L, "B"), WearAlbum(3L, "C")),
            nextCursor = "",
            totalCount = 4,
            cursor = "2",
        )
        val merged = mergePageSnapshot(page1, page2)
        assertNotNull(merged)
        assertEquals(listOf(1L, 2L, 3L), merged.albums.map { it.id })
        assertEquals("", merged.nextCursor)
        assertEquals(4, merged.totalCount)
        assertEquals("2", merged.cursor)

        // Conduit replay of page2 must not duplicate items.
        val replayed = mergePageSnapshot(merged, page2)
        assertNotNull(replayed)
        assertEquals(listOf(1L, 2L, 3L), replayed.albums.map { it.id })
    }

    @Test
    fun staleGenerationSnapshotIsRejected() {
        val page = WearPageId(WearPageKey.HOME)
        val newer = WearPageSnapshot(
            page = page,
            generation = 1_700_000_005_000L,
            tracks = listOf(WearTrack(10L, "Fresh")),
            totalCount = 1,
        )
        val stale = WearPageSnapshot(
            page = page,
            generation = 1_700_000_004_000L,
            tracks = listOf(WearTrack(1L, "Stale")),
            totalCount = 1,
        )
        assertNull(mergePageSnapshot(newer, stale))

        val dir = tempDir()
        try {
            val store = newStore(dir)
            store.setPage(newer)
            store.setPage(stale)
            assertEquals(listOf(10L), store.pages.value[page]?.tracks?.map { it.id })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun searchSnapshotsStayInMemoryAndAreNotPersistedToDisk() {
        val dir = tempDir()
        try {
            val store = newStore(dir)
            val homePage = WearPageId(WearPageKey.HOME)
            val searchPage = WearPageId(WearPageKey.SEARCH, query = "midnight")
            store.setPage(
                WearPageSnapshot(
                    page = homePage,
                    generation = 1_700_000_001_000L,
                    tracks = listOf(WearTrack(1L, "Midnight Run")),
                    totalCount = 1,
                ),
            )
            store.setPage(
                WearPageSnapshot(
                    page = searchPage,
                    generation = 1_700_000_002_000L,
                    tracks = listOf(WearTrack(1L, "Midnight Run")),
                    totalCount = 1,
                ),
            )
            // Search snapshot is available in memory.
            assertNotNull(store.pages.value[searchPage])

            // Disk file only contains persisted non-search pages.
            val reloaded = newStore(dir)
            assertNotNull(reloaded.pages.value[homePage])
            assertNull(reloaded.pages.value[searchPage])
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun writeFileAtomicallyReplacesFileAndLeavesNoTempFile() {
        val dir = tempDir()
        try {
            val target = File(dir, "wear-music-pages.json")
            writeFileAtomically(target, """{"v":1}""")
            assertEquals("""{"v":1}""", target.readText())
            writeFileAtomically(target, """{"v":2}""")
            assertEquals("""{"v":2}""", target.readText())
            assertFalse(File(dir, "wear-music-pages.json.tmp").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun enqueueOpStampsOpIdRejectsBlankPlaylistAndClearsOnReflection() {
        val dir = tempDir()
        try {
            val sent = mutableListOf<WearMusicOp>()
            val store = newStore(dir, sentOps = sent)

            // Blank CREATE_PLAYLIST is ignored.
            store.enqueueOp(WearMusicOp(WearOpKind.CREATE_PLAYLIST, text = "   "))
            assertTrue(sent.isEmpty())
            assertTrue(store.pendingOps.value.isEmpty())

            // Valid SEEK + CREATE_PLAYLIST get non-blank opIds.
            store.enqueueOp(WearMusicOp(WearOpKind.SEEK, positionMs = 45_000L))
            store.enqueueOp(WearMusicOp(WearOpKind.CREATE_PLAYLIST, text = "Road"))
            assertEquals(2, sent.size)
            assertTrue(sent.all { it.opId.isNotBlank() })

            // Playback state clears SEEK but retains CREATE_PLAYLIST.
            store.setPlayback(WearPlaybackState(trackId = 1L, title = "Song", positionMs = 45_000L))
            assertEquals(listOf(WearOpKind.CREATE_PLAYLIST), store.pendingOps.value.map { it.kind })

            // PLAYLISTS snapshot containing "Road" clears CREATE_PLAYLIST.
            store.setPage(
                WearPageSnapshot(
                    page = WearPageId(WearPageKey.PLAYLISTS),
                    generation = 1_700_000_003_000L,
                    playlists = listOf(WearPlaylist(1L, "Road")),
                    totalCount = 1,
                ),
            )
            assertTrue(store.pendingOps.value.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun concurrentStoreMutationsAndPersistenceStayConsistent() {
        val dir = tempDir()
        val ioExecutor = Executors.newSingleThreadExecutor()
        val workers = Executors.newFixedThreadPool(4)
        try {
            val store = newStore(dir, executor = ioExecutor)
            val threads = 4
            val perThread = 25
            val startLatch = CountDownLatch(1)
            val doneLatch = CountDownLatch(threads)
            repeat(threads) { t ->
                workers.execute {
                    startLatch.await()
                    repeat(perThread) { i ->
                        val id = (t * 100 + i + 1).toLong()
                        store.enqueueOp(WearMusicOp(WearOpKind.SEEK, positionMs = id * 1000L, opId = "op-$t-$i"))
                        store.setPage(
                            WearPageSnapshot(
                                page = WearPageId(WearPageKey.HOME),
                                generation = 1_700_000_000_000L + id,
                                tracks = listOf(WearTrack(id, "Track $id")),
                                totalCount = 1,
                            ),
                        )
                    }
                    doneLatch.countDown()
                }
            }
            startLatch.countDown()
            assertTrue(doneLatch.await(10, TimeUnit.SECONDS))
            ioExecutor.shutdown()
            assertTrue(ioExecutor.awaitTermination(10, TimeUnit.SECONDS))

            // All enqueued ops were accounted for with zero lost writes.
            assertEquals(threads * perThread, store.pendingOps.value.size)
            // Persisted files decode cleanly without corruption.
            val reloaded = newStore(dir)
            assertEquals(threads * perThread, reloaded.pendingOps.value.size)
            assertNotNull(reloaded.pages.value[WearPageId(WearPageKey.HOME)])
        } finally {
            workers.shutdownNow()
            ioExecutor.shutdownNow()
            dir.deleteRecursively()
        }
    }

    @Test
    fun loadPagesStripsLegacySearchPagesFromDisk() {
        val dir = tempDir()
        try {
            val legacy = listOf(
                WearPageSnapshot(
                    page = WearPageId(WearPageKey.SEARCH, query = "old"),
                    generation = 10L,
                    tracks = listOf(WearTrack(1L, "Old")),
                ),
                WearPageSnapshot(
                    page = WearPageId(WearPageKey.ALBUMS),
                    generation = 10L,
                    albums = listOf(WearAlbum(2L, "Keep")),
                ),
            )
            File(dir, "wear-music-pages.json").writeText(WearMusicProtocol.json.encodeToString(legacy))
            val store = newStore(dir)
            assertNull(store.pages.value[WearPageId(WearPageKey.SEARCH, query = "old")])
            assertNotNull(store.pages.value[WearPageId(WearPageKey.ALBUMS)])
        } finally {
            dir.deleteRecursively()
        }
    }
}
