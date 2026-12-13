package com.vayunmathur.files.platform

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ShadowEnvironmentFix::class])
class FilesHomeStartupTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private class TestHomeModel(
        application: Application,
    ) : FilesTrashModel(application)

    private fun fakeItem(name: String): FileBrowserItem =
        FileBrowserItem(
            name = name,
            isDirectory = false,
            size = 42L,
            realFile = File("/storage/emulated/0/$name"),
            zipInnerPath = null,
            key = "/storage/emulated/0/$name",
        )

    @Test
    fun `loadHome runs storage bookmarks and recents in parallel and unblocks hasLoaded before recents finish`() =
        runBlocking {
            val model = TestHomeModel(app)
            val storageStarted = CompletableDeferred<Unit>()
            val bookmarksStarted = CompletableDeferred<Unit>()
            val recentsStarted = CompletableDeferred<Unit>()
            val storageGate = CompletableDeferred<Unit>()
            val bookmarksGate = CompletableDeferred<Unit>()
            val recentsGate = CompletableDeferred<Unit>()

            val expectedStorage = StorageInfo(totalBytes = 128_000_000_000L, freeBytes = 64_000_000_000L)
            val expectedBookmarks = listOf(fakeItem("Docs"))
            val expectedRecents = listOf(fakeItem("recent-photo.jpg"))

            model.storageReader = {
                storageStarted.complete(Unit)
                storageGate.await()
                expectedStorage
            }
            model.bookmarksReader = {
                bookmarksStarted.complete(Unit)
                bookmarksGate.await()
                expectedBookmarks
            }
            model.recentsReader = {
                recentsStarted.complete(Unit)
                recentsGate.await()
                expectedRecents
            }

            try {
                model.loadHome()

                // All three IO reads must start concurrently before any gate is released.
                withTimeout(5_000) {
                    storageStarted.await()
                    bookmarksStarted.await()
                    recentsStarted.await()
                }
                assertFalse(model.hasLoaded.value)
                assertFalse(model.hasLoadedRecents.value)

                // Completing storage + bookmarks flips hasLoaded immediately while recents stay blocked.
                storageGate.complete(Unit)
                bookmarksGate.complete(Unit)
                withTimeout(5_000) { model.hasLoaded.first { it } }

                assertTrue(model.hasLoaded.value)
                assertEquals(expectedStorage, model.storage.value)
                assertEquals(expectedBookmarks, model.bookmarks.value)
                assertFalse(model.hasLoadedRecents.value)
                assertTrue(model.recents.value.isEmpty())

                // Completing recents streams them in and flips hasLoadedRecents.
                recentsGate.complete(Unit)
                withTimeout(5_000) { model.hasLoadedRecents.first { it } }

                assertTrue(model.hasLoadedRecents.value)
                assertEquals(expectedRecents, model.recents.value)
            } finally {
                storageGate.complete(Unit)
                bookmarksGate.complete(Unit)
                recentsGate.complete(Unit)
            }
        }

    @Test
    fun `re-invoking loadHome cancels stale load without flipping flags early`() =
        runBlocking {
            val model = TestHomeModel(app)
            val firstStarted = CompletableDeferred<Unit>()
            val firstGate = CompletableDeferred<Unit>()
            val secondGate = CompletableDeferred<Unit>()

            val secondStorage = StorageInfo(totalBytes = 256_000L, freeBytes = 128_000L)
            val secondRecents = listOf(fakeItem("fresh.pdf"))

            model.storageReader = {
                firstStarted.complete(Unit)
                firstGate.await()
                StorageInfo(totalBytes = 1L, freeBytes = 1L)
            }
            model.bookmarksReader = {
                firstGate.await()
                emptyList()
            }
            model.recentsReader = {
                firstGate.await()
                emptyList()
            }

            try {
                model.loadHome()
                withTimeout(5_000) { firstStarted.await() }

                model.storageReader = {
                    secondGate.await()
                    secondStorage
                }
                model.bookmarksReader = {
                    secondGate.await()
                    emptyList()
                }
                model.recentsReader = {
                    secondGate.await()
                    secondRecents
                }

                model.loadHome()

                // Cancelling the first load must not flip either loaded flag before the second finishes.
                assertFalse(model.hasLoaded.value)
                assertFalse(model.hasLoadedRecents.value)

                secondGate.complete(Unit)
                withTimeout(5_000) { model.hasLoaded.first { it } }
                withTimeout(5_000) { model.hasLoadedRecents.first { it } }

                assertEquals(secondStorage, model.storage.value)
                assertEquals(secondRecents, model.recents.value)
            } finally {
                firstGate.complete(Unit)
                secondGate.complete(Unit)
            }
        }
}
