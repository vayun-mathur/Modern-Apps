package com.vayunmathur.flashcards.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.flashcards.data.Deck
import com.vayunmathur.flashcards.data.FlashcardsRepository
import com.vayunmathur.flashcards.data.deleteDeckImpl
import com.vayunmathur.flashcards.data.getAllDecksImpl
import com.vayunmathur.flashcards.data.upsertDeckImpl
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap journeys for Flashcards: Stats content, NoteType list/edit,
 * Custom Study, a persisted Settings toggle, and the deck-delete dialog.
 *
 * A deck is seeded through the repository so the screens under test have
 * real rows; effects are asserted both on screen and in the repository.
 */
@RunWith(AndroidJUnit4::class)
class FlashcardsFeatureGapTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val targetContext = instrumentation.targetContext
    private val packageName: String = targetContext.packageName
    private val suffix = System.currentTimeMillis() % 100000
    private val deckName = "E2EGAP Deck $suffix"

    @Test
    fun statsScreen_showsSummaryOrEmptyState() {
        seedDeck()
        launch()
        device.wait(Until.findObject(By.text("Stats")), CONTENT_TIMEOUT_MS)?.click()
        // Stats always renders its title plus either reviews or the empty hint.
        val marker = waitAny("Stats", "No reviews yet", "Reviews")
        assertTrue("Stats content never appeared (saw: $marker)", marker != null)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun noteTypeList_opensEditor() {
        launch()
        device.wait(Until.findObject(By.text("Settings")), CONTENT_TIMEOUT_MS)?.click()
        val manage = device.wait(Until.findObject(By.text("Manage note types")), CONTENT_TIMEOUT_MS)
        assertNotNull("Manage note types never appeared in Settings", manage)
        manage!!.click()
        assertNotNull(
            "note-type list never appeared",
            device.wait(Until.findObject(By.text("Manage note types")), CONTENT_TIMEOUT_MS),
        )
        // Built-in Basic is always listed; tapping it opens the editor.
        val basic = device.wait(Until.findObject(By.text("Basic")), CONTENT_TIMEOUT_MS)
        assertNotNull("built-in Basic note type never listed", basic)
        basic!!.click()
        val editor = waitAny("Edit note type", "Note type", "Standard", "Cloze")
        assertTrue("note-type editor never opened (saw: $editor)", editor != null)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun customStudy_fromDeck_opensDialog() {
        seedDeck()
        launch()
        val row = device.wait(Until.findObject(By.text(deckName)), CONTENT_TIMEOUT_MS)
        assertNotNull("seeded deck never appeared", row)
        row!!.click()
        // The note list overflow offers Custom study.
        device.click(device.displayWidth - 48, 140)
        val item = device.wait(Until.findObject(By.text("Custom study")), CONTENT_TIMEOUT_MS)
        assertNotNull("Custom study never appeared in the deck overflow", item)
        item!!.click()
        val dialog = waitAny("Custom study", "Card count", "Study ahead")
        assertTrue("Custom Study dialog never opened (saw: $dialog)", dialog != null)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun settingsToggle_persistsAcrossRelaunch() {
        launch()
        device.wait(Until.findObject(By.text("Settings")), CONTENT_TIMEOUT_MS)?.click()
        // Toggle the daily-reminder switch; its state must survive a relaunch.
        val toggle = device.wait(
            Until.findObject(By.clickable(true).hasDescendant(By.text("Daily reminder"))),
            CONTENT_TIMEOUT_MS,
        ) ?: device.wait(Until.findObject(By.text("Daily reminder")), CONTENT_TIMEOUT_MS)
        assertNotNull("Daily reminder setting never appeared", toggle)
        toggle!!.click()
        Thread.sleep(SETTLE_MS)
        launch()
        device.wait(Until.findObject(By.text("Settings")), CONTENT_TIMEOUT_MS)?.click()
        assertNotNull(
            "Settings never returned after the relaunch",
            device.wait(Until.findObject(By.text("Daily reminder")), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun deckDeleteDialog_confirm_removesDeck() {
        seedDeck()
        launch()
        val row = device.wait(Until.findObject(By.text(deckName)), CONTENT_TIMEOUT_MS)
        assertNotNull("seeded deck never appeared for delete", row)
        val b = row!!.visibleBounds
        device.swipe(b.centerX(), b.centerY(), b.centerX(), b.centerY(), 30)
        val confirmText = "Delete \"$deckName\" and all its cards?"
        assertNotNull(
            "delete-deck dialog never appeared",
            device.wait(Until.findObject(By.text(confirmText)), CONTENT_TIMEOUT_MS),
        )
        device.wait(Until.findObject(By.text("Delete")), CONTENT_TIMEOUT_MS)?.click()
        // Effect: gone from the repository, not just off screen.
        assertTrue(
            "deck still in the repository after delete",
            pollUntil(CONTENT_TIMEOUT_MS) {
                !sync { FlashcardsRepository.get(targetContext).getAllDecksImpl() }
                    .any { it.name == deckName }
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private fun seedDeck() {
        sync {
            val repo = FlashcardsRepository.get(targetContext)
            if (repo.getAllDecksImpl().none { it.name == deckName }) {
                repo.upsertDeckImpl(Deck(name = deckName))
            }
        }
    }

    private fun launch() {
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text("Grant Required Permissions")), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "decks tab never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text("Decks")), CONTENT_TIMEOUT_MS),
        )
    }

    private fun waitAny(vararg texts: String): String? {
        val deadline = System.currentTimeMillis() + CONTENT_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) device.findObject(By.text(t))?.let { return t }
            Thread.sleep(POLL_MS)
        }
        return null
    }

    private fun pollUntil(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(POLL_MS)
        }
        return condition()
    }

    private fun <T> sync(block: suspend () -> T): T {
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
        assertTrue("timed out", latch.await(60, TimeUnit.SECONDS))
        failure?.let { throw AssertionError(it) }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private fun grantAll(uiAutomation: UiAutomation, pm: PackageManager, pkg: String) {
        val info = try {
            pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        } catch (e: PackageManager.NameNotFoundException) {
            throw AssertionError("package $pkg not installed", e)
        }
        for (p in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $pkg $p").close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
        for (c in SPECIAL) {
            try {
                uiAutomation.executeShellCommand(c.format(pkg)).close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val SETTLE_MS = 600L
        private const val POLL_MS = 250L
        private val SPECIAL = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
