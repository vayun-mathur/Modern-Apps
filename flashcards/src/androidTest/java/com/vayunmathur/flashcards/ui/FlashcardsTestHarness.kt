package com.vayunmathur.flashcards.ui

import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.flashcards.data.Card
import com.vayunmathur.flashcards.data.CardState
import com.vayunmathur.flashcards.data.Deck
import com.vayunmathur.flashcards.data.FIELD_SEPARATOR
import com.vayunmathur.flashcards.data.FlashcardsRepository
import com.vayunmathur.flashcards.data.Note
import com.vayunmathur.flashcards.data.deleteCardsByDeckImpl
import com.vayunmathur.flashcards.data.deleteDeckImpl
import com.vayunmathur.flashcards.data.deleteFieldsByNoteTypeImpl
import com.vayunmathur.flashcards.data.deleteNoteTypeImpl
import com.vayunmathur.flashcards.data.deleteNotesByDeckImpl
import com.vayunmathur.flashcards.data.deleteReviewLogsByDeckImpl
import com.vayunmathur.flashcards.data.deleteTemplatesByNoteTypeImpl
import com.vayunmathur.flashcards.data.getAllDecksImpl
import com.vayunmathur.flashcards.data.getAllNoteTypesImpl
import com.vayunmathur.flashcards.data.upsertCardImpl
import com.vayunmathur.flashcards.data.upsertDeckImpl
import com.vayunmathur.flashcards.data.upsertNoteImpl
import com.vayunmathur.flashcards.platform.FlashcardsViewModel
import com.vayunmathur.flashcards.platform.FlashcardsViewModelHelper
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Shared UIAutomator harness for `:flashcards` instrumented E2E tests.
 *
 * Uses UiDevice polling (not Compose's Espresso idle-sync, which reflects on hidden
 * InputManager APIs absent on current Android releases). All fixtures and reset helpers
 * are deterministic and 100% offline-reliable on headless `Medium_Phone`.
 */
internal class FlashcardsTestHarness {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val device: UiDevice = UiDevice.getInstance(instrumentation)
    val targetContext: Context = instrumentation.targetContext
    val packageName: String = targetContext.packageName
    val repository: FlashcardsRepository get() = FlashcardsRepository.get(targetContext)
    val dataStore: DataStoreUtils get() = DataStoreUtils.getInstance(targetContext)

    /**
     * Clears every deck, note, card, review log, custom note type, cached export, and
     * preference override so each test begins from an identical empty state.
     */
    fun resetAppState() {
        sync {
            val repo = repository
            for (deck in repo.getAllDecksImpl()) {
                repo.deleteCardsByDeckImpl(deck.id)
                repo.deleteNotesByDeckImpl(deck.id)
                repo.deleteReviewLogsByDeckImpl(deck.id)
                repo.deleteDeckImpl(deck)
            }
            for (noteType in repo.getAllNoteTypesImpl()) {
                if (noteType.id !in FlashcardsViewModel.BUILT_IN_NOTE_TYPE_IDS) {
                    repo.deleteFieldsByNoteTypeImpl(noteType.id)
                    repo.deleteTemplatesByNoteTypeImpl(noteType.id)
                    repo.deleteNoteTypeImpl(noteType)
                }
            }
            FlashcardsViewModelHelper.ensureBuiltInNoteTypes(repo)

            val ds = dataStore
            ds.setDouble(FlashcardsViewModel.KEY_RETENTION, FlashcardsViewModel.DEFAULT_RETENTION)
            ds.setLong(FlashcardsViewModel.KEY_NEW_PER_DAY, FlashcardsViewModel.DEFAULT_NEW_PER_DAY.toLong())
            ds.setLong(FlashcardsViewModel.KEY_MAX_REVIEWS, FlashcardsViewModel.DEFAULT_MAX_REVIEWS.toLong())
            ds.setLong(FlashcardsViewModel.KEY_THEME_MODE, 0L)
            ds.setBoolean(FlashcardsViewModel.KEY_REMINDER_ENABLED, false)
            ds.setLong(FlashcardsViewModel.KEY_REMINDER_MINUTES, DEFAULT_REMINDER_MINUTES)
            ds.setBoolean(FlashcardsViewModel.KEY_AUTO_PLAY, false)
            ds.setString(FlashcardsViewModel.KEY_DECK_PRESETS, "")
        }
        sharedDecksDir().deleteRecursively()
    }

    fun sharedDecksDir(): File = File(targetContext.cacheDir, "shared_decks")

    fun seedDeck(
        name: String,
        position: Double = 0.0,
    ): Long =
        sync {
            repository.upsertDeckImpl(Deck(name = name, position = position))
        }

    fun seedBasicCard(
        deckId: Long,
        front: String,
        back: String,
        tags: String = "",
        guid: String = "0000000000000001",
        position: Double = 1.0,
        state: Int = CardState.NEW,
        dueDate: Long = 0L,
        suspended: Int = 0,
    ): Pair<Long, Long> =
        sync {
            val repo = repository
            FlashcardsViewModelHelper.ensureBuiltInNoteTypes(repo)
            val noteId =
                repo.upsertNoteImpl(
                    Note(
                        noteTypeId = FlashcardsViewModel.BASIC_NOTE_TYPE_ID,
                        deckId = deckId,
                        guid = guid,
                        flds = "$front$FIELD_SEPARATOR$back",
                        sortField = front,
                        tags = tags,
                        mod = FIXED_MOD_SECONDS,
                        position = position,
                    ),
                )
            val cardId =
                repo.upsertCardImpl(
                    Card(
                        noteId = noteId,
                        templateOrd = 0,
                        deckId = deckId,
                        state = state,
                        dueDate = dueDate,
                        suspended = suspended,
                        position = position,
                    ),
                )
            noteId to cardId
        }

    fun launchApp() {
        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "decks tab never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(DECKS_TAB)), CONTENT_TIMEOUT_MS),
        )
    }

    fun waitSelector(
        selector: BySelector,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val uiAutomation = instrumentation.uiAutomation
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            uiAutomation.clearCache()
            val found =
                try {
                    device.findObject(selector)
                } catch (_: StaleObjectException) {
                    null
                }
            if (found != null) return found
            SystemClock.sleep(POLL_MS)
        }
        uiAutomation.clearCache()
        return try {
            device.findObject(selector)
        } catch (_: StaleObjectException) {
            null
        }
    }

    fun waitText(
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitSelector(By.text(text), timeoutMs)
        assertNotNull("expected text '$text' never appeared", obj)
        return obj!!
    }

    fun waitTextContains(
        substring: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitSelector(By.textContains(substring), timeoutMs)
        assertNotNull("expected text containing '$substring' never appeared", obj)
        return obj!!
    }

    fun waitDesc(
        description: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val selector = if (description == "Back") By.pkg(packageName).desc(description) else By.desc(description)
        val obj = waitSelector(selector, timeoutMs)
        assertNotNull("expected control with contentDescription '$description' never appeared", obj)
        return obj!!
    }

    /**
     * Finds a clickable control carrying [description] (either directly or on a descendant icon),
     * skipping non-clickable decorative icons (e.g. EmptyState's IconAdd) that share the same desc.
     */
    fun waitClickableDesc(
        description: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        var target: UiObject2? = null
        val found =
            pollUntil(timeoutMs) {
                val base = if (description == "Back") By.pkg(packageName).desc(description) else By.desc(description)
                val direct =
                    device.findObjects(base).firstOrNull { node ->
                        var cur: UiObject2? = node
                        var clickable: UiObject2? = null
                        repeat(4) {
                            val c = cur ?: return@repeat
                            if (c.isClickable) {
                                clickable = c
                                return@repeat
                            }
                            cur = c.parent
                        }
                        clickable != null
                    }
                target =
                    direct?.let { node ->
                        var cur: UiObject2? = node
                        var clickable: UiObject2? = null
                        repeat(4) {
                            val c = cur ?: return@repeat
                            if (c.isClickable) {
                                clickable = c
                                return@repeat
                            }
                            cur = c.parent
                        }
                        clickable
                    }
                target != null
            }
        assertTrue("expected clickable control with contentDescription '$description' never appeared", found)
        return target!!
    }

    /**
     * Checks enabled state on the control's clickable ancestor container (or [node] itself),
     * since Material3 Button/TextButton/IconButton puts `enabled=false` on the clickable wrapper.
     */
    fun isControlEnabled(node: UiObject2?): Boolean {
        var cur = node ?: return false
        repeat(6) {
            if (!cur.isEnabled) return false
            if (cur.isClickable) return true
            cur = cur.parent ?: return cur.isEnabled
        }
        return true
    }

    fun waitGoneText(
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): Boolean = pollUntil(timeoutMs) { device.findObject(By.text(text)) == null }

    /**
     * Clicks a dialog action button by [label], avoiding non-clickable dialog titles
     * that share the same text (e.g., ConfirmDialog's "Delete" or "Reset scheduling").
     */
    fun clickDialogButton(
        label: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        var target: UiObject2? = null
        val found =
            pollUntil(timeoutMs) {
                val candidate =
                    device.findObject(By.text(label).clickable(true))
                        ?: device.findObject(By.clickable(true).hasDescendant(By.text(label)))
                        ?: device.findObjects(By.text(label)).lastOrNull()
                if (candidate != null && isControlEnabled(candidate)) {
                    target = candidate
                    true
                } else {
                    false
                }
            }
        assertTrue("enabled dialog button '$label' never appeared", found)
        target!!.click()
    }

    /** Long-presses [target] reliably using UiObject2.longClick(). */
    fun longPress(target: UiObject2) {
        device.waitForIdle(300L)
        target.longClick()
    }

    /** Scrolls vertically down until an element with exact [text] is visible. */
    fun scrollToText(
        text: String,
        maxSwipes: Int = 6,
    ): UiObject2 {
        device.wait(Until.findObject(By.text(text)), SHORT_TIMEOUT_MS)?.let { return it }
        val cx = device.displayWidth / 2
        val startY = (device.displayHeight * 3) / 4
        val endY = device.displayHeight / 4
        repeat(maxSwipes) {
            device.swipe(cx, startY, cx, endY, SCROLL_STEPS)
            device.wait(Until.findObject(By.text(text)), SCROLL_POLL_MS)?.let { return it }
        }
        val obj = device.wait(Until.findObject(By.text(text)), SHORT_TIMEOUT_MS)
        assertNotNull("expected text '$text' never appeared after scrolling", obj)
        return obj!!
    }

    /** If a system share sheet or external activity took focus, presses Back to return to the app. */
    fun dismissExternalChooserIfOpen() {
        if (device.currentPackageName != packageName) {
            device.pressBack()
            pollUntil(SHORT_TIMEOUT_MS) { device.currentPackageName == packageName }
            if (device.currentPackageName != packageName) {
                device.pressBack()
                pollUntil(SHORT_TIMEOUT_MS) { device.currentPackageName == packageName }
            }
        }
    }

    fun pollUntil(
        timeoutMs: Long,
        condition: () -> Boolean,
    ): Boolean {
        val uiAutomation = instrumentation.uiAutomation
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            uiAutomation.clearCache()
            val met =
                try {
                    condition()
                } catch (_: StaleObjectException) {
                    false
                }
            if (met) return true
            SystemClock.sleep(POLL_MS)
        }
        uiAutomation.clearCache()
        return try {
            condition()
        } catch (_: StaleObjectException) {
            false
        }
    }

    fun <T> sync(block: suspend () -> T): T {
        var result: T? = null
        var failure: Throwable? = null
        val latch = CountDownLatch(1)
        CoroutineScope(Dispatchers.Default).launch {
            try {
                result = block()
            } catch (e: Throwable) {
                failure = e
            } finally {
                latch.countDown()
            }
        }
        assertTrue("repository/datastore call timed out", latch.await(60, TimeUnit.SECONDS))
        failure?.let { throw AssertionError(it) }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private fun grantAllRequestedPermissions(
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
            } catch (ignored: SecurityException) {
                // Not a headlessly grantable permission.
            } catch (ignored: IOException) {
                // Shell pipe failed; gate assertion reports any missing permission.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(pkg)).close()
            } catch (ignored: SecurityException) {
                // Appop missing on this release.
            } catch (ignored: IOException) {
                // Shell pipe failed.
            }
        }
    }

    companion object {
        const val CONTENT_TIMEOUT_MS = 15_000L
        const val SHORT_TIMEOUT_MS = 5_000L
        const val GATE_TIMEOUT_MS = 5_000L
        const val POLL_MS = 200L
        const val SCROLL_POLL_MS = 1_000L
        const val SCROLL_STEPS = 20
        const val EDIT_TEXT_CLASS = "android.widget.EditText"
        const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        const val DECKS_TAB = "Decks"
        const val STATS_TAB = "Stats"
        const val SETTINGS_TAB = "Settings"
        const val FIXED_MOD_SECONDS = 1_700_000_000L

        /** Fixed future timestamp (2100-01-01T00:00:00Z) so reviewed fixture cards stay non-due. */
        const val FUTURE_DUE_MS = 4_102_444_800_000L
        private const val DEFAULT_REMINDER_MINUTES = 20L * 60L

        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
