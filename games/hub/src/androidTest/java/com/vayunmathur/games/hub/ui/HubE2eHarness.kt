package com.vayunmathur.games.hub.ui

import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.games.hub.data.GamesHubRepository
import com.vayunmathur.games.hub.data.entities.PlayerProfileEntity
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.IOException
import kotlin.time.Instant

/**
 * Shared UiAutomator + Room seeding harness for `:games:hub` instrumented E2E tests.
 *
 * Uses UiDevice polling (never Compose Espresso rules, whose idle-sync reflects on
 * removed hidden InputManager APIs on API 37). All fixtures are deterministic and
 * offline-safe for headless `Medium_Phone`.
 */
internal object HubE2eHarness {
    const val CONTENT_TIMEOUT_MS = 15_000L
    const val NAV_TIMEOUT_MS = 30_000L
    const val SHORT_TIMEOUT_MS = 5_000L
    const val EFFECT_TIMEOUT_MS = 10_000L
    const val POLL_MS = 250L
    const val SETTLE_MS = 400L

    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
    const val EDIT_TEXT_CLASS = "android.widget.EditText"

    const val TAB_HOME = "Home"
    const val TAB_GAMES = "Games"
    const val TAB_ACHIEVEMENTS = "Achievements"
    const val TAB_PROFILE = "Profile"
    const val TAB_YUU = "Yuu"

    const val FIXED_PAST_TS = 1_768_651_200_000L
    const val FIXED_STREAK_EPOCH_DAY = 20_469L

    private const val ONE_MINUTE_MS = 60_000L
    private const val MAX_SCROLLS = 10
    private const val SCROLL_STEPS = 20
    private const val DIALOG_PARENT_DEPTH = 8

    private val SPECIAL_ACCESS_COMMANDS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    val device: UiDevice get() = UiDevice.getInstance(instrumentation)
    val targetContext: Context get() = instrumentation.targetContext
    val packageName: String get() = targetContext.packageName
    val repository: GamesHubRepository get() = GamesHubRepository.get(targetContext)

    /**
     * Clears every Games Hub Room table and resets the player profile to the clean
     * first-run default ("Player", no avatar symbol, no profile Yuu).
     */
    suspend fun clearAllHubData() {
        val repo = repository
        repo.games.clearGames()
        repo.achievements.clearProgress()
        repo.achievements.clearDefs()
        repo.sessions.clearSessions()
        repo.streaks.clearStreaks()
        repo.activity.clearActivities()
        repo.yuus.clearYuus()
        repo.profile.upsertProfile(
            PlayerProfileEntity(
                id = 0,
                displayName = "Player",
                avatarSymbol = null,
                avatarUri = null,
                createdAt = FIXED_PAST_TS,
                title = null,
            ),
        )
    }

    /**
     * Returns 00:01 local time on `today - daysAgo` in the device's system timezone.
     *
     * Anchoring to the SUT's calendar day keeps `StreakCalculator.calculate(sessions)`
     * and `DashboardPage`'s 7-day `recentlyPlayed` window deterministic at any hour
     * of day and across DST transitions without midnight boundary flakes.
     */
    fun sessionDayStartMs(daysAgo: Int): Long {
        val tz = TimeZone.currentSystemDefault()
        val today = Instant.fromEpochMilliseconds(System.currentTimeMillis()).toLocalDateTime(tz).date
        val targetDay = LocalDate.fromEpochDays(today.toEpochDays() - daysAgo)
        return targetDay.atStartOfDayIn(tz).toEpochMilliseconds() + ONE_MINUTE_MS
    }

    /** Grants manifest permissions and launches `MainActivity` cleanly onto the Hub tabs. */
    fun launchHub(): UiDevice {
        val dev = device
        val ctx = targetContext
        val pkg = packageName
        grantAllRequestedPermissions(instrumentation.uiAutomation, ctx.packageManager, pkg)
        val intent = ctx.packageManager.getLaunchIntentForPackage(pkg)
        assertNotNull("no launcher intent for $pkg", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            dev.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "hub tabs never appeared; the app may have crashed on launch",
            dev.wait(Until.findObject(By.text(TAB_GAMES)), CONTENT_TIMEOUT_MS),
        )
        return dev
    }

    fun grantAllRequestedPermissions(
        uiAutomation: UiAutomation = instrumentation.uiAutomation,
        packageManager: PackageManager = targetContext.packageManager,
        pkg: String = packageName,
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
                // Not headlessly grantable.
            } catch (_: IOException) {
                // Shell pipe failed; assertions report any blocked UI.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(pkg)).close()
            } catch (_: SecurityException) {
                // Appop absent on this release.
            } catch (_: IOException) {
                // Shell pipe failed.
            }
        }
    }

    fun waitText(
        dev: UiDevice,
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = dev.wait(Until.findObject(By.text(text)), timeoutMs)
        assertNotNull("never appeared: \"$text\"", obj)
        return obj!!
    }

    fun waitTextContains(
        dev: UiDevice,
        substring: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = dev.wait(Until.findObject(By.textContains(substring)), timeoutMs)
        assertNotNull("never appeared (contains): \"$substring\"", obj)
        return obj!!
    }

    fun waitDesc(
        dev: UiDevice,
        desc: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = dev.wait(Until.findObject(By.desc(desc)), timeoutMs)
        assertNotNull("never appeared (desc): \"$desc\"", obj)
        return obj!!
    }

    fun waitGone(
        dev: UiDevice,
        text: String,
        timeoutMs: Long = EFFECT_TIMEOUT_MS,
    ): Boolean = pollUntil(timeoutMs) { dev.findObject(By.text(text)) == null }

    fun clickBottomMost(
        dev: UiDevice,
        text: String,
    ) {
        assertTrue(
            "no object with text \"$text\" found",
            pollUntil(CONTENT_TIMEOUT_MS) { dev.findObjects(By.text(text)).isNotEmpty() },
        )
        val matches = dev.findObjects(By.text(text))
        val target = matches.maxByOrNull { it.visibleBounds.centerY() }
        assertNotNull("no visible object with text \"$text\" found", target)
        clickNodeOrBounds(dev, target!!)
        Thread.sleep(SETTLE_MS)
    }

    fun clickTopMost(
        dev: UiDevice,
        text: String,
    ) {
        assertTrue(
            "no object with text \"$text\" found",
            pollUntil(CONTENT_TIMEOUT_MS) { dev.findObjects(By.text(text)).isNotEmpty() },
        )
        val matches = dev.findObjects(By.text(text))
        val target = matches.minByOrNull { it.visibleBounds.centerY() }
        assertNotNull("no visible object with text \"$text\" found", target)
        clickNodeOrBounds(dev, target!!)
        Thread.sleep(SETTLE_MS)
    }

    fun clickText(
        dev: UiDevice,
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        val obj = waitText(dev, text, timeoutMs)
        val clickable = dev.findObject(By.clickable(true).hasDescendant(By.text(text)))
        if (clickable != null) {
            clickable.click()
        } else {
            clickNodeOrBounds(dev, obj)
        }
        Thread.sleep(SETTLE_MS)
    }

    fun clickDesc(
        dev: UiDevice,
        desc: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        val clickable =
            dev.wait(
                Until.findObject(By.clickable(true).hasDescendant(By.desc(desc))),
                SHORT_TIMEOUT_MS,
            )
        if (clickable != null) {
            clickable.click()
        } else {
            clickNodeOrBounds(dev, waitDesc(dev, desc, timeoutMs))
        }
        Thread.sleep(SETTLE_MS)
    }

    fun clickDialogButton(
        dev: UiDevice,
        dialogTitle: String,
        buttonText: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        val title = waitText(dev, dialogTitle, timeoutMs)
        var node = title.parent
        repeat(DIALOG_PARENT_DEPTH) {
            val current = node ?: throw AssertionError("button \"$buttonText\" not inside \"$dialogTitle\" dialog")
            val match = findTextInTree(current, buttonText)
            if (match != null) {
                clickNodeOrBounds(dev, match)
                Thread.sleep(SETTLE_MS)
                return
            }
            node = current.parent
        }
        throw AssertionError("button \"$buttonText\" not inside \"$dialogTitle\" dialog")
    }

    fun clearA11yCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { instrumentation.uiAutomation.clearCache() }
        }
    }

    fun isControlEnabled(
        dev: UiDevice,
        selector: BySelector,
    ): Boolean? {
        clearA11yCache()
        return try {
            val node = dev.findObject(selector) ?: return null
            var cur: UiObject2? = node
            while (cur != null && !cur.isClickable) {
                cur = cur.parent
            }
            (cur ?: node).isEnabled
        } catch (_: StaleObjectException) {
            null
        }
    }

    fun findChip(
        dev: UiDevice,
        label: String,
    ): UiObject2? {
        clearA11yCache()
        return try {
            dev.findObjects(By.text(label)).minByOrNull { it.visibleBounds.centerY() }
        } catch (_: StaleObjectException) {
            null
        }
    }

    fun isChipSelected(
        dev: UiDevice,
        label: String,
    ): Boolean {
        val node = findChip(dev, label) ?: return false
        return try {
            var cur: UiObject2? = node
            while (cur != null && !cur.isClickable) {
                if (cur.isSelected || cur.isChecked) return true
                cur = cur.parent
            }
            val target = cur ?: node
            target.isSelected || target.isChecked
        } catch (_: StaleObjectException) {
            false
        }
    }

    fun scrollRowUntilVisible(
        dev: UiDevice,
        anchorText: String,
        targetText: String,
        maxScrolls: Int = MAX_SCROLLS,
    ): UiObject2 {
        repeat(maxScrolls) {
            clearA11yCache()
            dev.findObject(By.text(targetText))?.let { return it }
            val anchor = dev.findObject(By.text(anchorText))
            var scrollable: UiObject2? = anchor?.parent
            while (scrollable != null && !scrollable.isScrollable) {
                scrollable = scrollable.parent
            }
            val bounds = scrollable?.visibleBounds
            if (bounds != null && bounds.width() > 40) {
                val inset = (bounds.width() * 0.12f).toInt().coerceAtLeast(12)
                dev.swipe(bounds.right - inset, bounds.centerY(), bounds.left + inset, bounds.centerY(), SCROLL_STEPS)
            } else if (anchor != null) {
                val rowY = anchor.visibleBounds.centerY()
                val startX = (dev.displayWidth * 0.70).toInt()
                val endX = (dev.displayWidth * 0.30).toInt()
                dev.swipe(startX, rowY, endX, rowY, SCROLL_STEPS)
            }
            Thread.sleep(SETTLE_MS)
        }
        clearA11yCache()
        return waitText(dev, targetText, SHORT_TIMEOUT_MS)
    }

    fun setEditText(
        dev: UiDevice,
        index: Int,
        value: String,
    ) {
        assertTrue(
            "missing EditText[$index]",
            pollUntil(CONTENT_TIMEOUT_MS) { dev.findObjects(By.clazz(EDIT_TEXT_CLASS)).size > index },
        )
        val fields = dev.findObjects(By.clazz(EDIT_TEXT_CLASS))
        fields[index].click()
        fields[index].setText(value)
        Thread.sleep(SETTLE_MS)
    }

    fun setSearchQuery(
        dev: UiDevice,
        query: String,
    ) {
        val field = dev.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("search EditText never appeared", field)
        field!!.click()
        field.setText(query)
        Thread.sleep(SETTLE_MS)
    }

    fun clearSearchQuery(dev: UiDevice) {
        val close =
            dev.findObject(By.clickable(true).hasDescendant(By.desc("Close")))
                ?: dev.findObject(By.desc("Close"))
        if (close != null) {
            clickNodeOrBounds(dev, close)
            Thread.sleep(SETTLE_MS)
            return
        }
        val field = dev.findObject(By.clazz(EDIT_TEXT_CLASS))
        if (field != null) {
            field.click()
            field.setText("")
            Thread.sleep(SETTLE_MS)
        }
    }

    fun scrollUntilVisible(
        dev: UiDevice,
        text: String,
        maxScrolls: Int = MAX_SCROLLS,
    ): UiObject2 {
        val centerX = dev.displayWidth / 2
        val startY = (dev.displayHeight * 0.72).toInt()
        val endY = (dev.displayHeight * 0.28).toInt()
        repeat(maxScrolls) {
            dev.findObject(By.text(text))?.let { return it }
            dev.swipe(centerX, startY, centerX, endY, SCROLL_STEPS)
            Thread.sleep(SETTLE_MS)
        }
        return waitText(dev, text, SHORT_TIMEOUT_MS)
    }

    fun scrollUntilVisibleContains(
        dev: UiDevice,
        substring: String,
        maxScrolls: Int = MAX_SCROLLS,
    ): UiObject2 {
        val centerX = dev.displayWidth / 2
        val startY = (dev.displayHeight * 0.72).toInt()
        val endY = (dev.displayHeight * 0.28).toInt()
        repeat(maxScrolls) {
            dev.findObject(By.textContains(substring))?.let { return it }
            dev.swipe(centerX, startY, centerX, endY, SCROLL_STEPS)
            Thread.sleep(SETTLE_MS)
        }
        return waitTextContains(dev, substring, SHORT_TIMEOUT_MS)
    }

    fun scrollUpUntilVisible(
        dev: UiDevice,
        text: String,
        maxScrolls: Int = MAX_SCROLLS,
    ): UiObject2 {
        val centerX = dev.displayWidth / 2
        val startY = (dev.displayHeight * 0.30).toInt()
        val endY = (dev.displayHeight * 0.78).toInt()
        repeat(maxScrolls) {
            dev.findObject(By.text(text))?.let { return it }
            dev.swipe(centerX, startY, centerX, endY, SCROLL_STEPS)
            Thread.sleep(SETTLE_MS)
        }
        return waitText(dev, text, SHORT_TIMEOUT_MS)
    }

    fun pollUntil(
        timeoutMs: Long,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            clearA11yCache()
            if (condition()) return true
            Thread.sleep(POLL_MS)
        }
        clearA11yCache()
        return condition()
    }

    private fun clickNodeOrBounds(
        dev: UiDevice,
        node: UiObject2,
    ) {
        if (node.isClickable) {
            node.click()
        } else {
            val bounds = node.visibleBounds
            dev.click(bounds.centerX(), bounds.centerY())
        }
    }

    private fun findTextInTree(
        root: UiObject2,
        text: String,
    ): UiObject2? {
        val queue = ArrayDeque<UiObject2>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.text == text) return node
            queue.addAll(node.children)
        }
        return null
    }
}
