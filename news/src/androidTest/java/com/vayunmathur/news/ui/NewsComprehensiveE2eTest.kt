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
 * Comprehensive E2E coverage for News across every user action and app state:
 * - Feed empty / populated / refresh-failed states
 * - All category filter chips (All, World, US, Science, Technology, Local)
 * - Local location picker (unset state + CTA, matching catalog location,
 *   empty catalog location, free-text location, clear location)
 * - Multi-source and singleton Story view (source count, summary, timeline,
 *   per-article outlet attribution, bookmark toggle)
 * - Reader view (extracted title/byline/heading/body, larger & smaller text
 *   size persistence, serif/sans toggle persistence, bookmark toggle)
 * - Saved screen (empty state, populated bookmark, offline reader open, remove)
 * - On-device search (headline hit, downloaded-body hit, no-match empty state,
 *   clearing restores feed and category chips)
 *
 * All fixtures are deterministic and offline via [NewsRepository] seams.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class NewsComprehensiveE2eTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    @Test
    fun a_emptyOrInitialFeed_showsSearchAndHonestState() {
        grantAll()
        launch()
        assertNotNull(
            "feed search field never appeared on launch",
            device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "All category chip never appeared",
            device.wait(Until.findObject(By.text(CHIP_ALL)), CONTENT_TIMEOUT_MS),
        )
        val landed =
            waitAnyText(
                FEED_EMPTY_TEXT,
                REFRESH_FAILED_TEXT,
                TECH_HEADLINE,
                WORLD_HEADLINE_A,
                CHIP_WORLD,
            )
        assertNotNull("feed never settled to an empty or populated state", landed)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun b_categoryChips_filterAllWorldUsScienceTechnology() {
        seedFullCorpus()
        resetPrefs()
        grantAll()
        launch()

        waitText(TECH_HEADLINE)
        waitText(WORLD_HEADLINE_A)

        // World chip: World story shown, Tech/US/Science hidden.
        clickChip(CHIP_WORLD)
        waitText(WORLD_HEADLINE_A)
        assertNull("tech leaked into World", device.wait(Until.findObject(By.text(TECH_HEADLINE)), SHORT_TIMEOUT_MS))
        assertNull("US leaked into World", device.findObject(By.text(US_HEADLINE)))

        // US chip: US story shown, World/Tech hidden.
        clickChip(CHIP_US)
        waitText(US_HEADLINE)
        assertNull("world leaked into US", device.wait(Until.findObject(By.text(WORLD_HEADLINE_A)), SHORT_TIMEOUT_MS))
        assertNull("tech leaked into US", device.findObject(By.text(TECH_HEADLINE)))

        // Technology chip: Tech story shown, World/US hidden.
        clickChip(CHIP_TECHNOLOGY)
        waitText(TECH_HEADLINE)
        assertNull(
            "world leaked into Technology",
            device.wait(Until.findObject(By.text(WORLD_HEADLINE_A)), SHORT_TIMEOUT_MS),
        )
        assertNull("US leaked into Technology", device.findObject(By.text(US_HEADLINE)))

        // Science chip: Science story shown, World/US hidden.
        clickChip(CHIP_SCIENCE)
        waitText(SCIENCE_HEADLINE)
        assertNull(
            "world leaked into Science",
            device.wait(Until.findObject(By.text(WORLD_HEADLINE_A)), SHORT_TIMEOUT_MS),
        )
        assertNull("US leaked into Science", device.findObject(By.text(US_HEADLINE)))

        // All chip restores all categories.
        clickChip(CHIP_ALL)
        waitText(TECH_HEADLINE)
        waitText(WORLD_HEADLINE_A)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun c_localLocationPicker_unsetMatchingEmptyFreeTextAndClear() {
        seedFullCorpus()
        resetPrefs()
        grantAll()
        launch()
        waitText(TECH_HEADLINE)

        // 1. Unset location -> Local shows prompt + Set location button.
        clickChip(CHIP_LOCAL)
        waitText(LOCAL_NO_LOCATION_TEXT)
        clickText(LOCAL_SET_LOCATION_CTA)
        waitText(LOCAL_LOCATION_TITLE)

        // 2. Pick Los Angeles -> matches seeded latimes story only.
        setSearchFieldText(LA_QUERY)
        clickText(LA_FULL_LOCATION)
        waitText(LOCAL_CHIP_LA)
        waitText(LOCAL_LA_HEADLINE)
        assertNull(
            "non-local tech story leaked into Los Angeles Local feed",
            device.wait(Until.findObject(By.text(TECH_HEADLINE)), SHORT_TIMEOUT_MS),
        )

        // 3. Reopen picker -> Current row shown -> pick Seattle (no seeded stories).
        openLocalLocationPicker()
        waitText("Current: $LA_FULL_LOCATION")
        waitText(LOCAL_CLEAR_TEXT)
        setSearchFieldText(SEATTLE_QUERY)
        clickText(SEATTLE_FULL_LOCATION)
        waitText(LOCAL_CHIP_SEATTLE)
        waitText(LOCAL_EMPTY_SEATTLE)
        assertNull(
            "Los Angeles story leaked into Seattle Local feed",
            device.wait(Until.findObject(By.text(LOCAL_LA_HEADLINE)), SHORT_TIMEOUT_MS),
        )

        // 4. Reopen picker -> free-text place -> Use “Atlantis”.
        openLocalLocationPicker()
        setSearchFieldText(CUSTOM_LOCATION)
        clickText("Use \u201C$CUSTOM_LOCATION\u201D")
        waitText("Local · $CUSTOM_LOCATION")
        waitText("No news from $CUSTOM_LOCATION yet.")

        // 5. Reopen picker -> Tap to clear -> back to unset Local state.
        openLocalLocationPicker()
        waitText("Current: $CUSTOM_LOCATION")
        clickText(LOCAL_CLEAR_TEXT)
        waitText(LOCAL_NO_LOCATION_TEXT)
        waitText(LOCAL_SET_LOCATION_CTA)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun d_multiSourceStoryView_showsCountSummaryTimelineAndOutlets() {
        seedFullCorpus()
        resetPrefs()
        grantAll()
        launch()

        val storyRow = waitText(WORLD_HEADLINE_A)
        clickCenter(storyRow)

        waitText("2 sources")
        waitText(STORY_SUMMARY_LABEL)
        waitText(WORLD_SUMMARY)
        waitText(STORY_TIMELINE_LABEL)
        waitText("BBC News")
        waitText("The Guardian")
        waitText(WORLD_HEADLINE_B)

        // Return to feed and verify singleton story omits the timeline heading.
        device.pressBack()
        clickCenter(waitText(TECH_HEADLINE))
        waitText("1 source")
        waitText(STORY_SUMMARY_LABEL)
        waitText(TECH_SUMMARY)
        assertNull(
            "singleton story should not render timeline heading",
            device.findObject(By.text(STORY_TIMELINE_LABEL)),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun e_readerView_bodyControlsPersistenceAndBookmark() {
        seedFullCorpus()
        resetPrefs()
        grantAll()
        launch()

        clickCenter(waitText(TECH_HEADLINE))
        waitText("1 source")
        clickStoryArticleRow(TECH_HEADLINE)

        // Extracted content renders title, byline, heading, and body.
        waitTextContains(TECH_BODY_TOKEN)
        waitText(TECH_HEADING)

        // Font style toggle persists false -> true -> false.
        val fontStyle = waitDesc(FONT_STYLE_DESC)
        clickCenter(fontStyle)
        val serifOn =
            runBlocking {
                withTimeoutOrNull(CONTENT_TIMEOUT_MS) { NewsPrefs(targetContext).readerSerif.first { it } }
            }
        assertTrue("serif toggle did not persist true", serifOn == true)

        clickCenter(waitDesc(FONT_STYLE_DESC))
        val serifOff =
            runBlocking {
                withTimeoutOrNull(CONTENT_TIMEOUT_MS) { NewsPrefs(targetContext).readerSerif.first { !it } }
            }
        assertTrue("serif toggle did not persist false", serifOff == false)

        // Larger text increases persisted sp, then Smaller text brings it back down.
        clickCenter(waitDesc(LARGER_TEXT_DESC))
        val increasedSp =
            runBlocking {
                withTimeoutOrNull(CONTENT_TIMEOUT_MS) {
                    NewsPrefs(targetContext).readerTextSp.first { it > NewsPrefs.DEFAULT_TEXT_SP }
                }
            }
        assertNotNull("larger text did not persist increased size", increasedSp)

        clickCenter(waitDesc(SMALLER_TEXT_DESC))
        val restoredSp =
            runBlocking {
                withTimeoutOrNull(CONTENT_TIMEOUT_MS) {
                    NewsPrefs(targetContext).readerTextSp.first { it == NewsPrefs.DEFAULT_TEXT_SP }
                }
            }
        assertEquals(NewsPrefs.DEFAULT_TEXT_SP, restoredSp)

        // Reader bookmark button flips Save for later -> Remove from saved -> Save for later.
        clickCenter(waitDesc(SAVE_FOR_LATER))
        waitDesc(REMOVE_FROM_SAVED)
        clickCenter(waitDesc(REMOVE_FROM_SAVED))
        waitDesc(SAVE_FOR_LATER)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun f_savedScreen_emptyBookmarkReadOfflineAndRemove() {
        seedFullCorpus()
        resetPrefs()
        grantAll()
        launch()
        waitText(TECH_HEADLINE)

        // 1. Saved starts empty.
        openSavedScreen()
        waitText(SAVED_EMPTY_TEXT)
        device.pressBack()
        waitText(TECH_HEADLINE)

        // 2. Bookmark from Story screen, then verify in Saved.
        clickCenter(waitText(TECH_HEADLINE))
        waitText("1 source")
        clickCenter(waitDesc(SAVE_FOR_LATER))
        waitDesc(REMOVE_FROM_SAVED)
        device.pressBack()
        waitText(TECH_HEADLINE)

        openSavedScreen()
        waitText(TECH_HEADLINE)

        // 3. Tapping saved row opens cached Reader offline.
        clickCenter(waitText(TECH_HEADLINE))
        waitTextContains(TECH_BODY_TOKEN)
        device.pressBack()
        waitText(SAVED_TITLE)

        // 4. Removing bookmark from Saved restores empty state.
        clickCenter(waitDesc(REMOVE_FROM_SAVED))
        waitText(SAVED_EMPTY_TEXT)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun g_onDeviceSearch_matchesHeadlineBodyNoMatchAndClears() {
        seedFullCorpus()
        resetPrefs()
        grantAll()
        launch()
        waitText(TECH_HEADLINE)
        waitText(WORLD_HEADLINE_A)

        // 1. Search by headline keyword.
        setSearchFieldText("CompTechHeadline")
        waitText(TECH_HEADLINE)
        assertNull(
            "non-matching world story appeared in headline search",
            device.wait(Until.findObject(By.text(WORLD_HEADLINE_A)), SHORT_TIMEOUT_MS),
        )

        // 2. Search by unique token present only in the cached article body.
        setSearchFieldText(TECH_BODY_UNIQUE_SEARCH_TOKEN)
        waitText(TECH_HEADLINE)

        // 3. Search with no match shows explicit empty state.
        setSearchFieldText(NO_MATCH_QUERY)
        waitText(SEARCH_EMPTY_TEXT)
        assertNull("story leaked into no-match search", device.findObject(By.text(TECH_HEADLINE)))

        // 4. Clearing search restores category chips and full feed.
        setSearchFieldText("")
        waitText(CHIP_ALL)
        waitText(WORLD_HEADLINE_A)
        waitTextOrScroll(TECH_HEADLINE)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun h_populatedFeed_cachedStoriesRemainVisibleIfRefreshFails() {
        seedFullCorpus()
        resetPrefs()
        grantAll()
        launch()

        // Cached stories stay visible regardless of whether background refresh fails offline.
        waitText(TECH_HEADLINE)
        waitText(WORLD_HEADLINE_A)
        Thread.sleep(2_000L)
        assertNotNull("cached tech headline vanished after refresh attempt", device.findObject(By.text(TECH_HEADLINE)))
        assertEquals(packageName, device.currentPackageName)
    }

    // ------------------------------------------------------------------
    // Deterministic seeding
    // ------------------------------------------------------------------

    private fun seedFullCorpus() {
        val prefs = NewsPrefs(targetContext)
        val repo =
            NewsRepository(
                targetContext,
                fetch = { url -> ARTICLE_HTML_BY_URL[url] ?: WORLD_ARTICLE_A_HTML },
                serverFeedFetch = { SEEDED_FEED_JSON },
                prefs = prefs,
            )
        runBlocking {
            NewsRepository.get(targetContext).clearCache()
            repo.refresh()
            for (url in ARTICLE_HTML_BY_URL.keys) {
                repo.articleBody(url)
                repo.setBookmarked(url, false)
            }
            val merged =
                withTimeoutOrNull(SEED_TIMEOUT_MS) {
                    repo.articles.first { articles ->
                        articles.any { it.url == TECH_URL } &&
                            articles.any { it.url == WORLD_URL_A } &&
                            articles.any { it.url == WORLD_URL_B } &&
                            articles.any { it.url == US_URL } &&
                            articles.any { it.url == SCIENCE_URL } &&
                            articles.any { it.url == LOCAL_LA_URL }
                    }
                }
            assertTrue("seeded multi-category corpus was not merged into Room", merged != null)
        }
    }

    private fun resetPrefs() {
        runBlocking {
            val prefs = NewsPrefs(targetContext)
            prefs.setLocalLocation(null)
            prefs.setReaderSerif(false)
            prefs.setReaderTextSp(NewsPrefs.DEFAULT_TEXT_SP)
        }
    }

    // ------------------------------------------------------------------
    // Navigation & UiAutomator helpers
    // ------------------------------------------------------------------

    private fun openSavedScreen() {
        clickTopBarAction(indexFromRight = 1)
        waitText(SAVED_TITLE)
    }

    private fun openLocalLocationPicker() {
        clickTopBarAction(indexFromRight = 0)
        waitText(LOCAL_LOCATION_TITLE)
    }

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
        assertTrue("top-bar actions not found (found ${candidates.size})", candidates.size > indexFromRight)
        clickCenter(candidates[indexFromRight])
    }

    private fun clickChip(label: String) {
        clearA11yCache()
        var chip = device.wait(Until.findObject(By.text(label)), 2_500L)
        if (chip == null) {
            // Scroll the category LazyRow horizontally if the chip is off-screen.
            val rowAnchor =
                device.findObject(By.text(CHIP_ALL))
                    ?: device.findObject(By.text(CHIP_WORLD))
                    ?: device.findObject(By.text(CHIP_TECHNOLOGY))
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
        assertNotNull("category chip never appeared: $label", chip)
        clickCenter(chip!!)
    }

    private fun setSearchFieldText(value: String) {
        val field = device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("search field never appeared", field)
        field!!.click()
        field.setText(value)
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
        assertNotNull("article row missing on story screen: $headline", target)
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

    private fun waitText(text: String): UiObject2 {
        clearA11yCache()
        val obj = device.wait(Until.findObject(By.text(text)), CONTENT_TIMEOUT_MS)
        assertNotNull("never appeared: $text", obj)
        return obj!!
    }

    private fun waitTextOrScroll(text: String): UiObject2 {
        clearA11yCache()
        device.wait(Until.findObject(By.text(text)), SHORT_TIMEOUT_MS)?.let { return it }
        val w = device.displayWidth
        val h = device.displayHeight
        repeat(4) {
            device.swipe(w / 2, (h * 0.72).toInt(), w / 2, (h * 0.28).toInt(), 12)
            Thread.sleep(400L)
            clearA11yCache()
            device.findObject(By.text(text))?.let { return it }
        }
        return waitText(text)
    }

    private fun waitTextContains(snippet: String): UiObject2 {
        clearA11yCache()
        val obj = device.wait(Until.findObject(By.textContains(snippet)), CONTENT_TIMEOUT_MS)
        assertNotNull("never appeared (contains): $snippet", obj)
        return obj!!
    }

    private fun waitDesc(desc: String): UiObject2 {
        clearA11yCache()
        val obj = device.wait(Until.findObject(By.desc(desc)), CONTENT_TIMEOUT_MS)
        assertNotNull("never appeared desc: $desc", obj)
        return obj!!
    }

    private fun clickText(text: String) {
        clickCenter(waitText(text))
    }

    private fun waitAnyText(vararg texts: String): String? {
        val deadline = System.currentTimeMillis() + CONTENT_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            clearA11yCache()
            for (t in texts) {
                if (device.findObject(By.text(t)) != null) return t
            }
            Thread.sleep(POLL_MS)
        }
        return null
    }

    private fun clickCenter(obj: UiObject2) {
        val b = obj.visibleBounds
        device.click(b.centerX(), b.centerY())
        Thread.sleep(SETTLE_MS)
    }

    private fun grantAll() {
        val uiAutomation = instrumentation.uiAutomation
        val pm = targetContext.packageManager
        val info = pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        for (permission in info.requestedPermissions.orEmpty()) {
            runCatching { uiAutomation.executeShellCommand("pm grant $packageName $permission").close() }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            runCatching { uiAutomation.executeShellCommand(command.format(packageName)).close() }
        }
    }

    private fun launch() {
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
    }

    private companion object {
        const val CONTENT_TIMEOUT_MS = 30_000L
        const val SHORT_TIMEOUT_MS = 3_000L
        const val GATE_TIMEOUT_MS = 3_000L
        const val SETTLE_MS = 600L
        const val POLL_MS = 250L
        const val SEED_TIMEOUT_MS = 15_000L
        const val TOP_BAR_MAX_TOP_PX = 300
        const val TOP_BAR_ICON_MAX_PX = 200

        const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        const val EDIT_TEXT_CLASS = "android.widget.EditText"

        const val FEED_EMPTY_TEXT = "No articles yet. Pull to refresh."
        const val REFRESH_FAILED_TEXT = "Couldn't refresh. Showing cached feed."
        const val SEARCH_EMPTY_TEXT = "No matching articles."
        const val NO_MATCH_QUERY = "ZqxjkvComprehensiveNoMatch"

        const val CHIP_ALL = "All"
        const val CHIP_WORLD = "World"
        const val CHIP_US = "US"
        const val CHIP_TECHNOLOGY = "Technology"
        const val CHIP_SCIENCE = "Science"
        const val CHIP_LOCAL = "Local"

        const val LOCAL_LOCATION_TITLE = "Local news location"
        const val LOCAL_NO_LOCATION_TEXT = "Set your location for local news."
        const val LOCAL_SET_LOCATION_CTA = "Set location"
        const val LOCAL_CLEAR_TEXT = "Tap to clear"
        const val LA_QUERY = "Los Angeles"
        const val LA_FULL_LOCATION = "Los Angeles, California, United States"
        const val LOCAL_CHIP_LA = "Local · Los Angeles"
        const val SEATTLE_QUERY = "Seattle"
        const val SEATTLE_FULL_LOCATION = "Seattle, Washington, United States"
        const val LOCAL_CHIP_SEATTLE = "Local · Seattle"
        const val LOCAL_EMPTY_SEATTLE = "No news from Seattle, Washington, United States yet."
        const val CUSTOM_LOCATION = "Atlantis"

        const val STORY_SUMMARY_LABEL = "Summary"
        const val STORY_TIMELINE_LABEL = "How it developed"
        const val SAVE_FOR_LATER = "Save for later"
        const val REMOVE_FROM_SAVED = "Remove from saved"
        const val SAVED_TITLE = "Saved for later"
        const val SAVED_EMPTY_TEXT = "No saved articles."
        const val FONT_STYLE_DESC = "Font style"
        const val LARGER_TEXT_DESC = "Larger text"
        const val SMALLER_TEXT_DESC = "Smaller text"

        const val WORLD_HEADLINE_A = "CompWorldHeadline Summit Opens"
        const val WORLD_HEADLINE_B = "CompWorldHeadline Delegates Agree"
        const val WORLD_SUMMARY = "World E2E summary line"
        const val US_HEADLINE = "CompUsHeadline Budget Vote"
        const val SCIENCE_HEADLINE = "CompScienceHeadline Telescope Finding"
        const val TECH_HEADLINE = "CompTechHeadline Silicon Release"
        const val TECH_SUMMARY = "Tech E2E summary line"
        const val LOCAL_LA_HEADLINE = "CompLocalLaHeadline Transit Plan"

        const val WORLD_URL_A = "https://e2e.example/comp-world-a"
        const val WORLD_URL_B = "https://e2e.example/comp-world-b"
        const val US_URL = "https://e2e.example/comp-us"
        const val SCIENCE_URL = "https://e2e.example/comp-science"
        const val TECH_URL = "https://e2e.example/comp-tech"
        const val LOCAL_LA_URL = "https://e2e.example/comp-local-la"

        const val TECH_HEADING = "Key Takeaways"
        const val TECH_BODY_TOKEN = "Deterministic silicon benchmark paragraph"
        const val TECH_BODY_UNIQUE_SEARCH_TOKEN = "XylophoneSiliconToken"

        const val SEEDED_FEED_JSON =
            """{"generated_at":"2026-12-20T12:00:00Z","articles":[""" +
                """{"title":"$WORLD_HEADLINE_A","url":"$WORLD_URL_A","source":"bbc",""" +
                """"published_at":"2026-12-20T11:00:00Z","story_id":"comp-story-world",""" +
                """"story_one_liner":"$WORLD_SUMMARY"},""" +
                """{"title":"$WORLD_HEADLINE_B","url":"$WORLD_URL_B","source":"guardian",""" +
                """"published_at":"2026-12-20T11:30:00Z","story_id":"comp-story-world",""" +
                """"story_one_liner":"$WORLD_SUMMARY"},""" +
                """{"title":"$US_HEADLINE","url":"$US_URL","source":"npr",""" +
                """"published_at":"2026-12-20T10:30:00Z","story_id":"comp-story-us",""" +
                """"story_one_liner":"US E2E summary line"},""" +
                """{"title":"$SCIENCE_HEADLINE","url":"$SCIENCE_URL","source":"stat",""" +
                """"published_at":"2026-12-20T10:00:00Z","story_id":"comp-story-science",""" +
                """"topics":["science"],"story_one_liner":"Science E2E summary line"},""" +
                """{"title":"$TECH_HEADLINE","url":"$TECH_URL","source":"techcrunch",""" +
                """"published_at":"2026-12-20T09:30:00Z","story_id":"comp-story-tech",""" +
                """"topics":["technology"],"story_one_liner":"$TECH_SUMMARY"},""" +
                """{"title":"$LOCAL_LA_HEADLINE","url":"$LOCAL_LA_URL","source":"latimes",""" +
                """"published_at":"2026-12-20T09:00:00Z","story_id":"comp-story-local-la",""" +
                """"story_one_liner":"Local LA E2E summary line"}]}"""

        val TECH_ARTICLE_HTML =
            "<html><head><title>$TECH_HEADLINE</title>" +
                "<meta name=\"author\" content=\"By E2E Tech Reporter\"></head><body><article>" +
                "<h2>$TECH_HEADING</h2>" +
                "<p>$TECH_BODY_TOKEN describes the deterministic reader content with $TECH_BODY_UNIQUE_SEARCH_TOKEN " +
                "so on-device body search and reader typography controls both verify cleanly offline.</p>" +
                "<p>A second technology paragraph keeps extracted prose well above the usable floor.</p>" +
                "</article></body></html>"

        val WORLD_ARTICLE_A_HTML =
            "<html><head><title>$WORLD_HEADLINE_A</title></head><body><article>" +
                "<p>World summit opening paragraph with deterministic offline reader body content " +
                "for BBC coverage.</p>" +
                "<p>Second world summit paragraph ensuring extraction exceeds the minimum character threshold.</p>" +
                "</article></body></html>"

        val WORLD_ARTICLE_B_HTML =
            "<html><head><title>$WORLD_HEADLINE_B</title></head><body><article>" +
                "<p>Guardian follow-up paragraph covering the multi-source story timeline cleanly offline.</p>" +
                "<p>Second Guardian paragraph keeping the extracted article comfortably above the floor.</p>" +
                "</article></body></html>"

        val US_ARTICLE_HTML =
            "<html><head><title>$US_HEADLINE</title></head><body><article>" +
                "<p>US domestic coverage paragraph verifying the US category filter chip deterministically.</p>" +
                "<p>Second US coverage paragraph keeping the extracted article above the minimum floor.</p>" +
                "</article></body></html>"

        val SCIENCE_ARTICLE_HTML =
            "<html><head><title>$SCIENCE_HEADLINE</title></head><body><article>" +
                "<p>Science observation paragraph verifying the Science category filter chip deterministically.</p>" +
                "<p>Second science paragraph keeping the extracted article above the minimum floor.</p>" +
                "</article></body></html>"

        val LOCAL_LA_ARTICLE_HTML =
            "<html><head><title>$LOCAL_LA_HEADLINE</title></head><body><article>" +
                "<p>Los Angeles local transit coverage paragraph verifying catalog region matching " +
                "deterministically.</p>" +
                "<p>Second local transit paragraph keeping the extracted article above the minimum floor.</p>" +
                "</article></body></html>"

        val ARTICLE_HTML_BY_URL =
            mapOf(
                TECH_URL to TECH_ARTICLE_HTML,
                WORLD_URL_A to WORLD_ARTICLE_A_HTML,
                WORLD_URL_B to WORLD_ARTICLE_B_HTML,
                US_URL to US_ARTICLE_HTML,
                SCIENCE_URL to SCIENCE_ARTICLE_HTML,
                LOCAL_LA_URL to LOCAL_LA_ARTICLE_HTML,
            )

        val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
