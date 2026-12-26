package com.vayunmathur.games.voxels.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import com.vayunmathur.games.voxels.data.GameSettingsStore
import com.vayunmathur.games.voxels.data.WorldMode
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.ATTUNED_HEADER
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.AWARDS_TAB
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.BLESSINGS_TAB
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.CATALOG_NATURAL
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.CHARMS_HELD_HEADER
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.CLOSE_LABEL
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.CRAFTING_TAB
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.CRAFTING_TABLE_HEADER
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.CRAFT_BUTTON
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.DOWN_LABEL
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.EQUIPPED_ARMOR_HEADER
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.FIXED_TIME_BASE_MS
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.FLY_LABEL
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.HELMET_EMPTY
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.HOTBAR_SLOT_1_PREFIX
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.INVENTORY_HINT
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.INVENTORY_TAB
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.JUMP_LABEL
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.LAND_LABEL
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.LOADING_BUILDING
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.LOADING_GENERATING
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.MENU_SUBTITLE
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.OPEN_INVENTORY_DESC
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.OUTFIT_TAB
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.PAUSED_TITLE
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.PAUSE_MENU_DESC
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.RESUME_BUTTON
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.RUST_MISSING_TEXT
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.SAVE_QUIT_BUTTON
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.SETTINGS_DESC
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.SETTINGS_DONE
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.SETTINGS_HUD_SCALE
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.SETTINGS_INVERT_Y
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.SETTINGS_LOOK_SENSITIVITY
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.SETTINGS_MUSIC_VOLUME
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.SETTINGS_SFX_VOLUME
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.SETTINGS_SHOW_DEBUG
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.SETTINGS_STICK_LOOK
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.SETTINGS_TITLE
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.SNEAKING_LABEL
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.SNEAK_LABEL
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.UP_LABEL
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.USE_LABEL
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.assertOnPackage
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.clickDesc
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.clickText
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.findOrScrollToText
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.launchMenu
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.quitGameToMenu
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.resetAppState
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.seedLocalWorld
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.targetContext
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.waitDesc
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.waitDescContains
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.waitForHudInteractive
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.waitGoneText
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.waitText
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.waitUntil
import com.vayunmathur.games.voxels.util.VoxelsNative
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E coverage for safe world launch smoke (`MainActivity`), the Pause menu,
 * in-game `SettingsSheet` (`Route.Settings`), Creative vs. Survival HUD state,
 * and `InventoryOverlay` tabs when the native library is available.
 *
 * Designed to run reliably without hardware GPU on headless `Medium_Phone`:
 * - When `VoxelsNative.isAvailable` is false, `MainActivity` displays its
 *   fallback notice and full interactive Compose HUD + `SettingsSheet` + Pause
 *   menu immediately with zero Vulkan calls.
 * - When `VoxelsNative.isAvailable` is true with SwiftShader/Vulkan, the
 *   loading overlay clears and HUD, Settings, and Inventory overlays are all
 *   exercised; if Vulkan fails to initialize on a GPU-less host, the Pause
 *   menu (drawn above `LoadingOverlay`) is still verified end-to-end.
 */
@RunWith(AndroidJUnit4::class)
class GameSmokeAndSettingsE2eTest {
    @Before
    fun setUp() {
        resetAppState()
    }

    @After
    fun tearDown() {
        resetAppState()
    }

    @Test
    fun launchSeededWorld_pauseResumeAndSaveQuit_updatesRecencyOrder() {
        seedLocalWorld(OLDER_WORLD, OLDER_SEED, FIXED_TIME_BASE_MS + 1_000L, WorldMode.CREATIVE)
        seedLocalWorld(NEWER_WORLD, NEWER_SEED, FIXED_TIME_BASE_MS + 2_000L, WorldMode.CREATIVE)

        val device = launchMenu()
        val newerBefore = waitText(device, NEWER_WORLD)
        val olderBefore = waitText(device, OLDER_WORLD)
        assertTrue(
            "Newer Ridge should initially sit above Older Basin",
            newerBefore.visibleBounds.top < olderBefore.visibleBounds.top,
        )

        // Launch the older world safely via its Play button.
        clickDesc(device, "Play $OLDER_WORLD")
        assertTrue("menu did not close on Play", waitGoneText(device, MENU_SUBTITLE))
        assertOnPackage(device)

        val hudInteractive = waitForHudInteractive(device)
        if (!VoxelsNative.isAvailable) {
            waitText(device, RUST_MISSING_TEXT)
        } else if (!hudInteractive) {
            assertLoadingOverlayVisible(device)
        }

        // Open Pause menu via hardware Back and Resume back into the game.
        device.pressBack()
        waitText(device, PAUSED_TITLE)
        waitText(device, RESUME_BUTTON)
        waitText(device, SAVE_QUIT_BUTTON)

        clickText(device, RESUME_BUTTON)
        assertTrue("Pause menu did not dismiss on Resume", waitGoneText(device, PAUSED_TITLE))
        assertNull("Resume should stay in game, not return to menu", device.findObject(By.text(MENU_SUBTITLE)))
        assertOnPackage(device)

        // Re-open Pause menu (via HUD button when uncovered, else Back) and Save & Quit.
        if (hudInteractive) {
            clickDesc(device, PAUSE_MENU_DESC)
            waitText(device, PAUSED_TITLE)
        }
        quitGameToMenu(device)

        // Playing Older Basin updated lastPlayed, so it now floats above Newer Ridge.
        assertTrue(
            "played world did not float to top after Save & Quit",
            waitUntil {
                val olderAfter = device.findObject(By.text(OLDER_WORLD))
                val newerAfter = device.findObject(By.text(NEWER_WORLD))
                olderAfter != null &&
                    newerAfter != null &&
                    olderAfter.visibleBounds.top < newerAfter.visibleBounds.top
            },
        )
        assertOnPackage(device)
    }

    @Test
    fun inGameSettingsSheet_togglesPersistAndDebugOverlayUpdates() {
        seedLocalWorld(SETTINGS_WORLD, SETTINGS_SEED, FIXED_TIME_BASE_MS + 1_000L, WorldMode.CREATIVE)

        val device = launchMenu()
        clickDesc(device, "Play $SETTINGS_WORLD")
        assertTrue("menu did not close on Play", waitGoneText(device, MENU_SUBTITLE))

        val hudInteractive = waitForHudInteractive(device)
        if (hudInteractive) {
            // Open SettingsSheet from the HUD gear button (no engine gate).
            clickDesc(device, SETTINGS_DESC)
            waitText(device, SETTINGS_TITLE)
            findOrScrollToText(device, SETTINGS_LOOK_SENSITIVITY)
            findOrScrollToText(device, SETTINGS_INVERT_Y)
            findOrScrollToText(device, SETTINGS_STICK_LOOK)
            findOrScrollToText(device, SETTINGS_MUSIC_VOLUME)
            findOrScrollToText(device, SETTINGS_SFX_VOLUME)
            findOrScrollToText(device, SETTINGS_HUD_SCALE)
            findOrScrollToText(device, SETTINGS_SHOW_DEBUG)
            findOrScrollToText(device, SETTINGS_DONE)

            // Toggle all three boolean preferences and close with Done.
            clickText(device, SETTINGS_INVERT_Y)
            clickText(device, SETTINGS_STICK_LOOK)
            clickText(device, SETTINGS_SHOW_DEBUG)
            clickText(device, SETTINGS_DONE)
            assertTrue("Settings sheet did not close on Done", waitGoneText(device, SETTINGS_DONE))

            assertTrue(
                "toggled GameSettings did not persist to GameSettingsStore",
                waitUntil {
                    val saved = GameSettingsStore.load(targetContext())
                    saved.invertY && saved.stickLook && saved.showDebug
                },
            )
            if (!VoxelsNative.isAvailable) {
                waitText(device, DEFAULT_DEBUG_TEXT)
            }

            // Re-open Settings, turn Show debug info back off, and dismiss with hardware Back.
            clickDesc(device, SETTINGS_DESC)
            waitText(device, SETTINGS_TITLE)
            clickText(device, SETTINGS_SHOW_DEBUG)
            device.pressBack()
            assertTrue("Settings sheet did not close on Back", waitGoneText(device, SETTINGS_DONE))
            assertNull("Back from Settings must not open Pause menu", device.findObject(By.text(PAUSED_TITLE)))
            assertTrue(
                "disabling showDebug did not persist",
                waitUntil { !GameSettingsStore.load(targetContext()).showDebug },
            )
            val savedFinal = GameSettingsStore.load(targetContext())
            assertTrue("invertY should stay persisted", savedFinal.invertY)
            assertTrue("stickLook should stay persisted", savedFinal.stickLook)
            assertFalse("showDebug should now be false", savedFinal.showDebug)
        } else {
            assertLoadingOverlayVisible(device)
        }

        quitGameToMenu(device)
        assertOnPackage(device)
    }

    @Test
    fun creativeAndSurvivalHud_reflectModeControlsAndInventoryTabs() {
        seedLocalWorld(CREATIVE_WORLD, CREATIVE_SEED, FIXED_TIME_BASE_MS + 2_000L, WorldMode.CREATIVE)
        seedLocalWorld(SURVIVAL_WORLD, SURVIVAL_SEED, FIXED_TIME_BASE_MS + 1_000L, WorldMode.SURVIVAL)

        val device = launchMenu()

        // 1. Creative world: Fly/Land, Up/Down, Sneak/Sneaking, Use, and Hotbar.
        clickDesc(device, "Play $CREATIVE_WORLD")
        assertTrue("menu did not close for Creative world", waitGoneText(device, MENU_SUBTITLE))
        if (waitForHudInteractive(device)) {
            waitText(device, FLY_LABEL)
            waitText(device, USE_LABEL)
            waitText(device, JUMP_LABEL)
            waitText(device, SNEAK_LABEL)
            waitDescContains(device, HOTBAR_SLOT_1_PREFIX)
            waitDesc(device, OPEN_INVENTORY_DESC)

            // Toggle Fly -> Land (swaps Jump/Sneak to Up/Down) and back.
            clickText(device, FLY_LABEL)
            waitText(device, LAND_LABEL)
            waitText(device, UP_LABEL)
            waitText(device, DOWN_LABEL)

            clickText(device, LAND_LABEL)
            waitText(device, FLY_LABEL)
            waitText(device, JUMP_LABEL)
            waitText(device, SNEAK_LABEL)

            // Toggle Sneak -> Sneaking -> Sneak.
            clickText(device, SNEAK_LABEL)
            waitText(device, SNEAKING_LABEL)
            clickText(device, SNEAKING_LABEL)
            waitText(device, SNEAK_LABEL)

            // InventoryOverlay is rendered only when VoxelsNative is available.
            if (VoxelsNative.isAvailable) {
                verifyCreativeInventoryTabs(device)
            }
        } else {
            assertLoadingOverlayVisible(device)
        }
        quitGameToMenu(device)

        // 2. Survival world: no Fly button, no Creative catalog.
        clickDesc(device, "Play $SURVIVAL_WORLD")
        assertTrue("menu did not close for Survival world", waitGoneText(device, MENU_SUBTITLE))
        if (waitForHudInteractive(device)) {
            waitText(device, USE_LABEL)
            waitText(device, JUMP_LABEL)
            waitText(device, SNEAK_LABEL)
            assertNull("Survival HUD must not show Fly toggle", device.findObject(By.text(FLY_LABEL)))
            if (VoxelsNative.isAvailable) {
                verifySurvivalInventoryNoCatalog(device)
            }
        } else {
            assertLoadingOverlayVisible(device)
        }
        quitGameToMenu(device)
        assertOnPackage(device)
    }

    private fun verifyCreativeInventoryTabs(device: UiDevice) {
        val openInv = device.findObject(By.desc(OPEN_INVENTORY_DESC)) ?: return
        if (openInv.visibleBounds.width() <= 0 || openInv.visibleBounds.height() <= 0) return

        openInv.click()
        waitText(device, INVENTORY_TAB)
        waitText(device, INVENTORY_HINT)
        waitText(device, CATALOG_NATURAL)

        clickText(device, CRAFTING_TAB)
        waitText(device, CRAFTING_TABLE_HEADER)
        waitText(device, CRAFT_BUTTON)

        clickText(device, BLESSINGS_TAB)
        waitText(device, ATTUNED_HEADER)
        waitText(device, CHARMS_HELD_HEADER)

        clickText(device, OUTFIT_TAB)
        waitText(device, EQUIPPED_ARMOR_HEADER)
        waitText(device, HELMET_EMPTY)

        clickText(device, AWARDS_TAB)
        clickText(device, CLOSE_LABEL)
        assertTrue("Inventory overlay did not close", waitGoneText(device, INVENTORY_TAB))
    }

    private fun verifySurvivalInventoryNoCatalog(device: UiDevice) {
        val openInv = device.findObject(By.desc(OPEN_INVENTORY_DESC)) ?: return
        if (openInv.visibleBounds.width() <= 0 || openInv.visibleBounds.height() <= 0) return

        openInv.click()
        waitText(device, INVENTORY_TAB)
        waitText(device, INVENTORY_HINT)
        assertNull("Survival inventory must not show Creative catalog", device.findObject(By.text(CATALOG_NATURAL)))
        device.pressBack()
        assertTrue("Survival inventory did not close on Back", waitGoneText(device, INVENTORY_TAB))
    }

    private fun assertLoadingOverlayVisible(device: UiDevice) {
        val generating = device.findObject(By.text(LOADING_GENERATING))
        val building = device.findObject(By.text(LOADING_BUILDING))
        assertNotNull("expected loading overlay while Vulkan is unavailable", generating ?: building)
    }

    private companion object {
        private const val OLDER_WORLD = "Older Basin"
        private const val NEWER_WORLD = "Newer Ridge"
        private const val OLDER_SEED = 10
        private const val NEWER_SEED = 20

        private const val SETTINGS_WORLD = "Settings Lab"
        private const val SETTINGS_SEED = 30

        private const val CREATIVE_WORLD = "Creative Controls"
        private const val SURVIVAL_WORLD = "Survival Controls"
        private const val CREATIVE_SEED = 40
        private const val SURVIVAL_SEED = 50

        private const val DEFAULT_DEBUG_TEXT = "Voxels Engine\nInitializing Vulkan...\nMatcha Atlas 64x64"
    }
}
