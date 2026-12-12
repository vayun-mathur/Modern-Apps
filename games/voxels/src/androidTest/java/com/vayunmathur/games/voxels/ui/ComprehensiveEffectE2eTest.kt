package com.vayunmathur.games.voxels.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Effect test for Voxels: creating a world must have a durable effect — the
 * world is entered, and after quitting back to the menu the same fixed-name
 * world is listed there (device-level save through WorldManager, not a
 * transient form state).
 *
 * The name and seed are fixed literals (no random/UUID/clock fixtures): the
 * same world name on every run. The world this test creates is deleted again
 * at the end through the menu's own delete flow; no other world is touched.
 *
 * The in-game assertion is honest about the engine: entering the game must at
 * least leave the menu (the Vulkan surface itself paints no accessibility
 * text), and quitting goes through the game's own pause menu
 * ("Paused" → "Save & Quit to Menu") when it appears.
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync reflects on
 * hidden InputManager APIs that no longer exist on current releases.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveEffectE2eTest {

    @Test
    fun createWorld_entersGame_worldListedAfterQuit() {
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

        // Name-entry flow: open the form and type the fixed world name + seed.
        val create = device.wait(Until.findObject(By.text(CREATE_WORLD_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("Create New World button never appeared", create)
        create!!.click()
        assertNotNull(
            "create-world form never appeared",
            device.wait(Until.findObject(By.text(CREATE_FORM_TITLE)), CONTENT_TIMEOUT_MS),
        )
        val fields = device.findObjects(By.clazz(EDIT_TEXT_CLASS))
        assertTrue("create form has no text fields", fields.isNotEmpty())
        fields[0].setText(WORLD_NAME)
        if (fields.size > 1) fields[1].setText(WORLD_SEED)

        val createPlay = device.wait(Until.findObject(By.text(CREATE_PLAY_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("Create & Play button never appeared", createPlay)
        createPlay!!.click()

        // Entered the world: the menu and its form are gone, same package in front.
        assertTrue(
            "world menu still showing after Create & Play; the world never opened",
            device.wait(Until.gone(By.text(MENU_SUBTITLE)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)

        // Leave through the game's pause menu when it is reachable.
        device.pressBack()
        val quit = device.wait(Until.findObject(By.text(SAVE_QUIT_BUTTON)), CONTENT_TIMEOUT_MS)
        if (quit != null) {
            assertNotNull(
                "pause menu opened without its Paused heading",
                device.findObject(By.text(PAUSED_TITLE)),
            )
            quit.click()
        } else {
            // No pause menu (engine surface took the back press): go back again
            // toward the menu; the list assertion below is the real check.
            device.pressBack()
        }

        // Durable effect: the created world is listed by name in the menu.
        val listed = device.wait(Until.findObject(By.text(WORLD_NAME)), CONTENT_TIMEOUT_MS)
        assertNotNull(
            "created world \"$WORLD_NAME\" never appeared in the world list after quitting",
            listed,
        )
        assertNotNull(
            "world menu never reappeared after quitting the game",
            device.wait(Until.findObject(By.text(MENU_SUBTITLE)), CONTENT_TIMEOUT_MS),
        )

        deleteCreatedWorld(device)
        assertEquals(packageName, device.currentPackageName)
    }

    /** Delete only the world this test created, via its own menu delete flow. */
    private fun deleteCreatedWorld(device: UiDevice) {
        val delete = device.wait(
            Until.findObject(By.desc(deleteDesc())),
            CONTENT_TIMEOUT_MS,
        ) ?: return
        delete.click()
        // Confirm dialog repeats the world name in its title; confirm it if shown.
        val confirm = device.wait(Until.findObject(By.text(DELETE_CONFIRM)), GATE_TIMEOUT_MS)
        confirm?.click()
    }

    private fun deleteDesc(): String = "$DELETE_DESC_PREFIX$WORLD_NAME"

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
        private const val CREATE_PLAY_BUTTON = "Create & Play"
        private const val PAUSED_TITLE = "Paused"
        private const val SAVE_QUIT_BUTTON = "Save & Quit to Menu"
        private const val DELETE_DESC_PREFIX = "Delete "
        private const val EDIT_TEXT_CLASS = "android.widget.EditText"

        /** Fixed fixtures: same name/seed every run (never random/UUID/clock). */
        private const val WORLD_NAME = "E2E Meadow 7"
        private const val WORLD_SEED = "7"

        /**
         * English confirm label of the delete-world dialog ("Delete"). Matched
         * loosely through the dialog that follows the row's delete button; if a
         * build renames it the cleanup simply leaves the test world behind.
         */
        private const val DELETE_CONFIRM = "Delete"

        private val SPECIAL_ACCESS_COMMANDS = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
