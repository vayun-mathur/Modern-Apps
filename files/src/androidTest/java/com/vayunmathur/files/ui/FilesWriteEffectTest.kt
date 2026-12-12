package com.vayunmathur.files.ui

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
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Write-path effect tests for Files: create a folder through the UI and see
 * it listed, rename it and see the new name, delete it and see it gone; plus
 * a positive search — a created file must be findable by its exact name.
 * Names carry a unique E2EFX prefix so a leftovers sweep can find them.
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync reflects on
 * hidden InputManager APIs that no longer exist on current releases.
 */
@RunWith(AndroidJUnit4::class)
class FilesWriteEffectTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val targetContext = instrumentation.targetContext
    private val packageName: String = targetContext.packageName

    @Test
    fun createFolder_renameThenDelete_updatesListing() {
        val suffix = System.currentTimeMillis() % 100000
        val folder = "E2EFX Folder $suffix"
        val renamed = "E2EFX Renamed $suffix"
        openInternalStorage()

        createViaOverflow(NEW_FOLDER_ITEM, folder)
        assertNotNull(
            "created folder never appeared in the listing",
            device.wait(Until.findObject(By.text(folder)), CONTENT_TIMEOUT_MS),
        )

        // Rename: long-press selects the row, the selection overflow offers it.
        longPressText(folder)
        tapSelectionOverflow()
        val renameItem = device.wait(Until.findObject(By.text(RENAME_ITEM)), CONTENT_TIMEOUT_MS)
        assertNotNull("rename action never appeared for the selected folder", renameItem)
        renameItem!!.click()
        assertNotNull(
            "rename dialog never opened",
            device.wait(Until.findObject(By.text(RENAME_ITEM)), CONTENT_TIMEOUT_MS),
        )
        val field = device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("rename field never appeared", field)
        field!!.text = renamed
        val confirm = device.wait(Until.findObject(By.text(RENAME_ITEM)), CONTENT_TIMEOUT_MS)
        assertNotNull("rename confirm never appeared", confirm)
        confirm!!.click()
        assertNotNull(
            "renamed folder never appeared under its new name",
            device.wait(Until.findObject(By.text(renamed)), CONTENT_TIMEOUT_MS),
        )
        assertNull(
            "old folder name still shows after the rename",
            device.wait(Until.findObject(By.text(folder)), GATE_TIMEOUT_MS),
        )

        // Delete/trash: select the renamed row and tap the selection delete.
        longPressText(renamed)
        val delete = device.wait(Until.findObject(By.desc(DELETE_DESC)), CONTENT_TIMEOUT_MS)
        assertNotNull("delete action never appeared for the selected folder", delete)
        delete!!.click()
        // A system trash-consent sheet may interpose; accept it when shown.
        device.wait(Until.findObject(By.text(ALLOW_TEXT)), GATE_TIMEOUT_MS)?.click()
        assertNull(
            "deleted folder still shows in the listing",
            device.wait(Until.findObject(By.text(renamed)), GATE_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun createFile_searchByName_findsRow() {
        val suffix = System.currentTimeMillis() % 100000
        val file = "E2EFX Findme $suffix.txt"
        openInternalStorage()

        createViaOverflow(NEW_FILE_ITEM, file)
        assertNotNull(
            "created file never appeared in the listing",
            device.wait(Until.findObject(By.text(file)), CONTENT_TIMEOUT_MS),
        )

        // Positive search: the exact created name must surface its row.
        val search = device.wait(Until.findObject(By.desc(SEARCH_DESC)), CONTENT_TIMEOUT_MS)
        assertNotNull("search action never appeared; the listing did not load", search)
        search!!.click()
        val field = device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("search input never appeared; the search did not open", field)
        field!!.text = file
        assertNotNull(
            "created file never appeared in search results for its own name",
            device.wait(Until.findObject(By.text(file)), CONTENT_TIMEOUT_MS),
        )
        assertNull(
            "empty state shows despite a matching created file",
            device.wait(Until.findObject(By.text(EMPTY_STATE)), GATE_TIMEOUT_MS),
        )

        // Leave the folder clean: close search, select the file, delete it.
        device.pressBack()
        longPressText(file)
        device.wait(Until.findObject(By.desc(DELETE_DESC)), CONTENT_TIMEOUT_MS)?.click()
        device.wait(Until.findObject(By.text(ALLOW_TEXT)), GATE_TIMEOUT_MS)?.click()
        assertEquals(packageName, device.currentPackageName)
    }

    private fun openInternalStorage() {
        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        val internal = device.wait(Until.findObject(By.text(DIRECTORY_TITLE)), CONTENT_TIMEOUT_MS)
        assertNotNull("internal storage never appeared; the app may have crashed", internal)
        internal!!.click()
        assertNotNull(
            "directory listing never appeared; navigation did not land",
            device.wait(Until.findObject(By.desc(SEARCH_DESC)), CONTENT_TIMEOUT_MS),
        )
    }

    /** Opens the top-bar overflow (top-right icon), taps [menuItem], names it, confirms. */
    private fun createViaOverflow(menuItem: String, name: String) {
        device.click(device.displayWidth - 48, 140)
        val item = device.wait(Until.findObject(By.text(menuItem)), CONTENT_TIMEOUT_MS)
        assertNotNull("'$menuItem' never appeared in the overflow menu", item)
        item!!.click()
        val field = device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("name field never appeared for '$menuItem'", field)
        field!!.text = name
        val create = device.wait(Until.findObject(By.text(CREATE_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("create confirm never appeared for '$menuItem'", create)
        create!!.click()
    }

    private fun longPressText(text: String) {
        val node = device.wait(Until.findObject(By.text(text)), CONTENT_TIMEOUT_MS)
        assertNotNull("row '$text' never appeared for selection", node)
        val bounds = node!!.visibleBounds
        device.swipe(bounds.centerX(), bounds.centerY(), bounds.centerX(), bounds.centerY(), 30)
    }

    private fun tapSelectionOverflow() {
        // With a selection the top bar gains an overflow at the far right.
        device.click(device.displayWidth - 48, 140)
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
                // Shell pipe failed: the content assertions below report it.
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
        private const val CONTENT_TIMEOUT_MS = 20_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val DIRECTORY_TITLE = "Internal storage"
        private const val NEW_FOLDER_ITEM = "New folder"
        private const val NEW_FILE_ITEM = "New file"
        private const val RENAME_ITEM = "Rename"
        private const val CREATE_BUTTON = "Create"
        private const val ALLOW_TEXT = "Allow"
        private const val EMPTY_STATE = "Nothing here"
        private const val SEARCH_DESC = "Search"
        private const val DELETE_DESC = "Delete"
        private const val EDIT_TEXT_CLASS = "android.widget.EditText"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        private val SPECIAL_ACCESS_COMMANDS = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
