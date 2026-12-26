package com.vayunmathur.youpipe.ui

import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.youpipe.data.RecommendationPreferences
import com.vayunmathur.youpipe.data.SubscriptionRepository
import com.vayunmathur.youpipe.platform.DEFAULT_PAGE_HOME
import com.vayunmathur.youpipe.platform.DEFAULT_PAGE_KEY
import com.vayunmathur.youpipe.platform.defaultSegmentActions
import com.vayunmathur.youpipe.platform.storageValue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.IOException
import java.util.regex.Pattern
import kotlin.time.Instant

/**
 * Shared UiAutomator + Room/DataStore harness for YouPipe instrumented E2E tests.
 *
 * Uses UiDevice polling (Compose's Espresso idle-sync reflects on removed InputManager
 * hidden APIs on current Android releases) and monotonic [SystemClock.uptimeMillis]
 * deadlines with fixed deterministic fixture timestamps.
 */
internal object YouPipeE2eHarness {
    const val TIMEOUT_MS = 20_000L
    const val SHORT_MS = 5_000L
    const val GATE_MS = 3_000L
    const val EDIT_TEXT_CLASS = "android.widget.EditText"
    const val GATE_TITLE = "Grant Required Permissions"

    const val HOME_TAB = "Home"
    const val SUBSCRIPTIONS_TAB = "Subscriptions"
    const val HISTORY_TAB = "History"
    const val SAVED_TAB = "Saved"
    const val SETTINGS_TAB = "Settings"

    /** Fixed deterministic timestamp (2026-12-25T16:00:00Z) for all seeded entities. */
    const val FIXED_TS_MS = 1_798_200_000_000L
    const val FIXED_TS_OLDER_MS = 1_798_100_000_000L
    private const val PRUNE_ALL_CUTOFF_MS = 4_102_444_800_000L

    private val NON_EMPTY_TEXT: Pattern = Pattern.compile(".+")
    private val SPECIAL_ACCESS_COMMANDS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    val device: UiDevice get() = UiDevice.getInstance(instrumentation)
    val targetContext: Context get() = instrumentation.targetContext
    val packageName: String get() = targetContext.packageName
    val repository: SubscriptionRepository get() = SubscriptionRepository.get(targetContext)

    fun fixedVideo(
        id: Long,
        title: String,
        author: String = "E2E Channel",
        duration: Long = 180L,
        views: Long = 1_200L,
        uploadTsMs: Long = FIXED_TS_MS,
    ): VideoInfo =
        VideoInfo(
            name = title,
            videoID = id,
            duration = duration,
            views = views,
            uploadDate = Instant.fromEpochMilliseconds(uploadTsMs),
            thumbnailURL = "",
            author = author,
        )

    fun launch(expectedTab: String = HOME_TAB): UiDevice {
        val dev = device
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            dev.wait(Until.findObject(By.text(GATE_TITLE)), GATE_MS),
        )
        waitText(dev, expectedTab)
        // Allow Route.Loading -> initial start route crossfade to settle.
        Thread.sleep(500)
        return dev
    }

    fun assertStillInApp(dev: UiDevice = device) {
        assertEquals(packageName, dev.currentPackageName)
    }

    fun awaitCondition(
        message: String,
        timeoutMs: Long = SHORT_MS,
        predicate: suspend () -> Boolean,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (runBlocking { predicate() }) return
            Thread.sleep(150)
        }
        assertTrue(message, runBlocking { predicate() })
    }

    /** Clicks a bottom-bar tab, ignoring any identically-named TopAppBar title above it. */
    fun clickTab(
        dev: UiDevice,
        tabLabel: String,
    ) {
        waitText(dev, tabLabel)
        val deadline = SystemClock.uptimeMillis() + TIMEOUT_MS
        while (SystemClock.uptimeMillis() < deadline) {
            try {
                val clickableMatches = dev.findObjects(By.clickable(true).hasDescendant(By.text(tabLabel))).orEmpty()
                val bottomTab = clickableMatches.maxByOrNull { it.visibleBounds.bottom }
                if (bottomTab != null) {
                    clickCenter(dev, bottomTab)
                    return
                }
                val textMatches = dev.findObjects(By.text(tabLabel)).orEmpty()
                val bottomText = textMatches.maxByOrNull { it.visibleBounds.bottom }
                if (bottomText != null) {
                    clickCenter(dev, bottomText)
                    return
                }
            } catch (_: StaleObjectException) {
            }
            Thread.sleep(200)
        }
        throw AssertionError("tab never became clickable: $tabLabel")
    }

    /**
     * Waits for the clickable button container wrapping [text].
     *
     * In Compose Material 3 `Button`, the outer clickable container carries `enabled`,
     * whereas the inner `TextView` child always reports `enabled = true`.
     */
    fun waitButton(
        dev: UiDevice,
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            try {
                val containers = dev.findObjects(By.clickable(true).hasDescendant(By.text(text))).orEmpty()
                val innermost =
                    containers.minByOrNull { node ->
                        val b = node.visibleBounds
                        b.width().toLong() * b.height().toLong()
                    }
                if (innermost != null) return innermost
                val direct = dev.findObject(By.text(text).clickable(true))
                if (direct != null) return direct
            } catch (_: StaleObjectException) {
            }
            Thread.sleep(150)
        }
        throw AssertionError("button never appeared: $text")
    }

    fun waitText(
        dev: UiDevice,
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val obj = dev.wait(Until.findObject(By.text(text)), timeoutMs)
        assertNotNull("never appeared: $text", obj)
        return obj!!
    }

    fun waitTextContains(
        dev: UiDevice,
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val obj = dev.wait(Until.findObject(By.textContains(text)), timeoutMs)
        assertNotNull("never appeared (contains): $text", obj)
        return obj!!
    }

    fun waitDesc(
        dev: UiDevice,
        desc: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val obj = dev.wait(Until.findObject(By.desc(desc)), timeoutMs)
        assertNotNull("never appeared desc: $desc", obj)
        return obj!!
    }

    fun waitGone(
        dev: UiDevice,
        text: String,
        timeoutMs: Long = SHORT_MS,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (dev.findObject(By.text(text)) == null) return
            Thread.sleep(200)
        }
        assertNull("text still visible after ${timeoutMs}ms: $text", dev.findObject(By.text(text)))
    }

    fun waitAny(
        dev: UiDevice,
        vararg texts: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): String {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            for (t in texts) {
                if (dev.findObject(By.text(t)) != null) return t
            }
            Thread.sleep(200)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    fun clickText(
        dev: UiDevice,
        text: String,
    ) {
        waitText(dev, text)
        val deadline = SystemClock.uptimeMillis() + TIMEOUT_MS
        while (SystemClock.uptimeMillis() < deadline) {
            try {
                val clickable = dev.findObject(By.clickable(true).hasDescendant(By.text(text)))
                if (clickable != null) {
                    clickable.click()
                    Thread.sleep(600)
                    return
                }
                val obj = dev.findObject(By.text(text))
                if (obj != null) {
                    clickCenter(dev, obj)
                    return
                }
            } catch (_: StaleObjectException) {
            }
            Thread.sleep(150)
        }
        throw AssertionError("text never became clickable: $text")
    }

    fun clickDesc(
        dev: UiDevice,
        desc: String,
    ) {
        val deadline = SystemClock.uptimeMillis() + TIMEOUT_MS
        while (SystemClock.uptimeMillis() < deadline) {
            try {
                val target = dev.findObject(By.desc(desc))
                if (target != null) {
                    clickCenter(dev, target)
                    return
                }
            } catch (_: StaleObjectException) {
            }
            Thread.sleep(150)
        }
        throw AssertionError("never appeared desc: $desc")
    }

    /**
     * Clicks a Compose `DropdownMenuItem` whose only text is [option], avoiding any
     * underlying `ListItem` whose supporting text happens to match [option].
     */
    fun clickDropdownOption(
        dev: UiDevice,
        option: String,
    ) {
        val deadline = SystemClock.uptimeMillis() + TIMEOUT_MS
        while (SystemClock.uptimeMillis() < deadline) {
            try {
                val candidates = dev.findObjects(By.clickable(true).hasDescendant(By.text(option))).orEmpty()
                val menuItem =
                    candidates.firstOrNull { node ->
                        val texts = node.findObjects(By.text(NON_EMPTY_TEXT)).orEmpty()
                        texts.size == 1 && texts.first().text == option
                    }
                if (menuItem != null) {
                    clickCenter(dev, menuItem)
                    return
                }
                val direct = dev.findObjects(By.text(option).clickable(true)).orEmpty()
                if (direct.isNotEmpty()) {
                    clickCenter(dev, direct.last())
                    return
                }
            } catch (_: StaleObjectException) {
            }
            Thread.sleep(200)
        }
        // Fallback: tap the last occurrence (popup window renders after base content).
        val all = dev.findObjects(By.text(option)).orEmpty()
        assertTrue("dropdown option never appeared: $option", all.isNotEmpty())
        clickCenter(dev, all.last())
    }

    /**
     * Clicks a `SettingsSwitchRow` with [title], distinguishing it from a non-checkable
     * `SettingsSection` heading that shares the same title string.
     */
    fun clickSwitchRow(
        dev: UiDevice,
        title: String,
    ) {
        scrollToText(dev, title)
        val deadline = SystemClock.uptimeMillis() + SHORT_MS
        while (SystemClock.uptimeMillis() < deadline) {
            try {
                val checkables = dev.findObjects(By.checkable(true)).orEmpty()
                val row =
                    checkables.firstOrNull { node ->
                        node.text?.contains(title) == true || node.findObject(By.text(title)) != null
                    }
                if (row != null) {
                    clickCenter(dev, row)
                    return
                }
            } catch (_: StaleObjectException) {
            }
            Thread.sleep(200)
        }
        clickText(dev, title)
    }

    fun clickCenter(
        dev: UiDevice,
        obj: UiObject2,
    ) {
        val bounds = obj.visibleBounds
        dev.click(bounds.centerX(), bounds.centerY())
        Thread.sleep(600)
    }

    fun swipeUp(dev: UiDevice) {
        dev.swipe(
            dev.displayWidth / 2,
            (dev.displayHeight * 0.78).toInt(),
            dev.displayWidth / 2,
            (dev.displayHeight * 0.30).toInt(),
            40,
        )
        dev.waitForIdle(500)
        Thread.sleep(300)
    }

    fun swipeDown(dev: UiDevice) {
        dev.swipe(
            dev.displayWidth / 2,
            (dev.displayHeight * 0.30).toInt(),
            dev.displayWidth / 2,
            (dev.displayHeight * 0.78).toInt(),
            40,
        )
        dev.waitForIdle(500)
        Thread.sleep(300)
    }

    fun scrollToText(
        dev: UiDevice,
        text: String,
        maxSwipes: Int = 8,
    ): UiObject2 {
        findInSafeViewport(dev, text)?.let { return it }
        repeat(maxSwipes) {
            swipeUp(dev)
            findInSafeViewport(dev, text)?.let { return it }
            val visible = findVisibleOnScreen(dev, text)
            if (visible != null) {
                val beforeTop = safeBoundsTop(visible)
                swipeUp(dev)
                findInSafeViewport(dev, text)?.let { return it }
                val after = findVisibleOnScreen(dev, text)
                if (after != null && beforeTop != null && safeBoundsTop(after) == beforeTop) {
                    return after
                }
            }
        }
        repeat(maxSwipes) {
            swipeDown(dev)
            findInSafeViewport(dev, text)?.let { return it }
        }
        return waitText(dev, text, SHORT_MS)
    }

    private fun findInSafeViewport(
        dev: UiDevice,
        text: String,
    ): UiObject2? {
        repeat(3) {
            try {
                val obj = dev.findObject(By.text(text)) ?: return null
                if (isInsideSafeViewport(dev, obj)) return obj
                return null
            } catch (_: StaleObjectException) {
                Thread.sleep(100)
            }
        }
        return null
    }

    private fun findVisibleOnScreen(
        dev: UiDevice,
        text: String,
    ): UiObject2? {
        repeat(3) {
            try {
                val obj = dev.findObject(By.text(text)) ?: return null
                val bounds = obj.visibleBounds
                val topMargin = (dev.displayHeight * 0.08).toInt()
                val bottomMargin = (dev.displayHeight * 0.96).toInt()
                if (bounds.height() > 0 && bounds.top >= topMargin && bounds.bottom <= bottomMargin) return obj
                return null
            } catch (_: StaleObjectException) {
                Thread.sleep(100)
            }
        }
        return null
    }

    private fun safeBoundsTop(obj: UiObject2): Int? =
        try {
            obj.visibleBounds.top
        } catch (_: StaleObjectException) {
            null
        }

    private fun isInsideSafeViewport(
        dev: UiDevice,
        obj: UiObject2,
    ): Boolean {
        val bounds = obj.visibleBounds
        val topMargin = (dev.displayHeight * 0.08).toInt()
        val bottomMargin = (dev.displayHeight * 0.90).toInt()
        return bounds.height() > 0 && bounds.top >= topMargin && bounds.bottom <= bottomMargin
    }

    fun fillFirstField(
        dev: UiDevice,
        value: String,
    ) {
        val deadline = SystemClock.uptimeMillis() + TIMEOUT_MS
        while (SystemClock.uptimeMillis() < deadline) {
            try {
                val fields = dev.findObjects(By.clazz(EDIT_TEXT_CLASS)).orEmpty()
                if (fields.isNotEmpty()) {
                    fields.first().click()
                    fields.first().setText(value)
                    Thread.sleep(400)
                    return
                }
            } catch (_: StaleObjectException) {
            }
            Thread.sleep(150)
        }
        throw AssertionError("no edit field appeared")
    }

    fun clearDownloads() =
        runBlocking {
            val existing = repository.downloadedVideos.first()
            for (item in existing) {
                repository.historyStore.deleteDownloadedVideo(item)
            }
        }

    fun clearSubscriptionsAndCategories() =
        runBlocking {
            val existingCats =
                repository.subscriptionCategories
                    .first()
                    .map { it.category }
                    .distinct()
            for (cat in existingCats) {
                repository.categoryStore.deleteCategory(cat)
            }
            repository.subscriptionStore.clearAllSubscriptions()
        }

    fun clearUserPlaylistsAndWatchLaterItems() =
        runBlocking {
            val playlists = repository.playlistStore.getAllPlaylists()
            for (playlist in playlists) {
                if (playlist.mandatory) {
                    val items = repository.playlistStore.getPlaylistItemsForPlaylist(playlist.id)
                    for (item in items) {
                        repository.playlistStore.deletePlaylistItem(item)
                    }
                } else {
                    repository.playlistStore.deletePlaylist(playlist)
                }
            }
        }

    fun clearAllLocalData() =
        runBlocking {
            clearSubscriptionsAndCategories()
            repository.historyStore.clearAllHistory()
            clearDownloads()
            clearUserPlaylistsAndWatchLaterItems()
            repository.recommendationStore.deleteCachedRelatedOlderThan(
                Instant.fromEpochMilliseconds(PRUNE_ALL_CUTOFF_MS),
            )
            repository.recommendationStore.clearAllRecommendationImpressions()
            repository.recommendationStore.clearAllRecommendationPreferences()
            repository.recommendationStore.clearAllChannelPreferences()
            repository.recommendationStore.clearAllKeywordPreferences()
        }

    /** Configures recommendations to use local Room sources only (deterministic offline behavior). */
    fun setLocalOnlyRecommendations() =
        runBlocking {
            repository.recommendationStore.upsertRecommendationPreferences(
                RecommendationPreferences(
                    sourceRelated = true,
                    sourceTrending = false,
                    sourceSubscription = true,
                    sourceTopChannel = false,
                    sourceSearch = false,
                ),
            )
        }

    fun resetDataStorePrefs() =
        runBlocking {
            val ds = DataStoreUtils.getInstance(targetContext)
            ds.setString(DEFAULT_PAGE_KEY, DEFAULT_PAGE_HOME)
            ds.setBoolean("ai_sponsor_enabled", true)
            ds.setBoolean("ai_clickbait_enabled", true)
            ds.setBoolean("keep_player_controls_visible", false)
            ds.setBoolean("notification_style_progress_bar", false)
            ds.setString("youtube_language", "")
            ds.setDouble("playback_speed", 1.0)
            for ((category, action) in defaultSegmentActions()) {
                ds.setString("ai_action_$category", action.storageValue())
            }
        }

    private fun grantAll(
        uiAutomation: UiAutomation,
        packageManager: PackageManager,
        pkg: String,
    ) {
        val info =
            try {
                packageManager.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $pkg not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $pkg $permission").close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(pkg)).close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
    }
}
