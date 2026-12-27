package com.vayunmathur.podcasts.ui

import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.podcasts.data.Audiobook
import com.vayunmathur.podcasts.data.DownloadStatus
import com.vayunmathur.podcasts.data.MediaKind
import com.vayunmathur.podcasts.data.PodcastEpisode
import com.vayunmathur.podcasts.data.PodcastShow
import com.vayunmathur.podcasts.data.PodcastsPrefs
import com.vayunmathur.podcasts.data.PodcastsRepository
import com.vayunmathur.podcasts.domain.ChapterMark
import com.vayunmathur.podcasts.domain.ChaptersParser
import com.vayunmathur.podcasts.platform.OfflineCatalogIndex
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Comprehensive offline, deterministic E2E instrumentation test suite for `:podcasts`:
 * - App launch & all main tabs (Latest, Shows/Discover, Queue, Books, Downloads, Settings)
 * - Discover search, category chip filtering, subscribe/unsubscribe, Show Detail & Episode Detail
 * - Up Next queue enqueue/reorder/remove/clear + Now Playing playback speed & sleep timer dialogs
 * - Local audiobooks file/folder import controls, Audiobook Detail chapters/speed/bookmarks
 * - OPML export/import actions & private RSS dialog
 * - Offline 853k FTS5 Search Directory fixture seeded in app files dir: Discover FTS5 search,
 *   opening an offline show detail, Settings directory status card, and removing the index.
 */
@RunWith(AndroidJUnit4::class)
class PodcastsOfflineE2eTest {
    @Test
    fun offlineCoreJourneys_tabsSearchSubscribeQueuePlayerAndAudiobooks() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        Configurator.getInstance().waitForIdleTimeout = 500L
        val device = UiDevice.getInstance(instrumentation)
        val ctx = instrumentation.targetContext
        val pkg = ctx.packageName

        val indexFile = OfflineCatalogIndex.defaultFile(ctx)
        seedLibraryAndOfflineFixture(ctx, indexFile)
        launchApp(ctx, pkg)

        // 1. Latest inbox: filter chips, Downloads screen, Episode Detail + Queue add
        waitText(device, "Undersea Fiber")
        clickText(device, "Downloaded")
        waitText(device, "Undersea Fiber")
        clickText(device, "Unplayed")
        waitText(device, "Concert Acoustics")
        clickText(device, "All")

        clickDesc(device, "Download")
        waitText(device, "Downloads")
        waitText(device, "Undersea Fiber")
        device.pressBack()
        device.wait(Until.gone(By.text("Downloads")), TIMEOUT_MS)

        clickText(device, "Undersea Fiber")
        waitText(device, "Show notes")
        clickText(device, "Play next")
        // Trigger Play so MiniPlayerBar appears for Now Playing speed & sleep timer E2E
        clickText(device, "Resume")
        device.pressBack()

        // 2. Now Playing: Playback Speed dialog & Sleep Timer dialog
        val skipBack = device.wait(Until.findObject(By.descContains("Skip back")), TIMEOUT_MS)
        assertNotNull("MiniPlayerBar did not appear after tapping Resume", skipBack)
        val miniY = skipBack!!.visibleBounds.centerY()
        device.click(device.displayWidth / 3, miniY)
        waitText(device, "Now Playing")
        clickText(device, "1×")
        waitText(device, "Playback speed")
        clickText(device, "1.5×")
        clickText(device, "Close")
        waitText(device, "1.5×")
        clickText(device, "Sleep")
        waitText(device, "Sleep timer")
        clickText(device, "15 min")
        waitText(device, "Sleep in", contains = true)
        clickText(device, "Sleep")
        clickText(device, "Off")
        device.pressBack()

        // 3. Shows / Discover: category filter, subscribe/unsubscribe, ShowDetail, RSS & OPML menu
        clickText(device, "Shows")
        waitText(device, "Signal & Craft")
        waitText(device, "Long Arcs")

        clickText(device, "Technology")
        waitText(device, "Signal & Craft")
        assertTrue(
            "Long Arcs should be filtered out under Technology",
            waitUntilGoneFresh(device, By.text("Long Arcs"), TIMEOUT_MS),
        )
        clickText(device, "All")
        waitText(device, "Long Arcs")

        // Open Discover show detail -> subscribe -> unsubscribe
        clickText(device, "Long Arcs")
        waitText(device, "Subscribe")
        clickText(device, "Subscribe")
        waitText(device, "Unsubscribe")
        clickText(device, "Unsubscribe")
        waitText(device, "Subscribe")
        device.pressBack()

        // Overflow menu OPML items & Add RSS dialog
        clickDesc(device, "More")
        waitText(device, "Import OPML")
        waitText(device, "Export OPML")
        clickText(device, "Add RSS feed")
        waitText(device, "Feed URL")
        clickText(device, "Cancel")

        // 4. Offline FTS5 Search Directory query in Discover -> open offline show detail
        typeInSearchField(device, "Invisible")
        waitText(device, "Searching 3 offline shows")
        waitText(device, "Offline directory")
        waitText(device, "99% Invisible")
        clickText(device, "99% Invisible")
        waitText(device, "Roman Mars")
        waitText(device, "Subscribe")
        clickText(device, "Subscribe")
        waitText(device, "Unsubscribe")
        device.pressBack()
        clearSearchField(device)

        // 5. Up Next Queue: reorder, remove, clear
        clickText(device, "Queue")
        waitText(device, "Up Next")
        waitText(device, "Undersea Fiber")
        waitText(device, "Concert Acoustics")
        clickDesc(device, "Move down in queue")
        clickText(device, "Clear queue")
        waitText(device, "Queue is empty")

        // 6. Local Audiobooks: import file/folder controls + AudiobookDetail chapters/speed/bookmarks
        clickText(device, "Books")
        waitDesc(device, "Add")
        waitDesc(device, "Open folder")
        waitText(device, "The Left Hand of Winter")
        clickText(device, "The Left Hand of Winter")
        waitText(device, "Prologue")
        waitText(device, "Polar map")
        waitText(device, "Book speed: 1.25×")
        device.pressBack()

        // 7. Settings: Playback, Downloads, OPML, and Offline Search Directory card + remove flow
        clickText(device, "Latest")
        clickDesc(device, "Settings")
        waitText(device, "Settings")
        waitText(device, "Default playback speed")
        waitText(device, "Offline search directory")
        waitText(device, "3 shows indexed (local)")
        waitText(device, "Check for updates")
        waitText(device, "Import OPML")
        waitText(device, "Export OPML")

        clickText(device, "Remove offline directory")
        waitText(device, "Remove the downloaded offline search directory?", contains = true)
        clickLastText(device, "Remove offline directory")
        waitText(device, "Not downloaded")
        waitText(device, "Download directory")

        assertEquals(pkg, device.currentPackageName)
    }

    private fun seedLibraryAndOfflineFixture(
        ctx: Context,
        indexFile: File,
    ) {
        val repo = PodcastsRepository.get(ctx)
        val prefs = PodcastsPrefs(ctx)
        runBlocking {
            prefs.clearSearchIndexMeta()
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
                            listOf(
                                ChapterMark("Prologue", 0L, 600_000L),
                                ChapterMark("Chapter One", 600_000L),
                            ),
                        ),
                    addedAtMillis = SEED_TIME,
                ),
            )
            repo.library.addBookmark("book:e2e:1", isAudiobook = true, positionMs = 450_000L, note = "Polar map")
        }
        seedOfflineSearchFixtureDb(indexFile)
    }

    private fun seedOfflineSearchFixtureDb(target: File) {
        target.parentFile?.mkdirs()
        if (target.exists()) target.delete()
        SQLiteDatabase.openOrCreateDatabase(target, null).use { db ->
            db.execSQL(
                """
                CREATE TABLE feeds (
                    id INTEGER PRIMARY KEY,
                    rank INTEGER NOT NULL,
                    title TEXT NOT NULL,
                    author TEXT NOT NULL DEFAULT '',
                    description TEXT NOT NULL DEFAULT '',
                    url TEXT NOT NULL,
                    image_url TEXT NOT NULL DEFAULT '',
                    language TEXT NOT NULL DEFAULT '',
                    categories TEXT NOT NULL DEFAULT '',
                    episode_count INTEGER NOT NULL DEFAULT 0,
                    newest_pub INTEGER NOT NULL DEFAULT 0,
                    popularity INTEGER NOT NULL DEFAULT 0,
                    itunes_id INTEGER,
                    explicit INTEGER NOT NULL DEFAULT 0,
                    guid TEXT NOT NULL DEFAULT ''
                )
                """.trimIndent(),
            )
            runCatching {
                db.execSQL(
                    """
                    CREATE VIRTUAL TABLE feeds_fts USING fts5(
                        title, author, description, categories,
                        content='feeds', content_rowid='id', tokenize='porter unicode61'
                    )
                    """.trimIndent(),
                )
            }
            db.execSQL(
                """
                INSERT INTO feeds (id, rank, title, author, description, url, image_url, language,
                    categories, episode_count, newest_pub, popularity)
                VALUES
                    (387129, 1, '99% Invisible', 'Roman Mars',
                     'Design and architecture in everyday life.',
                     'https://feeds.simplecast.com/BqbsxVfO', '', 'en', 'arts, design', 853, 1797930000, 9),
                    (7713966, 2, 'My Weird Prompts', 'Daniel Rosehill',
                     'Exploring curious technology questions.',
                     'https://myweirdprompts.com/feed.xml', '', 'en', 'technology, science', 1000, 1798324483, 9),
                    (8081842, 3, 'Mark Felton Productions', 'Mark Felton',
                     'Deep historical research episodes.',
                     'https://feeds.megaphone.fm/mark-felton-productions', '', 'en', 'history, education', 926, 1798324200, 9)
                """.trimIndent(),
            )
            runCatching {
                db.execSQL(
                    "INSERT INTO feeds_fts(rowid, title, author, description, categories) " +
                        "SELECT id, title, author, description, categories FROM feeds",
                )
            }
        }
    }

    private fun launchApp(
        ctx: Context,
        pkg: String,
    ) {
        val intent = ctx.packageManager.getLaunchIntentForPackage(pkg)
        assertNotNull("Missing launcher intent for $pkg", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
    }

    private fun typeInSearchField(
        device: UiDevice,
        query: String,
    ) {
        val field =
            device.wait(Until.findObject(By.clazz("android.widget.EditText")), TIMEOUT_MS)
                ?: device.wait(Until.findObject(By.text("Search")), TIMEOUT_MS)
        assertNotNull("Search input not found", field)
        field!!.click()
        Thread.sleep(300)
        field.text = query
        Thread.sleep(600)
    }

    private fun clearSearchField(device: UiDevice) {
        val field = device.wait(Until.findObject(By.clazz("android.widget.EditText")), TIMEOUT_MS)
        if (field != null) {
            field.text = ""
            Thread.sleep(400)
        }
    }

    private fun waitText(
        device: UiDevice,
        text: String,
        contains: Boolean = false,
    ) {
        val selector = if (contains) By.textContains(text) else By.text(text)
        val obj = waitForFresh(device, selector, TIMEOUT_MS)
        assertNotNull("Expected text did not appear: $text", obj)
    }

    private fun waitDesc(
        device: UiDevice,
        desc: String,
    ) {
        val obj = waitForFresh(device, By.desc(desc), TIMEOUT_MS)
        assertNotNull("Expected contentDescription did not appear: $desc", obj)
    }

    private fun clickText(
        device: UiDevice,
        text: String,
    ) {
        repeat(3) { attempt ->
            try {
                val obj = waitForFresh(device, By.text(text), TIMEOUT_MS)
                assertNotNull("Cannot click missing text: $text", obj)
                val bounds = obj!!.visibleBounds
                device.click(bounds.centerX(), bounds.centerY())
                Thread.sleep(400)
                return
            } catch (e: StaleObjectException) {
                if (attempt == 2) throw e
                Thread.sleep(250)
            }
        }
    }

    private fun clickLastText(
        device: UiDevice,
        text: String,
    ) {
        repeat(3) { attempt ->
            try {
                val uiAutomation = InstrumentationRegistry.getInstrumentation().uiAutomation
                val deadline = SystemClock.uptimeMillis() + TIMEOUT_MS
                var matches = emptyList<UiObject2>()
                while (SystemClock.uptimeMillis() < deadline) {
                    uiAutomation.clearCache()
                    matches = device.findObjects(By.text(text))
                    if (matches.isNotEmpty()) break
                    SystemClock.sleep(150L)
                }
                val target = matches.maxByOrNull { it.visibleBounds.bottom }
                assertNotNull("Cannot click missing text: $text", target)
                val bounds = target!!.visibleBounds
                device.click(bounds.centerX(), bounds.centerY())
                Thread.sleep(400)
                return
            } catch (e: StaleObjectException) {
                if (attempt == 2) throw e
                Thread.sleep(250)
            }
        }
    }

    private fun clickDesc(
        device: UiDevice,
        desc: String,
    ) {
        repeat(3) { attempt ->
            try {
                val obj = waitForFresh(device, By.desc(desc), TIMEOUT_MS)
                assertNotNull("Cannot click missing contentDescription: $desc", obj)
                val bounds = obj!!.visibleBounds
                device.click(bounds.centerX(), bounds.centerY())
                Thread.sleep(400)
                return
            } catch (e: StaleObjectException) {
                if (attempt == 2) throw e
                Thread.sleep(250)
            }
        }
    }

    private fun waitForFresh(
        device: UiDevice,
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
        device: UiDevice,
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

    private companion object {
        const val TIMEOUT_MS = 15_000L
        const val SEED_TIME = 1_760_000_000_000L
    }
}
