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
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/**
 * Feature-gap e2e for News, seeded like [SeededE2eTest]: the
 * server-feed seam returns one fixed JSON document with two stories
 * whose catalog sources file under different categories (TechCrunch
 * is Technology, BBC News is World in `catalog/source_catalog.tsv`),
 * and the article-fetch seam returns fixed HTML per URL, so category
 * filtering, bookmarking, the Local location flow and the
 * reader controls all run against seeded Room rows with no network.
 *
 * The asserted labels are the app's own strings (see
 * `res/values/strings.xml`): "Technology", "Save for later",
 * "Saved for later", "Local news location",
 * "Local · %1$s", "No news from %1$s yet.",
 * "Font style" / "Serif" / "Larger text".
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class FeatureGapE2eTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    @Test
    fun a_categoryChip_filtersSeededFeedToTechnologyOnly() {
        seedFeedAndBodies()
        grantAll()
        launch()

        assertNotNull(
            "seeded tech headline never appeared in the feed",
            device.wait(Until.findObject(By.text(TECH_HEADLINE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "seeded world headline never appeared in the feed",
            device.wait(Until.findObject(By.text(WORLD_HEADLINE)), CONTENT_TIMEOUT_MS),
        )

        clickText(TECHNOLOGY_CHIP)

        assertNotNull(
            "tech headline missing after tapping the Technology chip",
            device.wait(Until.findObject(By.text(TECH_HEADLINE)), CONTENT_TIMEOUT_MS),
        )
        assertNull(
            "world headline leaked into the Technology-filtered feed",
            device.wait(Until.findObject(By.text(WORLD_HEADLINE)), SHORT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun b_bookmarkStory_savedScreenShowsHeadline() {
        seedFeedAndBodies()
        grantAll()
        launch()

        openSeededStory(TECH_HEADLINE)

        // Bookmark from the story page: the affordance flips its
        // content description from "Save for later" to the remove label.
        val save = device.wait(Until.findObject(By.desc(SAVE_FOR_LATER)), CONTENT_TIMEOUT_MS)
        assertNotNull("story bookmark affordance never appeared", save)
        clickCenter(save!!)
        assertNotNull(
            "bookmark state never flipped to saved on the story page",
            device.wait(Until.findObject(By.desc(REMOVE_FROM_SAVED)), CONTENT_TIMEOUT_MS),
        )

        device.pressBack()
        assertNotNull(
            "feed never returned after leaving the story",
            device.wait(Until.findObject(By.text(TECH_HEADLINE)), CONTENT_TIMEOUT_MS),
        )
        // Feed top bar actions: Saved is the second icon from the right.
        clickTopBarAction(indexFromRight = 1)
        assertNotNull(
            "Saved screen title never appeared",
            device.wait(Until.findObject(By.text(SAVED_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "bookmarked headline never appeared in Saved",
            device.wait(Until.findObject(By.text(TECH_HEADLINE)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun c_localLocationSet_showsHonestLocalEmptyState() {
        seedFeedAndBodies()
        grantAll()
        launch()
        assertNotNull(
            "seeded feed never appeared before the Local flow",
            device.wait(Until.findObject(By.text(TECH_HEADLINE)), CONTENT_TIMEOUT_MS),
        )

        openLocalLocation()
        // Filter the picker list, then tap the catalog region itself.
        val field = device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("location picker search field never appeared", field)
        field!!.click()
        field.setText(LOCATION_QUERY)
        clickText(FULL_LOCATION)

        clickChip(LOCAL_CHIP_WITH_LOCATION)
        assertNotNull(
            "honest Local empty state never appeared for the set location",
            device.wait(Until.findObject(By.text(LOCAL_EMPTY_TEXT)), CONTENT_TIMEOUT_MS),
        )
        assertNull(
            "seeded non-local headline leaked into the Local feed",
            device.wait(Until.findObject(By.text(TECH_HEADLINE)), SHORT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun e_readerControls_serifAndTextSizePersist() {
        seedFeedAndBodies()
        // Known reader starting point: sans at the default size.
        runBlocking {
            val prefs = NewsPrefs(targetContext)
            prefs.setReaderSerif(false)
            prefs.setReaderTextSp(NewsPrefs.DEFAULT_TEXT_SP)
        }
        grantAll()
        launch()

        openSeededStory(TECH_HEADLINE)
        // The story header and the clickable article row both display TECH_HEADLINE; tap the clickable article row.
        clickStoryArticleRow(TECH_HEADLINE)
        assertNotNull(
            "reader never showed the seeded tech body",
            device.wait(Until.findObject(By.textContains(TECH_BODY_MARKER)), CONTENT_TIMEOUT_MS),
        )

        // Serif toggle: the control carries the "Font style" description.
        val fontStyle = device.wait(Until.findObject(By.desc(FONT_STYLE_DESC)), CONTENT_TIMEOUT_MS)
        assertNotNull("reader font-style control never appeared", fontStyle)
        clickCenter(fontStyle!!)
        val serifPersisted =
            runBlocking {
                withTimeoutOrNull(CONTENT_TIMEOUT_MS) {
                    NewsPrefs(targetContext).readerSerif.first { it }
                }
            }
        assertTrue("serif choice was not persisted by the reader toggle", serifPersisted != null)

        // Text size: "Larger text" must push the persisted size up.
        val larger = device.wait(Until.findObject(By.desc(LARGER_TEXT_DESC)), CONTENT_TIMEOUT_MS)
        assertNotNull("reader larger-text control never appeared", larger)
        clickCenter(larger!!)
        val sizePersisted =
            runBlocking {
                withTimeoutOrNull(CONTENT_TIMEOUT_MS) {
                    NewsPrefs(targetContext).readerTextSp.first { it > NewsPrefs.DEFAULT_TEXT_SP }
                }
            }
        assertTrue("larger-text choice was not persisted by the reader control", sizePersisted != null)
        assertEquals(packageName, device.currentPackageName)
    }

    // ------------------------------------------------------------------
    // Seeding (same seams as SeededE2eTest, two catalogued sources)
    // ------------------------------------------------------------------

    private fun seedFeedAndBodies() {
        val prefs = NewsPrefs(targetContext)
        val repo =
            NewsRepository(
                targetContext,
                fetch = { url -> if (url == TECH_URL) TECH_ARTICLE_HTML else WORLD_ARTICLE_HTML },
                serverFeedFetch = { SEEDED_FEED_JSON },
                prefs = prefs,
            )
        runBlocking {
            NewsRepository.get(targetContext).clearCache()
            prefs.setLocalLocation(null)
            repo.refresh()
            repo.articleBody(TECH_URL)
            repo.articleBody(WORLD_URL)
            repo.setBookmarked(TECH_URL, false)
            repo.setBookmarked(WORLD_URL, false)
            val merged =
                withTimeoutOrNull(SEED_TIMEOUT_MS) {
                    repo.articles.first { articles ->
                        articles.any { it.url == TECH_URL && it.title == TECH_HEADLINE } &&
                            articles.any { it.url == WORLD_URL && it.title == WORLD_HEADLINE }
                    }
                }
            assertTrue("seeded articles were not merged into Room", merged != null)
        }
    }

    // ------------------------------------------------------------------
    // Navigation helpers
    // ------------------------------------------------------------------

    private fun openSeededStory(headline: String) {
        val row = device.wait(Until.findObject(By.text(headline)), CONTENT_TIMEOUT_MS)
        assertNotNull("seeded headline never appeared in the feed: $headline", row)
        clickCenter(row!!)
        assertNotNull(
            "story screen never opened for: $headline",
            waitAnyText("1 source", "Summary", "How it developed"),
        )
    }

    private fun openLocalLocation() {
        // Feed top bar actions: Local location is the rightmost icon.
        clickTopBarAction(indexFromRight = 0)
        assertNotNull(
            "Local news location picker never opened from the feed",
            device.wait(Until.findObject(By.text(LOCAL_LOCATION_TITLE)), CONTENT_TIMEOUT_MS),
        )
    }

    /** Taps the [indexFromRight]-th small clickable in the top app bar. */
    private fun clickTopBarAction(indexFromRight: Int) {
        val candidates =
            device
                .findObjects(By.clickable(true))
                .orEmpty()
                .filter {
                    it.visibleBounds.top < TOP_BAR_MAX_TOP_PX &&
                        it.visibleBounds.width() in 1..TOP_BAR_ICON_MAX_PX &&
                        it.visibleBounds.height() in 1..TOP_BAR_ICON_MAX_PX
                }.sortedByDescending { it.visibleBounds.right }
        assertTrue("top-bar actions not found", candidates.size > indexFromRight)
        clickCenter(candidates[indexFromRight])
        Thread.sleep(SETTLE_MS)
    }

    private fun clickText(text: String) {
        val obj = device.wait(Until.findObject(By.text(text)), CONTENT_TIMEOUT_MS)
        assertNotNull("never appeared: $text", obj)
        clickCenter(obj!!)
    }

    private fun clickChip(label: String) {
        clearA11yCache()
        var chip = device.wait(Until.findObject(By.text(label)), 2_500L)
        if (chip == null) {
            val rowAnchor = device.findObject(By.text("All")) ?: device.findObject(By.text("World"))
            if (rowAnchor != null) {
                val y = rowAnchor.visibleBounds.centerY()
                val w = device.displayWidth
                for (attempt in 0 until 4) {
                    device.swipe((w * 0.85).toInt(), y, (w * 0.15).toInt(), y, 12)
                    Thread.sleep(350L)
                    clearA11yCache()
                    chip = device.findObject(By.text(label))
                    if (chip != null) break
                }
                if (chip == null) {
                    for (attempt in 0 until 4) {
                        device.swipe((w * 0.15).toInt(), y, (w * 0.85).toInt(), y, 12)
                        Thread.sleep(350L)
                        clearA11yCache()
                        chip = device.findObject(By.text(label))
                        if (chip != null) break
                    }
                }
            }
        }
        assertNotNull("never appeared: $label", chip)
        clickCenter(chip!!)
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
        assertNotNull("seeded article row missing on the story screen: $headline", target)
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

    // ------------------------------------------------------------------
    // Device helpers (copied grant/launch style from SeededE2eTest)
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
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
    }

    private fun clickCenter(obj: UiObject2) {
        val b = obj.visibleBounds
        device.click(b.centerX(), b.centerY())
        Thread.sleep(SETTLE_MS)
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 60_000L
        private const val SHORT_TIMEOUT_MS = 5_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val SETTLE_MS = 600L
        private const val POLL_MS = 250L
        private const val SEED_TIMEOUT_MS = 15_000L
        private const val TOP_BAR_MAX_TOP_PX = 300
        private const val TOP_BAR_ICON_MAX_PX = 200

        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        private const val EDIT_TEXT_CLASS = "android.widget.EditText"

        private const val TECHNOLOGY_CHIP = "Technology"
        private const val LOCAL_LOCATION_TITLE = "Local news location"
        private const val SAVE_FOR_LATER = "Save for later"
        private const val REMOVE_FROM_SAVED = "Remove from saved"
        private const val SAVED_TITLE = "Saved for later"
        private const val FONT_STYLE_DESC = "Font style"
        private const val LARGER_TEXT_DESC = "Larger text"

        // Catalog region for the latimes source (see source_catalog.tsv).
        private const val LOCATION_QUERY = "Los Angeles"
        private const val FULL_LOCATION = "Los Angeles, California, United States"
        private const val LOCAL_CHIP_WITH_LOCATION = "Local · Los Angeles"
        private const val LOCAL_EMPTY_TEXT = "No news from Los Angeles, California, United States yet."

        private const val TECH_HEADLINE = "Gap Tech Headline Alpha"
        private const val WORLD_HEADLINE = "Gap World Headline Beta"
        private const val TECH_URL = "https://e2e.example/gap-tech"
        private const val WORLD_URL = "https://e2e.example/gap-world"
        private const val TECH_BODY_MARKER = "Gap tech body paragraph"

        // Sources resolve through the catalog: techcrunch files under
        // Technology, bbc under World (see ServerFeedParser: category
        // comes from the source catalog, not from a feed field).
        private const val SEEDED_FEED_JSON =
            """{"generated_at":"2026-12-12T12:00:00Z","articles":[""" +
                """{"title":"Gap Tech Headline Alpha","url":"https://e2e.example/gap-tech",""" +
                """"source":"techcrunch","published_at":"2026-12-12T10:00:00Z",""" +
                """"story_id":"gap-story-tech","story_one_liner":"Gap tech summary line"},""" +
                """{"title":"Gap World Headline Beta","url":"https://e2e.example/gap-world",""" +
                """"source":"bbc","published_at":"2026-12-12T09:00:00Z",""" +
                """"story_id":"gap-story-world","story_one_liner":"Gap world summary line"}]}"""

        private const val TECH_ARTICLE_HTML =
            "<html><head><title>Gap Tech Headline Alpha</title></head><body><article>" +
                "<p>Gap tech body paragraph carries the deterministic reader content " +
                "for the technology story in this journey, kept as body prose.</p>" +
                "<p>A second gap tech paragraph keeps the extracted body comfortably " +
                "above the minimum usable length for the reader.</p>" +
                "</article></body></html>"

        private const val WORLD_ARTICLE_HTML =
            "<html><head><title>Gap World Headline Beta</title></head><body><article>" +
                "<p>Gap world body paragraph carries the deterministic reader content " +
                "for the world story in this journey, kept as body prose.</p>" +
                "<p>A second gap world paragraph keeps the extracted body comfortably " +
                "above the minimum usable length for the reader.</p>" +
                "</article></body></html>"

        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
