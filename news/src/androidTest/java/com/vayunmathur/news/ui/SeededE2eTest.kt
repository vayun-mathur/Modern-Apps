package com.vayunmathur.news.ui

import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.news.data.NewsPrefs
import com.vayunmathur.news.data.NewsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/**
 * Deterministic seeded e2e: no live feed, no conditional passes.
 *
 * Seeding uses the in-process device-test style (cf. weather's
 * DeviceRepositoryTest): a [NewsRepository] whose server-feed seam
 * returns one fixed JSON document and whose article fetch returns one
 * fixed HTML page. `refresh` merges the seeded article into the real
 * Room cache and `articleBody` extracts + caches its body, so the UI
 * journey below runs entirely against seeded Room rows:
 * feed shows the seeded headline -> tap opens the story -> tap opens
 * the reader, which renders the seeded body text from the cache.
 *
 * The empty-state test runs first (name order) and asserts the explicit
 * search-empty state for a query that cannot match, which is
 * deterministic whether or not the seeded row is already cached.
 *
 * UiDevice polling, not compose-test (see CoreJourneyTest for why).
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class SeededE2eTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    @Test
    fun a_emptyFeed_searchWithNoMatch_showsExplicitEmptyState() {
        grantAll()
        launch()
        // The feed (seeded or not) is up once its search field exists.
        val field = device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("feed search field never appeared", field)
        field!!.click()
        field.setText(NO_MATCH_QUERY)
        assertNotNull(
            "explicit empty state never appeared for a no-match search",
            device.wait(Until.findObject(By.text(SEARCH_EMPTY_TEXT)), CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "seeded headline leaked into a no-match search",
            device.findObject(By.text(SEEDED_HEADLINE)) == null,
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun b_seededFeed_tapStory_readerShowsSeededBody() {
        seedFeedAndBody()
        grantAll()
        launch()

        val headline = device.wait(Until.findObject(By.text(SEEDED_HEADLINE)), CONTENT_TIMEOUT_MS)
        assertNotNull("seeded headline never appeared in the feed", headline)
        clickCenter(headline!!)

        // Story screen: the seeded story's source count / summary labels.
        val storyMarker = waitAnyText("1 source", "Summary", "How it developed")
        assertNotNull("story screen never opened for the seeded story", storyMarker)

        // The story header and clickable article row both display SEEDED_HEADLINE; tap the clickable row.
        clickStoryArticleRow(SEEDED_HEADLINE)

        assertNotNull(
            "reader never showed the seeded body text",
            device.wait(Until.findObject(By.textContains(SEEDED_BODY_MARKER)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    // ------------------------------------------------------------------
    // Seeding
    // ------------------------------------------------------------------

    private fun seedFeedAndBody() {
        val prefs = NewsPrefs(targetContext)
        val repo =
            NewsRepository(
                targetContext,
                fetch = { SEEDED_ARTICLE_HTML },
                serverFeedFetch = { SEEDED_FEED_JSON },
                prefs = prefs,
            )
        runBlocking {
            NewsRepository.get(targetContext).clearCache()
            prefs.setLocalLocation(null)
            repo.refresh()
            repo.articleBody(SEEDED_URL)
            val merged =
                kotlinx.coroutines.withTimeoutOrNull(SEED_TIMEOUT_MS) {
                    repo.articles.first { articles ->
                        articles.any { it.url == SEEDED_URL && it.title == SEEDED_HEADLINE }
                    }
                }
            assertTrue("seeded article was not merged into Room", merged != null)
        }
    }

    // ------------------------------------------------------------------
    // Device helpers (copied grant/launch style from CoreJourneyTest)
    // ------------------------------------------------------------------

    private fun grantAll() {
        val uiAutomation = instrumentation.uiAutomation
        val pm = targetContext.packageManager
        val info =
            try {
                pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $packageName not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (ignored: Exception) {
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: Exception) {
            }
        }
    }

    private fun launch() {
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        org.junit.Assert.assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
    }

    private fun clickCenter(obj: UiObject2) {
        val b = obj.visibleBounds
        device.click(b.centerX(), b.centerY())
        Thread.sleep(SETTLE_MS)
    }

    private fun clickStoryArticleRow(headline: String) {
        val deadline = System.currentTimeMillis() + CONTENT_TIMEOUT_MS
        var target: UiObject2? = null
        while (System.currentTimeMillis() < deadline && target == null) {
            clearA11yCache()
            val matches = device.findObjects(By.text(headline)).orEmpty()
            target =
                matches.firstOrNull { hasClickableAncestor(it) }
                    ?: matches.takeIf { it.size >= 2 }?.maxByOrNull { it.visibleBounds.top }
            if (target == null) Thread.sleep(POLL_MS)
        }
        assertNotNull("seeded article row missing on the story screen", target)
        clickCenter(target!!)
    }

    private fun hasClickableAncestor(node: UiObject2): Boolean {
        var cur: UiObject2? = node
        repeat(4) {
            val current = cur ?: return false
            if (current.isClickable) return true
            cur = current.parent
        }
        return false
    }

    private fun clearA11yCache() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.clearCache()
        }
    }

    private fun waitAnyText(vararg texts: String): UiObject2? {
        val deadline = System.currentTimeMillis() + CONTENT_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            clearA11yCache()
            for (text in texts) device.findObject(By.text(text))?.let { return it }
            Thread.sleep(POLL_MS)
        }
        return null
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 60_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val SETTLE_MS = 600L
        private const val POLL_MS = 250L
        private const val SEED_TIMEOUT_MS = 15_000L

        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        private const val EDIT_TEXT_CLASS = "android.widget.EditText"
        private const val SEARCH_EMPTY_TEXT = "No matching articles."
        private const val NO_MATCH_QUERY = "ZqxjkvNoMatchSeeded"

        private const val SEEDED_HEADLINE = "Seeded E2E Headline Alpha"
        private const val SEEDED_URL = "https://e2e.example/alpha"
        private const val SEEDED_BODY_MARKER = "Seeded body paragraph alpha"

        // An unresolved source id is kept verbatim and its articles have
        // no catalog language, so the device-language filter always shows
        // the story (unknown language always shows) on any emulator.
        private const val SEEDED_FEED_JSON =
            """{"generated_at":"2026-12-25T12:00:00Z","articles":[""" +
                """{"title":"Seeded E2E Headline Alpha","url":"https://e2e.example/alpha",""" +
                """"source":"e2e-seed","published_at":"2026-12-25T10:00:00Z",""" +
                """"story_id":"e2e-story-1","story_one_liner":"Seeded summary line"}]}"""

        private const val SEEDED_ARTICLE_HTML =
            "<html><head><title>Seeded E2E Headline Alpha</title></head><body><article>" +
                "<p>Seeded body paragraph alpha carries the deterministic reader content " +
                "for this journey, written so extraction keeps it as body prose.</p>" +
                "<p>A second seeded paragraph keeps the extracted body comfortably " +
                "above the minimum usable length for the reader.</p>" +
                "</article></body></html>"

        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
