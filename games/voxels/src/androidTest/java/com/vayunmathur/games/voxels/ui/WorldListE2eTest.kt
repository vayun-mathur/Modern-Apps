package com.vayunmathur.games.voxels.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.games.voxels.data.WorldMode
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.APP_NAME
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.CANCEL_LABEL
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.COPY_BUTTON
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.CREATE_WORLD_BUTTON
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.DELETE_LABEL
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.DELETE_MESSAGE
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.DEVICE_ID_LABEL
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.FIXED_TIME_BASE_MS
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.HOST_ONLINE_BUTTON
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.MENU_SUBTITLE
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.NO_ONLINE_WORLDS_TEXT
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.NO_WORLDS_TEXT
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.ONLINE_WORLDS_HEADER
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.REFRESH_BUTTON
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.assertOnPackage
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.assertWorldAbsentOnDisk
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.assertWorldCountOnDisk
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.assertWorldExistsOnDisk
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.clickDesc
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.clickText
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.deleteDialogTitle
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.findOrScrollToText
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.isControlEnabled
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.launchMenu
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.resetAppState
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.seedLocalWorld
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.waitDesc
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.waitGoneText
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.waitText
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.waitTextContains
import org.junit.After
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E coverage for the Voxels world list (`Route.Worlds` / `MenuScreen`):
 * empty state, deterministic seeded local worlds (names, seeds, recency order,
 * row action buttons), and permanent delete confirmation (Cancel, Back, Confirm).
 *
 * Note: `:games:voxels` exposes Play and Delete on local world rows (and Share
 * on owned online worlds); there is no Rename World action or dialog in the app.
 */
@RunWith(AndroidJUnit4::class)
class WorldListE2eTest {
    @Before
    fun setUp() {
        resetAppState()
    }

    @After
    fun tearDown() {
        resetAppState()
    }

    @Test
    fun emptyState_showsLocalAndOnlineEmptyMessagesAndPrimaryActions() {
        val device = launchMenu()

        waitText(device, APP_NAME)
        waitText(device, MENU_SUBTITLE)
        waitText(device, NO_WORLDS_TEXT)

        findOrScrollToText(device, ONLINE_WORLDS_HEADER)
        findOrScrollToText(device, DEVICE_ID_LABEL)
        findOrScrollToText(device, COPY_BUTTON)
        findOrScrollToText(device, REFRESH_BUTTON)
        findOrScrollToText(device, NO_ONLINE_WORLDS_TEXT)

        val createButton = waitText(device, CREATE_WORLD_BUTTON)
        assertTrue("Create New World button should be enabled", isControlEnabled(createButton))
        waitText(device, HOST_ONLINE_BUTTON)
        assertWorldCountOnDisk(0)
        assertOnPackage(device)
    }

    @Test
    fun seededLocalWorlds_showsNamesSeedsRecencyOrderAndRowActions() {
        seedLocalWorld(OLD_WORLD, OLD_SEED, FIXED_TIME_BASE_MS + 1_000L, WorldMode.CREATIVE)
        seedLocalWorld(MID_WORLD, MID_SEED, FIXED_TIME_BASE_MS + 2_000L, WorldMode.SURVIVAL)
        seedLocalWorld(FRESH_WORLD, FRESH_SEED, FIXED_TIME_BASE_MS + 3_000L, WorldMode.CREATIVE)

        val device = launchMenu()

        assertNull("empty-state prompt should not appear when worlds exist", device.findObject(By.text(NO_WORLDS_TEXT)))

        val freshNode = waitText(device, FRESH_WORLD)
        val midNode = waitText(device, MID_WORLD)
        val oldNode = waitText(device, OLD_WORLD)

        assertTrue(
            "most recently played world should appear above middle world",
            freshNode.visibleBounds.top < midNode.visibleBounds.top,
        )
        assertTrue(
            "middle world should appear above oldest world",
            midNode.visibleBounds.top < oldNode.visibleBounds.top,
        )

        waitTextContains(device, "Seed: $FRESH_SEED")
        waitTextContains(device, "Seed: $MID_SEED")
        waitTextContains(device, "Seed: $OLD_SEED")

        waitDesc(device, "Play $FRESH_WORLD")
        waitDesc(device, "Delete $FRESH_WORLD")
        assertNull(
            "local worlds must not expose an online Share button",
            device.findObject(By.desc("Share $FRESH_WORLD")),
        )
        assertWorldCountOnDisk(3)
        assertOnPackage(device)
    }

    @Test
    fun deleteLocalWorld_cancelAndBackKeepWorld_confirmDeletesAndRestoresEmptyState() {
        seedLocalWorld(DELETE_TARGET, DELETE_SEED, FIXED_TIME_BASE_MS + 1_000L, WorldMode.CREATIVE)

        val device = launchMenu()
        waitText(device, DELETE_TARGET)

        // Open delete dialog and tap Cancel: world must remain on screen and on disk.
        val dialogTitle = deleteDialogTitle(DELETE_TARGET)
        clickDesc(device, "Delete $DELETE_TARGET")
        waitText(device, dialogTitle)
        waitText(device, DELETE_MESSAGE)
        waitText(device, DELETE_LABEL)
        clickText(device, CANCEL_LABEL)

        assertTrue("delete dialog did not dismiss on Cancel", waitGoneText(device, dialogTitle))
        waitText(device, DELETE_TARGET)
        assertWorldExistsOnDisk(DELETE_TARGET)

        // Re-open delete dialog and dismiss with hardware Back: world must still remain.
        clickDesc(device, "Delete $DELETE_TARGET")
        waitText(device, dialogTitle)
        device.pressBack()
        assertTrue("delete dialog did not dismiss on Back", waitGoneText(device, dialogTitle))
        waitText(device, DELETE_TARGET)
        assertWorldExistsOnDisk(DELETE_TARGET)

        // Re-open delete dialog and Confirm: world disappears and empty state returns.
        clickDesc(device, "Delete $DELETE_TARGET")
        waitText(device, dialogTitle)
        clickText(device, DELETE_LABEL)

        assertTrue("delete dialog did not dismiss on Confirm", waitGoneText(device, dialogTitle))
        assertTrue("deleted world still shown in list", waitGoneText(device, DELETE_TARGET))
        waitText(device, NO_WORLDS_TEXT)
        assertWorldAbsentOnDisk(DELETE_TARGET)
        assertWorldCountOnDisk(0)
        assertOnPackage(device)
    }

    @Test
    fun deleteOneOfMultipleWorlds_removesOnlyTargetAndKeepsSibling() {
        seedLocalWorld(KEEP_WORLD, KEEP_SEED, FIXED_TIME_BASE_MS + 2_000L, WorldMode.CREATIVE)
        seedLocalWorld(DROP_WORLD, DROP_SEED, FIXED_TIME_BASE_MS + 1_000L, WorldMode.SURVIVAL)

        val device = launchMenu()
        waitText(device, KEEP_WORLD)
        waitText(device, DROP_WORLD)

        clickDesc(device, "Delete $DROP_WORLD")
        waitText(device, deleteDialogTitle(DROP_WORLD))
        clickText(device, DELETE_LABEL)

        assertTrue("dropped world still visible after delete", waitGoneText(device, DROP_WORLD))
        waitText(device, KEEP_WORLD)
        assertNull("empty state must not show while sibling world remains", device.findObject(By.text(NO_WORLDS_TEXT)))
        assertWorldAbsentOnDisk(DROP_WORLD)
        assertWorldExistsOnDisk(KEEP_WORLD)
        assertWorldCountOnDisk(1)
        assertOnPackage(device)
    }

    private companion object {
        private const val OLD_WORLD = "Old Canyon"
        private const val MID_WORLD = "Mid Forest"
        private const val FRESH_WORLD = "Fresh Tundra"
        private const val OLD_SEED = 101
        private const val MID_SEED = 202
        private const val FRESH_SEED = 303

        private const val DELETE_TARGET = "Delete Me Peak"
        private const val DELETE_SEED = 777

        private const val KEEP_WORLD = "Keep Valley"
        private const val DROP_WORLD = "Drop Marsh"
        private const val KEEP_SEED = 111
        private const val DROP_SEED = 222
    }
}
