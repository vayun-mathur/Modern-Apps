package com.vayunmathur.code.util

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.code.data.EditorPrefs
import com.vayunmathur.code.data.FakeTokenSealer
import com.vayunmathur.code.platform.EditorViewModel
import com.vayunmathur.code.platform.beforeRestoreFolderLoadForTest
import com.vayunmathur.code.platform.beforeRestoreTabReadForTest
import com.vayunmathur.code.platform.openFile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Tests [EditorViewModel] startup hydration, active-tab-first readiness, and deferred restore. */
@RunWith(RobolectricTestRunner::class)
class SessionRestoreTest {
    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    private val stores = ArrayList<ViewModelStore>()

    @AfterTest
    fun tearDown() {
        beforeRestoreTabReadForTest = null
        beforeRestoreFolderLoadForTest = null
        EditorPrefs.onDataReadForTest = null
        EditorPrefs.sealerForTest = null
        for (store in stores) store.clear()
        stores.clear()
        shadowOf(Looper.getMainLooper()).idle()
        val prefs = EditorPrefs(context)
        runOnIoAndPumpMain {
            prefs.resetAll()
            prefs.setSession(emptyList(), null)
            prefs.clearFolderPath()
            prefs.setFoldState(emptyMap())
            prefs.setRecentFiles(emptyList())
            prefs.setUserSnippets(emptyList())
        }
    }

    private fun createViewModel(): EditorViewModel {
        val app = context as Application
        val store = ViewModelStore().also { stores.add(it) }
        return ViewModelProvider(
            store,
            ViewModelProvider.AndroidViewModelFactory.getInstance(app),
        )[EditorViewModel::class.java]
    }

    private fun runOnIoAndPumpMain(block: suspend () -> Unit) {
        val done = AtomicBoolean(false)
        var failure: Throwable? = null
        CoroutineScope(Dispatchers.IO).launch {
            try {
                block()
            } catch (error: Throwable) {
                failure = error
            } finally {
                done.set(true)
            }
        }
        assertTrue(awaitCondition { done.get() }, "Timed out waiting for DataStore operation")
        failure?.let { throw it }
    }

    private fun awaitCondition(
        timeoutMs: Long = 10_000,
        predicate: () -> Boolean,
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS)
            if (predicate()) return true
            Thread.sleep(25)
        }
        shadowOf(Looper.getMainLooper()).idle()
        return predicate()
    }

    @Test
    fun freshViewModelRestoresSession() {
        val dir = Files.createTempDirectory("code-session-").toFile()
        val file = File(dir, "restore.kt").also { it.writeText("fun restored() {}") }
        val prefs = EditorPrefs(context)
        runOnIoAndPumpMain {
            prefs.setFolderPath(dir.absolutePath)
            prefs.setSession(listOf(file.absolutePath), file.absolutePath)
        }
        val reads = AtomicInteger(0)
        EditorPrefs.onDataReadForTest = { reads.incrementAndGet() }
        try {
            val v = createViewModel()
            assertTrue(awaitCondition { v.hasLoaded.value }, "hasLoaded should flip true after active tab restore")
            assertEquals(1, reads.get(), "startup should hydrate preferences in a single DataStore snapshot")
            assertTrue(v.tabs.any { it.name == "restore.kt" }, "tabs=${v.tabs.map { it.name }}")
            val restoredTab = v.tabs.first { it.name == "restore.kt" }
            assertEquals("fun restored() {}", restoredTab.value.text)
            assertTrue(awaitCondition { v.rootName == dir.name }, "saved folder should restore in background")
            assertEquals(dir.name, v.rootName)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun emptyWorkspaceFlipsHasLoaded() {
        val prefs = EditorPrefs(context)
        runOnIoAndPumpMain {
            prefs.setSession(emptyList(), null)
            prefs.clearFolderPath()
        }
        val reads = AtomicInteger(0)
        EditorPrefs.onDataReadForTest = { reads.incrementAndGet() }
        val v = createViewModel()
        assertTrue(awaitCondition { v.hasLoaded.value })
        assertEquals(1, reads.get())
        assertTrue(v.tabs.isEmpty())
    }

    @Test
    fun hasLoadedFlipsAfterActiveTabWithoutWaitingOnInactiveTabsOrFolder() {
        EditorPrefs.sealerForTest = FakeTokenSealer()
        val dir = Files.createTempDirectory("code-deferred-").toFile()
        val fileA = File(dir, "a.kt").also { it.writeText("val a = 1") }
        val fileB = File(dir, "b.kt").also { it.writeText("val b = 2") }
        val fileC = File(dir, "c.kt").also { it.writeText("val c = 3") }
        val prefs = EditorPrefs(context)
        runOnIoAndPumpMain {
            prefs.setSoftWrap(true)
            prefs.setFontSize(18)
            prefs.setFolderPath(dir.absolutePath)
            prefs.setFoldState(mapOf(fileA.absolutePath to listOf(1), fileB.absolutePath to listOf(2)))
            prefs.setSession(
                listOf(fileA.absolutePath, fileB.absolutePath, fileC.absolutePath),
                fileB.absolutePath,
            )
        }
        val inactiveGate = CompletableDeferred<Unit>()
        val folderGate = CompletableDeferred<Unit>()
        val reads = AtomicInteger(0)
        EditorPrefs.onDataReadForTest = { reads.incrementAndGet() }
        beforeRestoreTabReadForTest = { file ->
            if (file.name != "b.kt") inactiveGate.await()
        }
        beforeRestoreFolderLoadForTest = { folderGate.await() }
        try {
            val v = createViewModel()
            assertTrue(
                awaitCondition { v.hasLoaded.value },
                "hasLoaded must flip true once active tab loads even while inactive tabs and folder scan are blocked",
            )
            assertEquals(1, reads.get(), "startup must read DataStore once")
            assertTrue(v.softWrap)
            assertEquals(18, v.fontSize)
            assertEquals(listOf("b.kt"), v.tabs.map { it.name })
            assertEquals(0, v.currentIndex)
            assertEquals("b.kt", v.currentTab?.name)
            assertEquals(setOf(2), v.currentTab?.foldedHeaders)
            assertNull(v.rootName, "folder scan should still be gated")

            inactiveGate.complete(Unit)
            folderGate.complete(Unit)
            assertTrue(
                awaitCondition { v.tabs.size == 3 && v.rootName == dir.name },
                "background tabs=${v.tabs.map { it.name }}, rootName=${v.rootName}",
            )
            assertEquals(listOf("a.kt", "b.kt", "c.kt"), v.tabs.map { it.name })
            assertEquals(1, v.currentIndex)
            assertEquals("b.kt", v.currentTab?.name)
            assertEquals(setOf(1), v.tabs[0].foldedHeaders)
            assertEquals(1, reads.get(), "deferred restore must not re-read DataStore")
        } finally {
            inactiveGate.complete(Unit)
            folderGate.complete(Unit)
            dir.deleteRecursively()
        }
    }

    @Test
    fun backgroundTabsDoNotClobberUserOpenedTabOrCurrentIndex() {
        val dir = Files.createTempDirectory("code-user-tab-").toFile()
        val fileA = File(dir, "a.kt").also { it.writeText("val a = 1") }
        val fileB = File(dir, "b.kt").also { it.writeText("val b = 2") }
        val fileC = File(dir, "c.kt").also { it.writeText("val c = 3") }
        val userFile = File(dir, "user.kt").also { it.writeText("val user = 4") }
        val prefs = EditorPrefs(context)
        runOnIoAndPumpMain {
            prefs.setFolderPath(dir.absolutePath)
            prefs.setSession(
                listOf(fileA.absolutePath, fileB.absolutePath, fileC.absolutePath),
                fileB.absolutePath,
            )
        }
        val inactiveGate = CompletableDeferred<Unit>()
        val folderGate = CompletableDeferred<Unit>()
        beforeRestoreTabReadForTest = { file ->
            if (file.name != "b.kt") inactiveGate.await()
        }
        beforeRestoreFolderLoadForTest = { folderGate.await() }
        try {
            val v = createViewModel()
            assertTrue(awaitCondition { v.hasLoaded.value })
            assertEquals(listOf("b.kt"), v.tabs.map { it.name })

            v.openFile(userFile)
            assertTrue(awaitCondition { v.currentTab?.name == "user.kt" })
            assertEquals(listOf("b.kt", "user.kt"), v.tabs.map { it.name })
            assertEquals(1, v.currentIndex)

            inactiveGate.complete(Unit)
            folderGate.complete(Unit)
            assertTrue(
                awaitCondition { v.tabs.size == 4 && v.rootName == dir.name },
                "tabs=${v.tabs.map { it.name }}, rootName=${v.rootName}",
            )
            assertEquals(listOf("a.kt", "b.kt", "c.kt", "user.kt"), v.tabs.map { it.name })
            assertEquals(3, v.currentIndex)
            assertEquals("user.kt", v.currentTab?.name)
        } finally {
            inactiveGate.complete(Unit)
            folderGate.complete(Unit)
            dir.deleteRecursively()
        }
    }

    @Test
    fun missingSessionCurrentFallsBackToFirstValidActiveTab() {
        val dir = Files.createTempDirectory("code-fallback-").toFile()
        val missing = File(dir, "missing.kt")
        val first = File(dir, "first.kt").also { it.writeText("val first = 1") }
        val second = File(dir, "second.kt").also { it.writeText("val second = 2") }
        val prefs = EditorPrefs(context)
        runOnIoAndPumpMain {
            prefs.setFolderPath(dir.absolutePath)
            prefs.setSession(
                listOf(missing.absolutePath, first.absolutePath, second.absolutePath),
                missing.absolutePath,
            )
        }
        val inactiveGate = CompletableDeferred<Unit>()
        val folderGate = CompletableDeferred<Unit>()
        beforeRestoreTabReadForTest = { file ->
            if (file.name == "second.kt") inactiveGate.await()
        }
        beforeRestoreFolderLoadForTest = { folderGate.await() }
        try {
            val v = createViewModel()
            assertTrue(awaitCondition { v.hasLoaded.value })
            assertEquals(listOf("first.kt"), v.tabs.map { it.name })
            assertEquals(0, v.currentIndex)
            assertNull(v.rootName)

            inactiveGate.complete(Unit)
            folderGate.complete(Unit)
            assertTrue(awaitCondition { v.tabs.size == 2 && v.rootName == dir.name })
            assertEquals(listOf("first.kt", "second.kt"), v.tabs.map { it.name })
            assertEquals(0, v.currentIndex)
        } finally {
            inactiveGate.complete(Unit)
            folderGate.complete(Unit)
            dir.deleteRecursively()
        }
    }

    @Test
    fun emptySessionFlipsHasLoadedWithoutWaitingOnFolder() {
        val dir = Files.createTempDirectory("code-empty-session-").toFile()
        File(dir, "item.kt").writeText("val item = 1")
        val prefs = EditorPrefs(context)
        runOnIoAndPumpMain {
            prefs.setFolderPath(dir.absolutePath)
            prefs.setSession(emptyList(), null)
        }
        val folderGate = CompletableDeferred<Unit>()
        val reads = AtomicInteger(0)
        EditorPrefs.onDataReadForTest = { reads.incrementAndGet() }
        beforeRestoreFolderLoadForTest = { folderGate.await() }
        try {
            val v = createViewModel()
            assertTrue(awaitCondition { v.hasLoaded.value })
            assertEquals(1, reads.get())
            assertTrue(v.tabs.isEmpty())
            assertNull(v.rootName)

            folderGate.complete(Unit)
            assertTrue(awaitCondition { v.rootName == dir.name && v.nodes.isNotEmpty() })
            assertEquals(dir.name, v.rootName)
        } finally {
            folderGate.complete(Unit)
            dir.deleteRecursively()
        }
    }
}
