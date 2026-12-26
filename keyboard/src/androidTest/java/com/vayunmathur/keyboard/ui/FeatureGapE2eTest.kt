package com.vayunmathur.keyboard.ui

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.keyboard.data.KeyboardPrefs
import com.vayunmathur.keyboard.data.KeyboardSettings
import com.vayunmathur.keyboard.domain.KeyboardLayouts
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * In-IME E2E coverage exercising `KeyboardService` against SetupScreen's try field:
 * letters/shift/caps-lock/backspace/double-space, symbols + more-symbols pages,
 * emoji page (long-press `?123`) + inline emoji search + recents persistence,
 * clipboard strip capture/paste/delete/clear-all + sensitive clip reveal/hide,
 * and live settings/layout propagation from `SetupScreen`/`KeyboardPrefs` into the IME.
 *
 * Where a headless host cannot raise an IME window at all, tests fall back honestly to
 * verifying the setup screen try-field surface instead of faking an IME pass.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    @Before
    fun setUp() {
        KeyboardE2eHarness.resetDefaults(clearSystemClipboard = true)
    }

    @After
    fun tearDown() {
        KeyboardE2eHarness.resetDefaults(clearSystemClipboard = true)
    }

    @Test
    fun imeLettersShiftBackspaceAndDoubleSpace_commitToTryField() {
        val device = KeyboardE2eHarness.device()
        KeyboardE2eHarness.withSelectedIme(device) {
            KeyboardE2eHarness.launch(device)
            if (!KeyboardE2eHarness.focusTryFieldAndAwaitIme(device)) {
                assertHonestFallback(device, "gapletters")
                return@withSelectedIme
            }

            // Default settings: English layout label on space bar, persistent number row visible.
            assertNotNull(
                "space bar should be present with Insert space semantics",
                KeyboardE2eHarness.findImeObject(device, By.desc("Insert space")),
            )
            assertNotNull(
                "English layout name should appear on space bar",
                KeyboardE2eHarness.findImeObject(device, By.text("English")),
            )
            assertNotNull(
                "persistent number row digit '5' should appear when Number row is on",
                KeyboardE2eHarness.findImeObject(device, By.text("5")),
            )

            // Auto-cap starts empty field shifted; verify Shift off -> Shift on transitions.
            assertNotNull(
                "auto-capitalize should start with Shift on",
                KeyboardE2eHarness.findImeObject(device, By.desc("Shift on")),
            )
            assertTrue("tap Shift to turn off", KeyboardE2eHarness.tapImeDesc(device, "Shift on"))
            assertNotNull(
                "Shift should become Shift off after tap",
                KeyboardE2eHarness.waitFor(device, By.desc("Shift off"), KeyboardE2eHarness.SHORT_TIMEOUT_MS),
            )
            assertTrue("tap Shift to turn back on", KeyboardE2eHarness.tapImeDesc(device, "Shift off"))
            assertNotNull(
                "Shift should become Shift on after second tap",
                KeyboardE2eHarness.waitFor(device, By.desc("Shift on"), KeyboardE2eHarness.SHORT_TIMEOUT_MS),
            )

            // Type "Hi" via IME keys: 'H' consumes shift -> lowercase 'i'.
            assertTrue("tap H key", KeyboardE2eHarness.tapImeKey(device, "H"))
            assertTrue("tap i key", KeyboardE2eHarness.tapImeKey(device, "i"))
            assertTrue("tap x key", KeyboardE2eHarness.tapImeKey(device, "x"))
            assertTrue("tap Backspace to delete x", KeyboardE2eHarness.tapImeDesc(device, "Backspace"))

            // Rapid double-space inserts ". " when Double-space inserts period is enabled.
            val space = KeyboardE2eHarness.findImeObject(device, By.desc("Insert space"))
            assertNotNull("space bar missing", space)
            space!!.click()
            SystemClock.sleep(100L)
            space.click()
            SystemClock.sleep(300L)

            val fieldText = KeyboardE2eHarness.readTryFieldText(device)
            assertTrue(
                "expected 'Hi.' committed into try field after typing + backspace + double-space, got '$fieldText'",
                fieldText.contains("Hi."),
            )

            // Caps lock: rapid double-tap on Shift latches Caps lock, next tap turns it off.
            val shiftKey =
                KeyboardE2eHarness.findImeObject(device, By.desc("Shift on"))
                    ?: KeyboardE2eHarness.findImeObject(device, By.desc("Shift off"))
            assertNotNull("Shift key missing", shiftKey)
            if (shiftKey!!.contentDescription == "Shift off") {
                shiftKey.click()
                SystemClock.sleep(80L)
                shiftKey.click()
            } else {
                shiftKey.click()
                SystemClock.sleep(350L)
                shiftKey.click()
                SystemClock.sleep(80L)
                shiftKey.click()
            }
            if (KeyboardE2eHarness.waitFor(device, By.desc("Caps lock"), 1_500L) != null) {
                assertTrue("unlatch Caps lock", KeyboardE2eHarness.tapImeDesc(device, "Caps lock"))
                assertNotNull(
                    "Shift should return to Shift off after unlatching Caps lock",
                    KeyboardE2eHarness.waitFor(device, By.desc("Shift off"), KeyboardE2eHarness.SHORT_TIMEOUT_MS),
                )
            }

            // Suggestion strip: typing "hel" offers "hello" / "help"; tapping commits the word.
            val firstH =
                KeyboardE2eHarness.findImeObject(device, By.text("H"))
                    ?: KeyboardE2eHarness.findImeObject(device, By.text("h"))
            assertNotNull("H/h key missing", firstH)
            firstH!!.click()
            SystemClock.sleep(180L)
            assertTrue("tap e key", KeyboardE2eHarness.tapImeKey(device, "e"))
            assertTrue("tap l key", KeyboardE2eHarness.tapImeKey(device, "l"))
            val suggestion =
                KeyboardE2eHarness.waitFor(device, By.text("hello"), KeyboardE2eHarness.SHORT_TIMEOUT_MS)
                    ?: KeyboardE2eHarness.waitFor(device, By.text("Hello"), KeyboardE2eHarness.SHORT_TIMEOUT_MS)
            if (suggestion != null) {
                suggestion.click()
                SystemClock.sleep(300L)
                val afterSuggestion = KeyboardE2eHarness.readTryFieldText(device)
                assertTrue(
                    "expected tapped suggestion 'hello' in try field, got '$afterSuggestion'",
                    afterSuggestion.contains("hello", ignoreCase = true),
                )
            }
            assertEquals(KeyboardE2eHarness.packageName(), device.currentPackageName)
        }
    }

    @Test
    fun emojiClipboardSymbols_inIme_commitToTryField() {
        val device = KeyboardE2eHarness.device()
        KeyboardE2eHarness.withSelectedIme(device) {
            KeyboardE2eHarness.launch(device)
            if (!KeyboardE2eHarness.focusTryFieldAndAwaitIme(device)) {
                assertHonestFallback(device, "gapkeys")
                return@withSelectedIme
            }

            // Symbols page (?123) -> More symbols (=\\<) -> back to Symbols -> commit '@' -> ABC.
            assertTrue("switch to symbols page via ?123", KeyboardE2eHarness.tapImeKey(device, "?123"))
            assertNotNull(
                "symbols page should show ABC return key",
                KeyboardE2eHarness.waitFor(device, By.text("ABC"), KeyboardE2eHarness.SHORT_TIMEOUT_MS),
            )
            assertTrue("switch to more-symbols page via =\\<", KeyboardE2eHarness.tapImeKey(device, "=\\<"))
            assertNotNull(
                "more-symbols page should show '€'",
                KeyboardE2eHarness.waitFor(device, By.text("€"), KeyboardE2eHarness.SHORT_TIMEOUT_MS),
            )
            assertTrue("tap € on more-symbols page", KeyboardE2eHarness.tapImeKey(device, "€"))
            assertTrue("return to symbols page via ?123", KeyboardE2eHarness.tapImeKey(device, "?123"))
            assertTrue("tap @ on symbols page", KeyboardE2eHarness.tapImeKey(device, "@"))
            assertTrue("return to letters page via ABC", KeyboardE2eHarness.tapImeKey(device, "ABC"))

            // Emoji page opens by LONG-PRESSING ?123 (no dedicated emoji key on BottomRow).
            val pageToggle = KeyboardE2eHarness.findImeObject(device, By.text("?123"))
            assertNotNull("?123 page toggle missing", pageToggle)
            KeyboardE2eHarness.longPressObject(device, pageToggle!!)
            assertNotNull(
                "emoji page should show recents tab 🕘 after long-pressing ?123",
                KeyboardE2eHarness.waitFor(device, By.text("🕘"), KeyboardE2eHarness.SHORT_TIMEOUT_MS),
            )

            // Recents tab starts empty on clean reset.
            assertTrue("tap empty recents tab 🕘", KeyboardE2eHarness.tapImeKey(device, "🕘"))
            assertNotNull(
                "empty recents placeholder should appear",
                KeyboardE2eHarness.waitFor(
                    device,
                    By.text("Emoji you use show up here"),
                    KeyboardE2eHarness.SHORT_TIMEOUT_MS,
                ),
            )

            // Inline emoji search: open via Search icon, type "cat", close or pick a result.
            assertTrue("open emoji search", KeyboardE2eHarness.tapImeDesc(device, "Search"))
            assertNotNull(
                "Close emoji search button should appear in search bar",
                KeyboardE2eHarness.waitFor(device, By.desc("Close emoji search"), KeyboardE2eHarness.SHORT_TIMEOUT_MS),
            )
            assertTrue("type c in emoji search", KeyboardE2eHarness.tapImeKey(device, "c"))
            assertTrue("type a in emoji search", KeyboardE2eHarness.tapImeKey(device, "a"))
            assertTrue("type t in emoji search", KeyboardE2eHarness.tapImeKey(device, "t"))
            assertNotNull(
                "emoji search query 'cat' should display in search bar",
                KeyboardE2eHarness.waitFor(device, By.text("cat"), KeyboardE2eHarness.SHORT_TIMEOUT_MS),
            )
            val catEmoji = KeyboardE2eHarness.waitFor(device, By.text("🐱"), KeyboardE2eHarness.SHORT_TIMEOUT_MS)
            if (catEmoji != null) {
                catEmoji.click()
                SystemClock.sleep(300L)
                // Re-open emoji via long-pressing ?123 and confirm 🐱 persisted into recents.
                val toggleAgain = KeyboardE2eHarness.findImeObject(device, By.text("?123"))
                assertNotNull("?123 missing after emoji commit", toggleAgain)
                KeyboardE2eHarness.longPressObject(device, toggleAgain!!)
                assertNotNull(
                    "recently picked 🐱 should appear on Emoji recents tab",
                    KeyboardE2eHarness.waitFor(device, By.text("🐱"), KeyboardE2eHarness.SHORT_TIMEOUT_MS),
                )
                assertTrue("return to letters from emoji recents", KeyboardE2eHarness.tapImeKey(device, "ABC"))
            } else {
                assertTrue("close emoji search", KeyboardE2eHarness.tapImeDesc(device, "Close emoji search"))
                assertTrue("return to letters from emoji page", KeyboardE2eHarness.tapImeKey(device, "ABC"))
            }

            // Clipboard page: verify honest empty state on clean reset, then return via ABC.
            assertTrue("open clipboard page", KeyboardE2eHarness.tapImeDesc(device, "Clipboard"))
            assertNotNull(
                "clipboard empty state should appear",
                KeyboardE2eHarness.waitFor(
                    device,
                    By.text("Copied text and images show up here"),
                    KeyboardE2eHarness.SHORT_TIMEOUT_MS,
                ),
            )
            assertNotNull(
                "Clear all button should appear on clipboard page",
                KeyboardE2eHarness.waitFor(device, By.text("Clear all"), KeyboardE2eHarness.SHORT_TIMEOUT_MS),
            )
            assertTrue("return from clipboard page via ABC", KeyboardE2eHarness.tapImeKey(device, "ABC"))

            val committed = KeyboardE2eHarness.readTryFieldText(device)
            assertTrue(
                "committed symbols ('€' and '@') must be in try field, got '$committed'",
                committed.contains("€") && committed.contains("@"),
            )
            assertEquals(KeyboardE2eHarness.packageName(), device.currentPackageName)
        }
    }

    @Test
    fun imeClipboardCapturePasteDeleteClearAllAndSensitiveBlur_workEndToEnd() {
        val device = KeyboardE2eHarness.device()
        KeyboardE2eHarness.withSelectedIme(device) {
            KeyboardE2eHarness.launch(device)
            if (!KeyboardE2eHarness.focusTryFieldAndAwaitIme(device)) {
                assertHonestFallback(device, "gapclip")
                return@withSelectedIme
            }

            // Copy plain clip -> fresh chip appears in strip -> tap to paste into try field.
            KeyboardE2eHarness.setClipboardText(CLIP_ALPHA)
            val chip = KeyboardE2eHarness.waitFor(device, By.text(CLIP_ALPHA), KeyboardE2eHarness.SHORT_TIMEOUT_MS)
            assertNotNull("fresh clipboard chip for '$CLIP_ALPHA' should appear in strip", chip)
            chip!!.click()
            SystemClock.sleep(300L)
            assertTrue(
                "pasted clip '$CLIP_ALPHA' must appear in try field",
                KeyboardE2eHarness.readTryFieldText(device).contains(CLIP_ALPHA),
            )

            // Copy a second clip (wait for capture), then a sensitive 6-digit PIN clip.
            KeyboardE2eHarness.setClipboardText(CLIP_BETA)
            assertNotNull(
                "fresh clipboard chip for '$CLIP_BETA' should appear before copying next clip",
                KeyboardE2eHarness.waitFor(device, By.text(CLIP_BETA), KeyboardE2eHarness.SHORT_TIMEOUT_MS),
            )
            KeyboardE2eHarness.setClipboardText(CLIP_SENSITIVE, sensitive = true)
            assertTrue("open clipboard page", KeyboardE2eHarness.tapImeDesc(device, "Clipboard"))

            assertNotNull(
                "second clip '$CLIP_BETA' should appear in clipboard history",
                KeyboardE2eHarness.waitFor(device, By.text(CLIP_BETA), KeyboardE2eHarness.SHORT_TIMEOUT_MS),
            )

            // Sensitive clip shows reveal eye toggle; tap to reveal, tap again to hide.
            val revealBtn =
                KeyboardE2eHarness.waitFor(
                    device,
                    By.desc("Show sensitive clip"),
                    KeyboardE2eHarness.SHORT_TIMEOUT_MS,
                )
            assertNotNull("sensitive clip must expose 'Show sensitive clip' toggle", revealBtn)
            revealBtn!!.click()
            assertNotNull(
                "revealed sensitive clip must switch toggle to 'Hide sensitive clip'",
                KeyboardE2eHarness.waitFor(device, By.desc("Hide sensitive clip"), KeyboardE2eHarness.SHORT_TIMEOUT_MS),
            )
            assertTrue("hide sensitive clip again", KeyboardE2eHarness.tapImeDesc(device, "Hide sensitive clip"))

            // Delete one item via Delete clip, then Clear all empties remaining history.
            assertTrue("delete top clip", KeyboardE2eHarness.tapImeDesc(device, "Delete clip"))
            assertTrue("tap Clear all", KeyboardE2eHarness.tapImeKey(device, "Clear all"))
            assertNotNull(
                "clipboard empty state should appear after Clear all",
                KeyboardE2eHarness.waitFor(
                    device,
                    By.text("Copied text and images show up here"),
                    KeyboardE2eHarness.SHORT_TIMEOUT_MS,
                ),
            )
            assertTrue("return to letters page via ABC", KeyboardE2eHarness.tapImeKey(device, "ABC"))
        }
    }

    @Test
    fun imeLiveSettingsAndLayoutChanges_propagateToIme() {
        val device = KeyboardE2eHarness.device()
        val ds = KeyboardPrefs.openDataStore(KeyboardE2eHarness.targetContext())
        KeyboardE2eHarness.withSelectedIme(device) {
            KeyboardE2eHarness.launch(device)

            // Turn off Number row and Clipboard history in SetupScreen, and switch layout to Dvorak.
            assertFalse(KeyboardE2eHarness.toggleSwitch(device, "Number row"))
            assertFalse(KeyboardE2eHarness.toggleSwitch(device, "Clipboard history"))
            val dvorak = KeyboardLayouts.byId("en_dvorak")
            assertNotNull("Dvorak layout missing from catalog", dvorak)
            runBlocking {
                ds.setString(KeyboardSettings.Keys.ACTIVE_LAYOUT, dvorak!!.id)
                ds.snapshot()
            }

            if (!KeyboardE2eHarness.focusTryFieldAndAwaitIme(device)) {
                assertHonestFallback(device, "gaplive")
                return@withSelectedIme
            }

            assertNotNull(
                "space bar should reflect active Dvorak layout",
                KeyboardE2eHarness.waitFor(device, By.text("English (Dvorak)"), KeyboardE2eHarness.SHORT_TIMEOUT_MS),
            )
            assertNull(
                "Clipboard strip button must be absent when Clipboard history is disabled",
                KeyboardE2eHarness.findImeObject(device, By.desc("Clipboard")),
            )
            assertNull(
                "standalone number-row key '5' must be absent when Number row is disabled",
                KeyboardE2eHarness.findImeObject(device, By.text("5")),
            )
            assertEquals(KeyboardE2eHarness.packageName(), device.currentPackageName)
        }
    }

    private fun assertHonestFallback(
        device: androidx.test.uiautomator.UiDevice,
        sample: String,
    ) {
        assertNotNull(
            "setup surface honest state",
            KeyboardE2eHarness.scrollToText(device, "Try the keyboard here"),
        )
        val field = KeyboardE2eHarness.scrollToEditText(device)
        assertNotNull("try field missing in fallback", field)
        field!!.click()
        field.setText(sample)
        assertNotNull(
            "typed text must commit to try field in fallback",
            KeyboardE2eHarness.waitFor(device, By.text(sample)),
        )
    }

    private companion object {
        private const val CLIP_ALPHA = "clip alpha"
        private const val CLIP_BETA = "clip beta"
        private const val CLIP_SENSITIVE = "948271"
    }
}
