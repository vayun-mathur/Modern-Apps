package com.vayunmathur.news.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.news.domain.CuratedFeed
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Prefs: Local location persistence and retired-state cleanup. */
@RunWith(RobolectricTestRunner::class)
class NewsPrefsTest {
    @Test fun legacyCleanupDropsRetiredStateWithoutCrashing() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Application>()
            val prefs = NewsPrefs(context)
            // Retired per-source state is dropped without crashing. There is
            // no feed-order preference: NewsPrefs exposes no sort state.
            prefs.clearLegacySourcePrefs()
            prefs.setLocalLocation("Chicago, Illinois, United States")
            assertEquals("Chicago, Illinois, United States", prefs.localLocation.first())
        }

    @Test fun serverFeedStampPersistsAndClears() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Application>()
            val prefs = NewsPrefs(context)
            prefs.setServerFeedStamp(null)
            assertNull(prefs.serverFeedStamp.first())
            prefs.setServerFeedStamp("  2026-11-23T12:00:00Z  ")
            assertEquals("2026-11-23T12:00:00Z", prefs.serverFeedStamp.first())
            prefs.setServerFeedStamp(null)
            assertNull(prefs.serverFeedStamp.first())
        }

    @Test fun serverFeedCacheMetaPersistsValidatorsAndClears() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Application>()
            val prefs = NewsPrefs(context)
            prefs.setServerFeedCacheMeta(ServerFeedCacheMeta())
            assertEquals(ServerFeedCacheMeta(), prefs.serverFeedCacheMeta.first())

            prefs.setServerFeedCacheMeta(
                ServerFeedCacheMeta(
                    stamp = " 1700000200 ",
                    etag = " \"abc123\" ",
                    lastModified = " Mon, 23 Nov 2026 12:00:00 GMT ",
                ),
            )
            assertEquals("1700000200", prefs.serverFeedStamp.first())
            assertEquals("\"abc123\"", prefs.serverFeedEtag.first())
            assertEquals("Mon, 23 Nov 2026 12:00:00 GMT", prefs.serverFeedLastModified.first())
            assertEquals(
                ServerFeedCacheMeta(
                    stamp = "1700000200",
                    etag = "\"abc123\"",
                    lastModified = "Mon, 23 Nov 2026 12:00:00 GMT",
                ),
                prefs.serverFeedCacheMeta.first(),
            )

            // Clearing via setServerFeedStamp(null) also clears ETag and Last-Modified.
            prefs.setServerFeedStamp(null)
            assertEquals(ServerFeedCacheMeta(), prefs.serverFeedCacheMeta.first())
        }

    @Test fun noFeedSortPreferenceExists() {
        // The feed has one ordering only, so the prefs owner must not
        // expose any sort state (member, accessor, or backing key).
        val members =
            NewsPrefs::class.java.declaredMethods.map { it.name } +
                NewsPrefs::class.java.declaredFields.map { it.name } +
                NewsPrefs.Companion::class.java.declaredFields.map { it.name }
        assertTrue(members.none { it.contains("sort", ignoreCase = true) }, members.toString())
    }

    @Test fun localLocationDefaultsUnsetAndPersistsAndClears() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Application>()
            val prefs = NewsPrefs(context)
            prefs.setLocalLocation(null)
            assertNull(prefs.localLocation.first())
            prefs.setLocalLocation("  Chicago, Illinois, United States  ")
            assertEquals("Chicago, Illinois, United States", prefs.localLocation.first())
            // Free-typed place names persist verbatim (trimmed).
            prefs.setLocalLocation("Manchester")
            assertEquals("Manchester", prefs.localLocation.first())
            prefs.setLocalLocation("   ")
            assertNull(prefs.localLocation.first())
            prefs.setLocalLocation("California, United States")
            assertEquals("California, United States", prefs.localLocation.first())
            prefs.setLocalLocation(null)
            assertNull(prefs.localLocation.first())
        }

    @Test fun readerTextSpClampsToDocumentedBounds() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Application>()
            val prefs = NewsPrefs(context)
            prefs.setReaderTextSp(4)
            assertEquals(NewsPrefs.MIN_TEXT_SP, prefs.readerTextSp.first())
            prefs.setReaderTextSp(99)
            assertEquals(NewsPrefs.MAX_TEXT_SP, prefs.readerTextSp.first())
            prefs.setReaderTextSp(NewsPrefs.DEFAULT_TEXT_SP)
            assertEquals(NewsPrefs.DEFAULT_TEXT_SP, prefs.readerTextSp.first())
        }

    @Test fun curatedFeedsPersistUpsertEditAndDelete() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Application>()
            val prefs = NewsPrefs(context)
            prefs.setCuratedFeeds(emptyList())
            assertEquals(emptyList(), prefs.curatedFeeds.first())

            val first = CuratedFeed(id = "cf-1", name = "  Tech Watch ", query = " topic=tech ", createdAt = 1000L)
            prefs.upsertCuratedFeed(first)
            assertEquals(
                listOf(CuratedFeed(id = "cf-1", name = "Tech Watch", query = "topic=tech", createdAt = 1000L)),
                prefs.curatedFeeds.first(),
            )

            // Updating same id replaces in place rather than duplicating.
            val edited =
                CuratedFeed(
                    id = "cf-1",
                    name = "AI & Tech",
                    query = "topic=tech OR contains=ai",
                    createdAt = 1000L,
                )
            prefs.upsertCuratedFeed(edited)
            assertEquals(listOf(edited), prefs.curatedFeeds.first())

            val second = CuratedFeed(id = "cf-2", name = "BBC World", query = "source=bbc", createdAt = 2000L)
            prefs.upsertCuratedFeed(second)
            assertEquals(listOf(edited, second), prefs.curatedFeeds.first())

            prefs.deleteCuratedFeed("cf-1")
            assertEquals(listOf(second), prefs.curatedFeeds.first())

            prefs.deleteCuratedFeed("cf-2")
            assertEquals(emptyList(), prefs.curatedFeeds.first())
        }
}
