package com.vayunmathur.games.voxels.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.CANCEL_LABEL
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.CREATE_PLAY_BUTTON
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.CREATIVE_HINT
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.CREATIVE_LABEL
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.DELETE_LABEL
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.GAME_MODE_LABEL
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.INVENTORY_HINT
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.INVENTORY_TAB
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.LOADING_BUILDING
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.LOADING_GENERATING
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.MENU_SUBTITLE
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.OPEN_INVENTORY_DESC
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.RUST_MISSING_TEXT
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.SURVIVAL_HINT
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.SURVIVAL_LABEL
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.assertOnPackage
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.clearA11yCache
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.clickDesc
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.clickText
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.launchMenu
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.openCreateWorldForm
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.pollObject
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.quitGameToMenu
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.sortedEditTexts
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.waitForHudInteractive
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.waitGoneText
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.waitText
import com.vayunmathur.games.voxels.util.VoxelsNative
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e for games/voxels: CreateWorld game modes and opening the
 * Inventory inside a live world.
 *
 * Honest-only notes (custom-canvas game): the world itself is a Vulkan
 * surface with no accessibility semantics, so nothing here asserts blocks,
 * terrain, position, or that a mode changed engine behaviour. The world
 * list row (MenuScreens WorldRow) prints only the world name and its
 * seed/last-played line — it never prints the mode — so "created with mode"
 * cannot be asserted from the list. What is observable, and asserted, is:
 * the mode picker chrome (selecting Survival swaps the hint to
 * "Mine, craft, and trade. No flying."), that Create & Play leaves the menu
 * into the game, and that after Save & Quit the created world is listed by
 * its fixed name. Inventory is asserted only by its Compose chrome (the
 * "Inventory" tab and the drag hint); its rendering needs the native engine,
 * so without VoxelsNative the overlay honestly never appears.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    @Test
    fun createWorld_survivalMode_launchesAndWorldIsListed() {
        val device = launchMenu()
        openCreateWorldForm(device)

        val fields = sortedEditTexts(device)
        assertTrue("create form has no text fields", fields.isNotEmpty())
        fields[0].click()
        fields[0].setText(SURVIVAL_WORLD_NAME)
        if (fields.size > 1) {
            fields[1].click()
            fields[1].setText(WORLD_SEED)
        }

        // Mode picker: Survival is a real mode choice (WorldMode.SURVIVAL);
        // selecting it swaps the mode hint — the observable mode state.
        clickText(device, SURVIVAL_LABEL)
        waitText(device, SURVIVAL_HINT)

        clickText(device, CREATE_PLAY_BUTTON)
        assertTrue(
            "world menu still showing after Create & Play; the world never opened",
            waitGoneText(device, MENU_SUBTITLE),
        )
        assertOnPackage(device)

        quitGameToMenu(device)
        waitText(device, SURVIVAL_WORLD_NAME)
        deleteWorld(device, SURVIVAL_WORLD_NAME)
        assertOnPackage(device)
    }

    @Test
    fun createWorld_creativeMode_isPreselected() {
        val device = launchMenu()
        openCreateWorldForm(device)

        // Creative is preselected (MenuScreens: "it's how every world played
        // before modes existed"), so its hint shows before any tap.
        waitText(device, GAME_MODE_LABEL)
        waitText(device, CREATIVE_LABEL)
        waitText(device, CREATIVE_HINT)

        // Back out without creating: Cancel returns to the world menu and
        // no world with a fixed test name was created by this test.
        clickText(device, CANCEL_LABEL)
        waitText(device, MENU_SUBTITLE)
        assertNull(
            "creative preselect check created a world unexpectedly",
            device.findObject(By.text(SURVIVAL_WORLD_NAME)),
        )
        assertOnPackage(device)
    }

    @Test
    fun inventory_inGame_showsInventoryChrome() {
        val device = launchMenu()
        openCreateWorldForm(device)

        val fields = sortedEditTexts(device)
        assertTrue("create form has no text fields", fields.isNotEmpty())
        fields[0].click()
        fields[0].setText(INVENTORY_WORLD_NAME)
        if (fields.size > 1) {
            fields[1].click()
            fields[1].setText(WORLD_SEED)
        }
        // Creative stays preselected: the creative inventory catalog is the
        // fullest chrome this overlay offers.
        clickText(device, CREATE_PLAY_BUTTON)
        assertTrue(
            "world menu still showing after Create & Play; the world never opened",
            waitGoneText(device, MENU_SUBTITLE),
        )

        val hudInteractive = waitForHudInteractive(device)
        if (!VoxelsNative.isAvailable) {
            waitText(device, RUST_MISSING_TEXT)
        } else if (hudInteractive) {
            clickDesc(device, OPEN_INVENTORY_DESC)
            waitText(device, INVENTORY_TAB)
            waitText(device, INVENTORY_HINT)
            device.pressBack()
            assertTrue("inventory overlay did not close on Back", waitGoneText(device, INVENTORY_TAB))
        } else {
            clearA11yCache()
            val generating = device.findObject(By.text(LOADING_GENERATING))
            val building = device.findObject(By.text(LOADING_BUILDING))
            assertNotNull("expected loading overlay while Vulkan is unavailable", generating ?: building)
        }
        quitGameToMenu(device)
        deleteWorld(device, INVENTORY_WORLD_NAME)
        assertOnPackage(device)
    }

    /** Delete only the named world this test created, via its menu row. */
    private fun deleteWorld(
        device: UiDevice,
        name: String,
    ) {
        val delete =
            pollObject(
                device,
                By.pkg(VoxelsE2eHarness.packageName()).desc("$DELETE_DESC_PREFIX$name"),
                VoxelsE2eHarness.SHORT_TIMEOUT_MS,
            ) ?: return
        val b = delete.visibleBounds
        device.click(b.centerX(), b.centerY())
        pollObject(device, By.text(DELETE_LABEL), VoxelsE2eHarness.SHORT_TIMEOUT_MS)?.let { confirm ->
            val cb = confirm.visibleBounds
            device.click(cb.centerX(), cb.centerY())
        }
        device.waitForIdle()
    }

    private companion object {
        private const val DELETE_DESC_PREFIX = "Delete "
        private const val SURVIVAL_WORLD_NAME = "Feature Gap Survival"
        private const val INVENTORY_WORLD_NAME = "Feature Gap Inventory"
        private const val WORLD_SEED = "42"
    }
}
