package com.vayunmathur.games.voxels.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.CANCEL_LABEL
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.CREATE_FORM_TITLE
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.CREATE_WORLD_BUTTON
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.GAME_MODE_LABEL
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.MENU_SUBTITLE
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.WORLD_NAME_LABEL
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.assertOnPackage
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.clickText
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.launchMenu
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.waitText
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full e2e test: launches the app, grants every requested permission, and
 * asserts it lands on the world menu rather than sitting on a permission screen.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {
    @Test
    fun launch_grantsPermissions_showsWorldMenu() {
        val device = launchMenu()

        // Core interaction: open the Create New World form, verify its
        // labels, then Cancel back to the menu.
        clickText(device, CREATE_WORLD_BUTTON)
        waitText(device, CREATE_FORM_TITLE)
        waitText(device, WORLD_NAME_LABEL)
        waitText(device, GAME_MODE_LABEL)
        clickText(device, CANCEL_LABEL)
        waitText(device, MENU_SUBTITLE)
        assertOnPackage(device)
    }
}
