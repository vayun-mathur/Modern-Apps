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
 * Deterministic offline E2E test covering Curated Custom Feeds:
 * - Creating a curated feed via the "+ Curated" chip in the category bar
 * - Live syntax validation & live match count preview in CuratedFeedEditorDialog
 * - Selecting a saved curated feed chip to filter stories with boolean operators
 * - Editing an existing curated feed query and verifying updated story filtering
 * - Deleting a curated feed through the DeleteCuratedFeedDialog confirmation
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class CuratedFeedE2eTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    @Test
    fun a_createPreviewSelectEditAndDeleteCuratedFeed() {
        seedCorpusAndResetPrefs()
        grantAll()
        launch()

        // Both seeded stories appear in "All".
        waitText(TECH_HEADLINE)
        waitText(WORLD_HEADLINE)

        // 1. Open CuratedFeedEditorDialog from the "+ Curated" chip.
        clickChip(CHIP_NEW_CURATED)
        waitText(CREATE_TITLE)

        // 2. Fill name and boolean query; verify live match count preview ("Matches 1 story").
        fillDialogField(index = 0, value = INITIAL_FEED_NAME)
        fillDialogField(index = 1, value = "source=techcrunch AND topic=technology")
        waitText("Matches 1 story")

        // Save creates and selects the curated feed immediately.
        clickText(BTN_SAVE)
        waitText(TECH_HEADLINE)
        assertNull(
            "world story leaked into tech-only curated feed",
            device.wait(Until.findObject(By.text(WORLD_HEADLINE)), SHORT_TIMEOUT_MS),
        )

        // 3. Switch to All, then re-select the saved curated feed chip.
        clickChip(CHIP_ALL)
        waitText(WORLD_HEADLINE)
        clickChip(INITIAL_FEED_NAME)
        waitText(TECH_HEADLINE)
        assertNull(
            "world story leaked after re-selecting curated feed chip",
            device.wait(Until.findObject(By.text(WORLD_HEADLINE)), SHORT_TIMEOUT_MS),
        )

        // 4. Edit the active curated feed via the query strip "Edit" action.
        clickText(BTN_EDIT_STRIP)
        waitText(EDIT_TITLE)
        fillDialogField(index = 0, value = EDITED_FEED_NAME)
        fillDialogField(index = 1, value = "source=bbc OR source=techcrunch")
        waitText("Matches 2 stories")
        clickText(BTN_SAVE)

        waitText(TECH_HEADLINE)
        waitText(WORLD_HEADLINE)

        // 5. Reopen editor and delete with confirmation.
        clickText(BTN_EDIT_STRIP)
        waitText(EDIT_TITLE)
        clickText(BTN_DELETE_FEED)
        waitText(DELETE_DIALOG_TITLE)
        clickText(BTN_DELETE_CONFIRM)

        // After deletion, feed returns to All and the deleted chip is gone.
        waitText(TECH_HEADLINE)
        waitText(WORLD_HEADLINE)
        assertNull(
            "deleted curated feed chip still visible",
            device.wait(Until.findObject(By.text(EDITED_FEED_NAME)), SHORT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private fun seedCorpusAndResetPrefs() {
        val prefs = NewsPrefs(targetContext)
        val repo =
            NewsRepository(
                targetContext,
                fetch = { url -> if (url == TECH_URL) TECH_HTML else WORLD_HTML },
                serverFeedFetch = { SEEDED_FEED_JSON },
                prefs = prefs,
            )
        runBlocking {
            NewsRepository.get(targetContext).clearCache()
            prefs.setLocalLocation(null)
            prefs.setCuratedFeeds(emptyList())
            repo.refresh()
            repo.articleBody(TECH_URL)
            repo.articleBody(WORLD_URL)
            val merged =
                withTimeoutOrNull(SEED_TIMEOUT_MS) {
                    repo.articles.first { articles ->
                        articles.any { it.url == TECH_URL } && articles.any { it.url == WORLD_URL }
                    }
                }
            assertTrue("seeded articles were not merged into Room", merged != null)
        }
    }

    private fun fillDialogField(
        index: Int,
        value: String,
    ) {
        clearA11yCache()
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("no edit fields in dialog", fields)
        // Dialog fields appear alongside or above the feed search bar; pick the last two EditTexts
        // when the background search field is also present in the hierarchy.
        val dialogFields =
            if (fields!!.size >= 3) fields.takeLast(2) else fields
        assertTrue("missing dialog field $index (found ${dialogFields.size})", dialogFields.size > index)
        dialogFields[index].click()
        dialogFields[index].setText(value)
        Thread.sleep(SETTLE_MS)
    }

    private fun clickChip(label: String) {
        clearA11yCache()
        var chip = device.wait(Until.findObject(By.text(label)), 2_500L)
        if (chip == null) {
            val rowAnchor =
                device.findObject(By.text(CHIP_ALL))
                    ?: device.findObject(By.text("World"))
                    ?: device.findObject(By.text("Technology"))
            if (rowAnchor != null) {
                val y = rowAnchor.visibleBounds.centerY()
                val w = device.displayWidth
                for (attempt in 0 until 5) {
                    device.swipe((w * 0.85).toInt(), y, (w * 0.15).toInt(), y, 12)
                    Thread.sleep(350L)
                    clearA11yCache()
                    chip = device.findObject(By.text(label))
                    if (chip != null) break
                }
                if (chip == null) {
                    for (attempt in 0 until 5) {
                        device.swipe((w * 0.15).toInt(), y, (w * 0.85).toInt(), y, 12)
                        Thread.sleep(350L)
                        clearA11yCache()
                        chip = device.findObject(By.text(label))
                        if (chip != null) break
                    }
                }
            }
        }
        assertNotNull("chip never appeared: $label", chip)
        clickCenter(chip!!)
    }

    private fun waitText(text: String): UiObject2 {
        clearA11yCache()
        val obj = device.wait(Until.findObject(By.text(text)), CONTENT_TIMEOUT_MS)
        assertNotNull("never appeared: $text", obj)
        return obj!!
    }

    private fun clickText(text: String) {
        clickCenter(waitText(text))
    }

    private fun clickCenter(obj: UiObject2) {
        val b = obj.visibleBounds
        device.click(b.centerX(), b.centerY())
        Thread.sleep(SETTLE_MS)
    }

    private fun clearA11yCache() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.clearCache()
        }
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
        const val SEED_TIMEOUT_MS = 15_000L

        const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        const val EDIT_TEXT_CLASS = "android.widget.EditText"

        const val CHIP_ALL = "All"
        const val CHIP_NEW_CURATED = "Curated"
        const val CREATE_TITLE = "New curated feed"
        const val EDIT_TITLE = "Edit curated feed"
        const val DELETE_DIALOG_TITLE = "Delete curated feed?"
        const val BTN_SAVE = "Save"
        const val BTN_EDIT_STRIP = "Edit"
        const val BTN_DELETE_FEED = "Delete feed"
        const val BTN_DELETE_CONFIRM = "Delete"

        const val INITIAL_FEED_NAME = "Silicon Radar"
        const val EDITED_FEED_NAME = "Global & Tech"

        const val TECH_HEADLINE = "CuratedE2e Tech Accelerator Launch"
        const val WORLD_HEADLINE = "CuratedE2e World Treaty Signed"
        const val TECH_URL = "https://e2e.example/curated-tech"
        const val WORLD_URL = "https://e2e.example/curated-world"

        const val SEEDED_FEED_JSON =
            """{"generated_at":"2026-12-27T12:00:00Z","articles":[""" +
                """{"title":"$TECH_HEADLINE","url":"$TECH_URL","source":"techcrunch",""" +
                """"published_at":"2026-12-27T10:00:00Z","story_id":"curated-e2e-tech",""" +
                """"topics":["technology"],"story_one_liner":"Tech accelerator summary"},""" +
                """{"title":"$WORLD_HEADLINE","url":"$WORLD_URL","source":"bbc",""" +
                """"published_at":"2026-12-27T09:00:00Z","story_id":"curated-e2e-world",""" +
                """"story_one_liner":"World treaty summary"}]}"""

        const val TECH_HTML =
            "<html><head><title>$TECH_HEADLINE</title>" +
                "<meta name=\"author\" content=\"By E2E Tech Author\"></head><body><article>" +
                "<p>Curated E2E technology article paragraph providing sufficient length for extraction.</p>" +
                "<p>Second curated E2E technology paragraph ensuring clean reader extraction offline.</p>" +
                "</article></body></html>"

        const val WORLD_HTML =
            "<html><head><title>$WORLD_HEADLINE</title></head><body><article>" +
                "<p>Curated E2E world article paragraph providing sufficient length for extraction.</p>" +
                "<p>Second curated E2E world paragraph ensuring clean reader extraction offline.</p>" +
                "</article></body></html>"

        val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
