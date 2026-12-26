package com.vayunmathur.games.voxels.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.CREATE_PLAY_BUTTON
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.DELETE_LABEL
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.MENU_SUBTITLE
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.assertOnPackage
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.clickText
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.launchMenu
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.openCreateWorldForm
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.pollObject
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.quitGameToMenu
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.sortedEditTexts
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.waitGoneText
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.waitText
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Effect test for Voxels: creating a world must have a durable effect — the
 * world is entered, and after quitting back to the menu the same fixed-name
 * world is listed there (device-level save through WorldManager, not a
 * transient form state).
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveEffectE2eTest {
    @Test
    fun createWorld_entersGame_worldListedAfterQuit() {
        val device = launchMenu()
        openCreateWorldForm(device)

        val fields = sortedEditTexts(device)
        assertTrue("create form has no text fields", fields.isNotEmpty())
        fields[0].setText(WORLD_NAME)
        if (fields.size > 1) fields[1].setText(WORLD_SEED)

        clickText(device, CREATE_PLAY_BUTTON)

        // Entered the world: the menu and its form are gone, same package in front.
        assertTrue(
            "world menu still showing after Create & Play; the world never opened",
            waitGoneText(device, MENU_SUBTITLE),
        )
        assertOnPackage(device)

        quitGameToMenu(device)

        // Durable effect: the created world is listed by name in the menu.
        waitText(device, WORLD_NAME)
        waitText(device, MENU_SUBTITLE)

        deleteCreatedWorld(device)
        assertOnPackage(device)
    }

    /** Delete only the world this test created, via its own menu delete flow. */
    private fun deleteCreatedWorld(device: UiDevice) {
        val delete =
            pollObject(
                device,
                By.pkg(VoxelsE2eHarness.packageName()).desc("$DELETE_DESC_PREFIX$WORLD_NAME"),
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
        private const val WORLD_NAME = "E2E Meadow 7"
        private const val WORLD_SEED = "7"
    }
}
