package com.vayunmathur.games.voxels.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.io.IOException
import org.junit.Assert.assertEquals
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
 *
 * UiDevice polling, not compose-test (same rationale as FullE2eTest here).
 * The content wait is 60s: cold start provisions the sync identity and reads
 * the world list.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    @Test
    fun createWorld_survivalMode_launchesAndWorldIsListed() {
        val device = launch()
        openCreateForm(device)

        val fields = device.findObjects(By.clazz(EDIT_TEXT_CLASS))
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
            device.wait(Until.gone(By.text(MENU_SUBTITLE)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName(), device.currentPackageName)

        quitToMenu(device)
        waitText(device, SURVIVAL_WORLD_NAME)
        deleteWorld(device, SURVIVAL_WORLD_NAME)
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun createWorld_creativeMode_isPreselected() {
        val device = launch()
        openCreateForm(device)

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
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun inventory_inGame_showsInventoryChrome() {
        val device = launch()
        openCreateForm(device)

        val fields = device.findObjects(By.clazz(EDIT_TEXT_CLASS))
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
            device.wait(Until.gone(By.text(MENU_SUBTITLE)), CONTENT_TIMEOUT_MS),
        )

        val open = device.wait(Until.findObject(By.desc(OPEN_INVENTORY_DESC)), CONTENT_TIMEOUT_MS)
        assertNotNull("hotbar Open inventory button never appeared in game", open)
        open!!.click()
        waitText(device, INVENTORY_LABEL)
        assertNotNull(
            "inventory overlay showed no drag hint; its chrome never painted",
            device.wait(Until.findObject(By.text(INVENTORY_HINT)), CONTENT_TIMEOUT_MS),
        )
        device.pressBack()
        quitToMenu(device)
        deleteWorld(device, INVENTORY_WORLD_NAME)
        assertEquals(packageName(), device.currentPackageName)
    }

    // -- Journey helpers (UiAutomator pattern copied from FullE2eTest) --

    private fun packageName(): String =
        InstrumentationRegistry.getInstrumentation().targetContext.packageName

    private fun launch(): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName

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
            "voxels world menu never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(MENU_SUBTITLE)), CONTENT_TIMEOUT_MS),
        )
        return device
    }

    private fun openCreateForm(device: UiDevice) {
        clickText(device, CREATE_WORLD_BUTTON)
        waitText(device, CREATE_FORM_TITLE)
        waitText(device, WORLD_NAME_LABEL)
        waitText(device, GAME_MODE_LABEL)
    }

    /** Leave the game through its pause menu, as the menu flow expects. */
    private fun quitToMenu(device: UiDevice) {
        device.pressBack()
        val quit = device.wait(Until.findObject(By.text(SAVE_QUIT_BUTTON)), CONTENT_TIMEOUT_MS)
        if (quit != null) {
            assertNotNull(
                "pause menu opened without its Paused heading",
                device.findObject(By.text(PAUSED_TITLE)),
            )
            quit.click()
        } else {
            device.pressBack()
        }
        waitText(device, MENU_SUBTITLE)
    }

    /** Delete only the named world this test created, via its menu row. */
    private fun deleteWorld(device: UiDevice, name: String) {
        val delete = device.wait(Until.findObject(By.desc("$DELETE_DESC_PREFIX$name")), CONTENT_TIMEOUT_MS) ?: return
        delete.click()
        device.wait(Until.findObject(By.text(DELETE_CONFIRM)), GATE_TIMEOUT_MS)?.click()
        device.waitForIdle()
    }

    private fun waitText(device: UiDevice, text: String): UiObject2 {
        val obj = device.wait(Until.findObject(By.text(text)), CONTENT_TIMEOUT_MS)
        assertNotNull("never appeared: $text", obj)
        return obj!!
    }

    private fun clickText(device: UiDevice, text: String) {
        waitText(device, text).click()
        device.waitForIdle()
    }

    private fun grantAllRequestedPermissions(
        uiAutomation: UiAutomation,
        packageManager: PackageManager,
        packageName: String,
    ) {
        val info = try {
            packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        } catch (e: PackageManager.NameNotFoundException) {
            throw AssertionError("package $packageName not installed", e)
        }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (ignored: SecurityException) {
                // Not a headlessly grantable permission: nothing to do.
            } catch (ignored: IOException) {
                // Shell pipe failed: the permission stays ungranted and the
                // content assertions below report it.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: SecurityException) {
                // Appop missing on this release: the gate assertion reports it.
            } catch (ignored: IOException) {
                // Shell pipe failed: the gate assertion below reports it.
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 60_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val MENU_SUBTITLE = "Select a world"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        private const val CREATE_WORLD_BUTTON = "Create New World"
        private const val CREATE_FORM_TITLE = "Create World"
        private const val WORLD_NAME_LABEL = "World name"
        private const val GAME_MODE_LABEL = "Game mode"
        private const val CREATIVE_LABEL = "Creative"
        private const val SURVIVAL_LABEL = "Survival"
        private const val CREATIVE_HINT = "Fly and use any block."
        private const val SURVIVAL_HINT = "Mine, craft, and trade. No flying."
        private const val CREATE_PLAY_BUTTON = "Create & Play"
        private const val CANCEL_LABEL = "Cancel"
        private const val OPEN_INVENTORY_DESC = "Open inventory"
        private const val INVENTORY_LABEL = "Inventory"
        private const val INVENTORY_HINT = "Drag to rearrange"
        private const val PAUSED_TITLE = "Paused"
        private const val SAVE_QUIT_BUTTON = "Save & Quit to Menu"
        private const val DELETE_DESC_PREFIX = "Delete "
        private const val DELETE_CONFIRM = "Delete"
        private const val EDIT_TEXT_CLASS = "android.widget.EditText"
        private const val SURVIVAL_WORLD_NAME = "Feature Gap Survival"
        private const val INVENTORY_WORLD_NAME = "Feature Gap Inventory"
        private const val WORLD_SEED = "42"

        /**
         * Special access behind some apps' gates: exact alarms + full-screen intent
         * have no pm-grantable permission, but the shell can flip their appops.
         * Ignored where the appop does not exist; the gate assertion reports it.
         */
        private val SPECIAL_ACCESS_COMMANDS = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
