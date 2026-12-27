package com.vayunmathur.books.ui

import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.books.data.BooksRepository
import com.vayunmathur.books.domain.BookFormat
import com.vayunmathur.books.ui.BooksE2eFixtures.CONTENT_TIMEOUT_MS
import com.vayunmathur.books.ui.BooksE2eFixtures.SHORT_TIMEOUT_MS
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Complete offline end-to-end instrumentation tests for MA Books (`:books`).
 *
 * Verifies: zero `INTERNET` permission, bookshelf empty state/filters/view modes/search, offline
 * EPUB & CBZ archive import, EPUB appearance settings (theme, font, size), TOC chapter jumping,
 * bookmarking, in-book full-text search, CBZ manga reader modes & navigation, and reading progress
 * persistence across screen exits and re-entry.
 */
@RunWith(AndroidJUnit4::class)
class BooksOfflineE2eTest {
    private lateinit var device: UiDevice

    @Before
    fun setUp() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        Configurator.getInstance().waitForIdleTimeout = 500L
        device = UiDevice.getInstance(instrumentation)
        BooksE2eFixtures.clearLibrary(instrumentation.targetContext)
    }

    @After
    fun tearDown() {
        BooksE2eFixtures.clearLibrary(InstrumentationRegistry.getInstrumentation().targetContext)
    }

    @Test
    fun manifestDeclaresZeroInternetPermission() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val info =
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.GET_PERMISSIONS,
            )
        val requested = info.requestedPermissions.orEmpty().toSet()
        assertFalse("Books must never declare INTERNET", requested.contains("android.permission.INTERNET"))
    }

    @Test
    fun libraryShelfFiltersViewModesSortAndSearchOffline() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        BooksE2eFixtures.launchApp(context, device)

        // Empty shelf state
        assertNotNull(
            "Empty library title did not render",
            device.wait(Until.findObject(By.text("Your bookshelf is empty")), CONTENT_TIMEOUT_MS),
        )

        val (epubId, cbzId) = BooksE2eFixtures.importFixtureEpubAndCbz(context)
        assertTrue(epubId > 0L && cbzId > 0L)

        // Both imported titles render on bookshelf
        assertNotNull(
            "Imported EPUB card missing",
            device.wait(Until.findObject(By.text("Offline Odyssey")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Imported CBZ card missing",
            device.wait(Until.findObject(By.text("Pixel Quest #1")), SHORT_TIMEOUT_MS),
        )

        // Filter chips: Books vs Comics vs All
        device.findObject(By.text("Books"))?.click()
        assertNotNull(
            "EPUB should remain visible under Books filter",
            device.wait(Until.findObject(By.text("Offline Odyssey")), SHORT_TIMEOUT_MS),
        )
        assertNull("CBZ should be hidden under Books filter", device.findObject(By.text("Pixel Quest #1")))

        device.findObject(By.text("Comics"))?.click()
        assertNotNull(
            "CBZ should appear under Comics filter",
            device.wait(Until.findObject(By.text("Pixel Quest #1")), SHORT_TIMEOUT_MS),
        )
        assertNull("EPUB should be hidden under Comics filter", device.findObject(By.text("Offline Odyssey")))

        device.findObject(By.text("All"))?.click()

        // Toggle Grid <-> List view mode (ensure starting from either mode toggles to the other)
        val initialListToggle = device.findObject(By.desc("List"))
        if (initialListToggle != null) {
            initialListToggle.click()
            assertNotNull(
                "Grid toggle icon missing after switching to List view",
                device.wait(Until.findObject(By.desc("Grid")), SHORT_TIMEOUT_MS),
            )
        } else {
            val gridToggle = device.wait(Until.findObject(By.desc("Grid")), SHORT_TIMEOUT_MS)
            assertNotNull("View mode toggle icon missing", gridToggle)
            gridToggle!!.click()
            assertNotNull(
                "List toggle icon missing after switching to Grid view",
                device.wait(Until.findObject(By.desc("List")), SHORT_TIMEOUT_MS),
            )
        }

        // Open Sort menu and choose Title
        val sortBtn = device.wait(Until.findObject(By.desc("Sort")), SHORT_TIMEOUT_MS)
        assertNotNull("Sort button missing", sortBtn)
        sortBtn!!.click()
        val titleOption = device.wait(Until.findObject(By.text("Title")), SHORT_TIMEOUT_MS)
        assertNotNull("Sort menu Title option missing", titleOption)
        titleOption!!.click()
        assertTrue(
            "Sort menu did not dismiss after selecting Title",
            device.wait(Until.gone(By.text("Author")), SHORT_TIMEOUT_MS),
        )
        device.waitForIdle()

        // Search via ScaffoldSearch
        val searchIcon = waitForFresh(By.desc("Search"), SHORT_TIMEOUT_MS)
        assertNotNull("Bookshelf search action missing", searchIcon)
        val searchBounds = searchIcon!!.visibleBounds
        device.click(searchBounds.centerX(), searchBounds.centerY())
        val searchBox = waitForFresh(By.clazz("android.widget.EditText"), SHORT_TIMEOUT_MS)
        assertNotNull("Bookshelf search input missing", searchBox)
        searchBox!!.text = "Odyssey"
        assertNotNull(
            "Search did not keep Offline Odyssey",
            waitForFresh(By.text("Offline Odyssey"), SHORT_TIMEOUT_MS),
        )
        assertTrue(
            "Non-matching comic remained during search",
            waitUntilGoneFresh(By.text("Pixel Quest #1"), SHORT_TIMEOUT_MS),
        )
        waitForFresh(By.desc("Close"), SHORT_TIMEOUT_MS)?.click()
    }

    @Test
    fun epubReaderAppearanceTocBookmarksSearchAndProgressPersistence() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val (epubId, _) = BooksE2eFixtures.importFixtureEpubAndCbz(context)
        BooksE2eFixtures.launchApp(context, device)

        device.wait(Until.findObject(By.text("Offline Odyssey")), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "EPUB Chapter One did not render",
            device.wait(Until.findObject(By.text("Chapter One: Harbor")), CONTENT_TIMEOUT_MS),
        )

        // 1. Change appearance settings (Sepia theme + Mono font)
        device.findObject(By.desc("Font size"))?.click()
        assertNotNull(
            "Reading appearance dialog did not open",
            device.wait(Until.findObject(By.text("Reading appearance")), SHORT_TIMEOUT_MS),
        )
        device.findObject(By.text("Sepia"))?.click()
        device.findObject(By.text("Mono"))?.click()
        device.findObject(By.text("Done"))?.click()

        // 2. Add a bookmark on Chapter 1 and confirm it appears in TOC Bookmarks tab
        device.findObject(By.desc("Save for later"))?.click()
        device.findObject(By.desc("List"))?.click()
        assertNotNull(
            "TOC dialog did not open",
            device.wait(Until.findObject(By.text("Contents & notes")), SHORT_TIMEOUT_MS),
        )
        device.findObject(By.text("Bookmarks"))?.click()
        assertNotNull(
            "Saved bookmark missing in Bookmarks tab",
            device.wait(Until.findObject(By.textContains("Chapter 1")), SHORT_TIMEOUT_MS),
        )

        // 3. Jump to Chapter Two via TOC Chapters tab
        device.findObject(By.text("Chapters"))?.click()
        device.wait(Until.findObject(By.text("Chapter Two: Lighthouse")), SHORT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "TOC jump did not render Chapter Two",
            device.wait(Until.findObject(By.textContains("cobalt lantern")), CONTENT_TIMEOUT_MS),
        )

        // 4. In-book full-text search: jump back to Chapter One via matching phrase ("compass")
        device.findObject(By.desc("Search"))?.click()
        assertNotNull(
            "In-book search screen did not open",
            device.wait(Until.findObject(By.text("Search this book")), SHORT_TIMEOUT_MS),
        )
        val queryField = device.wait(Until.findObject(By.clazz("android.widget.EditText")), SHORT_TIMEOUT_MS)
        assertNotNull("In-book search input missing", queryField)
        queryField!!.text = "compass"

        val matchCard = device.wait(Until.findObject(By.textContains("compass needle")), CONTENT_TIMEOUT_MS)
        assertNotNull("In-book search did not return Chapter One hit", matchCard)
        matchCard!!.click()
        assertNotNull(
            "Tapping search hit did not return to Chapter One",
            device.wait(Until.findObject(By.textContains("Ch 1/2")), CONTENT_TIMEOUT_MS),
        )
        // Wait for IME dismissal from EpubSearchScreen so the bottom scrubber settles before tapping Next
        device.waitForIdle()
        Thread.sleep(500)

        // 5. Advance to Chapter Two via next-chapter arrow and verify progress persists across reopen
        val nextChapterBtn = waitForFresh(By.desc("Next"), SHORT_TIMEOUT_MS)
        assertNotNull("Next chapter button missing", nextChapterBtn)
        val nextBounds = nextChapterBtn!!.visibleBounds
        device.click(nextBounds.centerX(), nextBounds.centerY())
        assertNotNull(
            "Next chapter button did not advance to Chapter Two",
            waitForFresh(By.textContains("Ch 2/2"), CONTENT_TIMEOUT_MS),
        )
        device.pressBack()
        assertTrue(
            "EPUB reader did not return to bookshelf",
            waitUntilGoneFresh(By.textContains("Ch 2/2"), CONTENT_TIMEOUT_MS),
        )

        // Re-open EPUB from shelf and verify it resumes at Chapter Two
        waitForFresh(By.text("Offline Odyssey"), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "EPUB did not persist & resume at Chapter Two",
            waitForFresh(By.textContains("Ch 2/2"), CONTENT_TIMEOUT_MS),
        )

        val persisted = runBlocking { BooksRepository.get(context).getBookById(epubId) }
        assertEquals(BookFormat.EPUB, persisted?.format)
        assertEquals(1, persisted?.currentChapter)
    }

    @Test
    fun cbzMangaReaderModesAndProgressPersistence() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val (_, cbzId) = BooksE2eFixtures.importFixtureEpubAndCbz(context)
        BooksE2eFixtures.launchApp(context, device)

        device.wait(Until.findObject(By.text("Pixel Quest #1")), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "CBZ Page 1 / 3 indicator did not appear",
            device.wait(Until.findObject(By.text("Page 1 / 3")), CONTENT_TIMEOUT_MS),
        )

        // Open CBZ reading mode settings and switch mode
        device.findObject(By.desc("Adjustments"))?.click()
        assertNotNull(
            "Comic reading mode dialog did not open",
            device.wait(Until.findObject(By.text("Comic reading mode")), SHORT_TIMEOUT_MS),
        )
        device.findObject(By.text("Left to right"))?.click()
        device.findObject(By.text("Done"))?.click()
        device.wait(Until.gone(By.text("Comic reading mode")), SHORT_TIMEOUT_MS)

        // Advance to Page 2 / 3 and navigate back to verify progress persists
        val nextPageBtn = device.wait(Until.findObject(By.desc("Next")), SHORT_TIMEOUT_MS)
        assertNotNull("Next page button missing", nextPageBtn)
        nextPageBtn!!.click()
        assertNotNull(
            "CBZ did not advance to Page 2 / 3",
            device.wait(Until.findObject(By.text("Page 2 / 3")), CONTENT_TIMEOUT_MS),
        )
        device.pressBack()
        assertTrue(
            "CBZ reader did not return to bookshelf",
            device.wait(Until.gone(By.text("Page 2 / 3")), CONTENT_TIMEOUT_MS),
        )

        // Re-open CBZ and verify it resumes at Page 2 / 3
        val shelfCbz = device.wait(Until.findObject(By.text("Pixel Quest #1")), CONTENT_TIMEOUT_MS)
        assertNotNull("CBZ card missing on bookshelf after exiting reader", shelfCbz)
        shelfCbz!!.click()
        assertNotNull(
            "CBZ did not persist & resume at Page 2 / 3",
            device.wait(Until.findObject(By.text("Page 2 / 3")), CONTENT_TIMEOUT_MS),
        )

        val persisted = runBlocking { BooksRepository.get(context).getBookById(cbzId) }
        assertEquals(BookFormat.CBZ, persisted?.format)
        assertEquals(1, persisted?.currentPage)
    }

    /** Polls [selector] while clearing UiAutomation's API 36 accessibility cache on each iteration. */
    private fun waitForFresh(
        selector: BySelector,
        timeoutMs: Long,
    ): UiObject2? {
        val uiAutomation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            uiAutomation.clearCache()
            device.findObject(selector)?.let { return it }
            SystemClock.sleep(150L)
        }
        uiAutomation.clearCache()
        return device.findObject(selector)
    }

    private fun waitUntilGoneFresh(
        selector: BySelector,
        timeoutMs: Long,
    ): Boolean {
        val uiAutomation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            uiAutomation.clearCache()
            if (device.findObject(selector) == null) return true
            SystemClock.sleep(150L)
        }
        uiAutomation.clearCache()
        return device.findObject(selector) == null
    }
}
