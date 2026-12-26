package com.vayunmathur.games.voxels.ui

import android.app.Instrumentation
import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import com.vayunmathur.games.voxels.data.GameSettings
import com.vayunmathur.games.voxels.data.GameSettingsStore
import com.vayunmathur.games.voxels.data.WorldInfo
import com.vayunmathur.games.voxels.data.WorldManager
import com.vayunmathur.games.voxels.data.WorldMode
import com.vayunmathur.games.voxels.network.VoxelsRoles
import com.vayunmathur.games.voxels.platform.MenuActivity
import com.vayunmathur.games.voxels.util.VoxelsNative
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.File
import java.io.IOException

/**
 * Shared deterministic UiAutomator harness for `:games:voxels` E2E tests.
 *
 * Uses UiDevice polling rather than Compose Espresso rules because Compose's
 * Espresso idle-sync reflects on hidden InputManager APIs removed on current
 * Android releases. Every fixture timestamp, seed, world ID, and key is a
 * fixed constant so runs are repeatable and offline-safe on headless emulators.
 */
internal object VoxelsE2eHarness {
    const val CONTENT_TIMEOUT_MS = 60_000L
    const val SHORT_TIMEOUT_MS = 5_000L
    const val HUD_READY_TIMEOUT_MS = 15_000L

    /** Fixed epoch base (2023-11-14T22:13:20Z) so seeded worlds sort deterministically. */
    const val FIXED_TIME_BASE_MS = 1_700_000_000_000L

    /** Deterministic 32-byte AES-256 test key encoded as Base64 for seeded online worlds. */
    const val FIXED_KEY_B64 = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="

    const val APP_NAME = "Voxels"
    const val MENU_SUBTITLE = "Select a world"
    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
    const val NO_WORLDS_TEXT = "No worlds yet"
    const val ONLINE_WORLDS_HEADER = "Online worlds"
    const val NO_ONLINE_WORLDS_TEXT = "No online worlds yet."
    const val DEVICE_ID_LABEL = "Device ID"
    const val COPY_BUTTON = "Copy"
    const val REFRESH_BUTTON = "Refresh"
    const val HOSTED_BY_YOU = "Hosted by you"
    const val SHARED_WITH_YOU = "Shared with you"
    const val CREATE_WORLD_BUTTON = "Create New World"
    const val HOST_ONLINE_BUTTON = "Host online world"

    const val CREATE_FORM_TITLE = "Create World"
    const val WORLD_NAME_LABEL = "World name"
    const val SEED_LABEL = "Seed"
    const val SEED_SUPPORTING = "Number or text"
    const val GAME_MODE_LABEL = "Game mode"
    const val CREATIVE_LABEL = "Creative"
    const val SURVIVAL_LABEL = "Survival"
    const val CREATIVE_HINT = "Fly and use any block."
    const val SURVIVAL_HINT = "Mine, craft, and trade. No flying."
    const val CREATE_PLAY_BUTTON = "Create & Play"
    const val CANCEL_LABEL = "Cancel"
    const val DELETE_LABEL = "Delete"
    const val DELETE_MESSAGE = "Permanently delete this world and its progress."
    const val DEFAULT_WORLD_NAME = "New World"

    const val SHARE_DIALOG_TITLE = "Share world"
    const val SHARE_LINK_BUTTON = "Share link"
    const val SHARE_OR_DEVICE_ID = "Or add by device ID"
    const val RECIPIENT_FIELD_LABEL = "Recipient device ID"
    const val SEND_INVITE_BUTTON = "Send invite"

    const val PAUSE_MENU_DESC = "Pause menu"
    const val SETTINGS_DESC = "Settings"
    const val OPEN_INVENTORY_DESC = "Open inventory"
    const val HOTBAR_SLOT_1_PREFIX = "Hotbar slot 1"
    const val PAUSED_TITLE = "Paused"
    const val RESUME_BUTTON = "Resume"
    const val SAVE_QUIT_BUTTON = "Save & Quit to Menu"
    const val RUST_MISSING_TEXT = "Rust lib missing — Vulkan unavailable"
    const val LOADING_GENERATING = "Generating world…"
    const val LOADING_BUILDING = "Building terrain…"

    const val FLY_LABEL = "Fly"
    const val LAND_LABEL = "Land"
    const val USE_LABEL = "Use"
    const val JUMP_LABEL = "Jump"
    const val UP_LABEL = "Up"
    const val DOWN_LABEL = "Down"
    const val SNEAK_LABEL = "Sneak"
    const val SNEAKING_LABEL = "Sneaking"

    const val SETTINGS_TITLE = "Settings"
    const val SETTINGS_LOOK_SENSITIVITY = "Look sensitivity"
    const val SETTINGS_INVERT_Y = "Invert look up/down"
    const val SETTINGS_STICK_LOOK = "Use look joystick"
    const val SETTINGS_MUSIC_VOLUME = "Music volume"
    const val SETTINGS_SFX_VOLUME = "Sound effects volume"
    const val SETTINGS_HUD_SCALE = "Controls size"
    const val SETTINGS_SHOW_DEBUG = "Show debug info"
    const val SETTINGS_DONE = "Done"

    const val INVENTORY_TAB = "Inventory"
    const val INVENTORY_HINT = "Drag to rearrange"
    const val CRAFTING_TAB = "Crafting"
    const val CRAFTING_TABLE_HEADER = "Crafting Table"
    const val CRAFT_BUTTON = "Craft"
    const val BLESSINGS_TAB = "Blessings"
    const val ATTUNED_HEADER = "Attuned"
    const val CHARMS_HELD_HEADER = "Carried charms"
    const val OUTFIT_TAB = "Outfit"
    const val EQUIPPED_ARMOR_HEADER = "Equipped Armor"
    const val HELMET_EMPTY = "Helmet: empty"
    const val AWARDS_TAB = "Awards"
    const val CLOSE_LABEL = "Close"
    const val CATALOG_NATURAL = "Natural"

    const val EDIT_TEXT_CLASS = "android.widget.EditText"

    private const val MAX_SCROLL_STEPS = 6
    private const val POLL_STEP_MS = 100L

    private val SPECIAL_ACCESS_COMMANDS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    fun instrumentation(): Instrumentation = InstrumentationRegistry.getInstrumentation()

    fun device(): UiDevice = UiDevice.getInstance(instrumentation())

    fun targetContext(): Context = instrumentation().targetContext

    fun packageName(): String = targetContext().packageName

    /** Clears saved worlds, handled join requests, and settings to a clean baseline. */
    fun resetAppState() {
        val ctx = targetContext()
        File(ctx.filesDir, "worlds").deleteRecursively()
        File(ctx.filesDir, "voxels_handled_requests.json").delete()
        GameSettingsStore.save(ctx, GameSettings())
    }

    fun seedLocalWorld(
        name: String,
        seed: Int,
        timestampMs: Long,
        mode: String = WorldMode.CREATIVE,
    ): WorldInfo = WorldManager.createWorld(targetContext(), name, seed, timestampMs, mode)

    fun seedOwnedOnlineWorld(
        name: String,
        seed: Int,
        worldId: String,
        ownerDeviceId: String,
        timestampMs: Long,
    ): WorldInfo =
        WorldManager.createOnlineWorld(
            ctx = targetContext(),
            name = name,
            seed = seed,
            worldId = worldId,
            keyB64 = FIXED_KEY_B64,
            ownerDeviceId = ownerDeviceId,
            now = timestampMs,
        )

    fun seedSharedOnlineWorld(
        name: String,
        seed: Int,
        worldId: String,
        ownerDeviceId: String,
        timestampMs: Long,
    ): WorldInfo =
        WorldManager.upsertSharedWorld(
            ctx = targetContext(),
            name = name,
            seed = seed,
            worldId = worldId,
            keyB64 = FIXED_KEY_B64,
            ownerDeviceId = ownerDeviceId,
            role = VoxelsRoles.EDITOR,
            now = timestampMs,
        )

    fun launchMenu(): UiDevice {
        val inst = instrumentation()
        val device = UiDevice.getInstance(inst)
        val ctx = inst.targetContext
        val pkg = ctx.packageName

        grantAllRequestedPermissions(inst.uiAutomation, ctx.packageManager, pkg)

        val intent = ctx.packageManager.getLaunchIntentForPackage(pkg)
        assertNotNull("no launcher intent for $pkg", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)

        assertMenuVisible(device, pkg)
        return device
    }

    fun launchMenuWithJoinUri(
        uri: String,
        clearTask: Boolean,
    ): UiDevice {
        val inst = instrumentation()
        val device = UiDevice.getInstance(inst)
        val ctx = inst.targetContext
        val pkg = ctx.packageName

        grantAllRequestedPermissions(inst.uiAutomation, ctx.packageManager, pkg)

        val intent =
            Intent(Intent.ACTION_VIEW, Uri.parse(uri), ctx, MenuActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (clearTask) {
                    addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
                } else {
                    addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
            }
        ctx.startActivity(intent)

        assertMenuVisible(device, pkg)
        return device
    }

    fun clearA11yCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation().uiAutomation.clearCache()
        }
    }

    fun pollObject(
        device: UiDevice,
        selector: BySelector,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (true) {
            clearA11yCache()
            device.findObject(selector)?.let { return it }
            if (SystemClock.uptimeMillis() >= deadline) return null
            SystemClock.sleep(POLL_STEP_MS)
        }
    }

    /**
     * Material3 Button/OutlinedButton/IconButton places `enabled=false` on the
     * clickable ancestor container rather than on the inner TextView child.
     */
    fun isControlEnabled(node: UiObject2): Boolean {
        var current: UiObject2? = node
        while (current != null) {
            if (current.isClickable || !current.isEnabled) {
                return current.isEnabled
            }
            current = current.parent
        }
        return node.isEnabled
    }

    /**
     * Material3 Button with `Modifier.semantics { selected = ... }` exposes
     * selection (or checked state under Role.Button) on the clickable ancestor
     * container rather than on the inner TextView child.
     */
    fun isControlSelected(node: UiObject2): Boolean {
        var current: UiObject2? = node
        while (current != null) {
            if (current.isSelected || current.isChecked) return true
            if (current.isClickable) return current.isSelected || current.isChecked
            current = current.parent
        }
        return node.isSelected || node.isChecked
    }

    private fun assertMenuVisible(
        device: UiDevice,
        pkg: String,
    ) {
        assertNull(
            "permission gate is showing; grants did not clear it",
            pollObject(device, By.text(PERMISSION_GATE_TITLE), SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "voxels world menu never appeared; the app may have crashed on launch",
            pollObject(device, By.text(MENU_SUBTITLE), CONTENT_TIMEOUT_MS),
        )
        assertEquals(pkg, device.currentPackageName)
    }

    fun openCreateWorldForm(device: UiDevice) {
        clickText(device, CREATE_WORLD_BUTTON)
        waitText(device, CREATE_FORM_TITLE)
        waitText(device, WORLD_NAME_LABEL)
        waitText(device, GAME_MODE_LABEL)
    }

    /** Returns EditText fields sorted visually top-to-bottom, then left-to-right. */
    fun sortedEditTexts(device: UiDevice): List<UiObject2> {
        clearA11yCache()
        val fields = device.findObjects(By.clazz(EDIT_TEXT_CLASS))
        return fields.sortedWith(compareBy({ it.visibleBounds.top }, { it.visibleBounds.left }))
    }

    fun waitText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = pollObject(device, By.text(text), timeoutMs)
        assertNotNull("never appeared: $text", obj)
        return obj!!
    }

    fun waitTextContains(
        device: UiDevice,
        substring: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = pollObject(device, By.textContains(substring), timeoutMs)
        assertNotNull("never appeared containing: $substring", obj)
        return obj!!
    }

    fun waitDesc(
        device: UiDevice,
        desc: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = pollObject(device, By.pkg(packageName()).desc(desc), timeoutMs)
        assertNotNull("never appeared with desc: $desc", obj)
        return obj!!
    }

    fun waitDescContains(
        device: UiDevice,
        substring: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = pollObject(device, By.pkg(packageName()).descContains(substring), timeoutMs)
        assertNotNull("never appeared with desc containing: $substring", obj)
        return obj!!
    }

    fun clickText(
        device: UiDevice,
        text: String,
    ) {
        val obj = findOrScrollToText(device, text)
        val b = obj.visibleBounds
        device.click(b.centerX(), b.centerY())
        device.waitForIdle()
    }

    fun clickDesc(
        device: UiDevice,
        desc: String,
    ) {
        val obj = findOrScrollToDesc(device, desc)
        val b = obj.visibleBounds
        device.click(b.centerX(), b.centerY())
        device.waitForIdle()
    }

    /** Finds [text] on screen, scrolling the first scrollable container down/up if off-screen. */
    fun findOrScrollToText(
        device: UiDevice,
        text: String,
    ): UiObject2 {
        pollObject(device, By.text(text), SHORT_TIMEOUT_MS)?.let { return it }
        val scrollable = device.findObject(By.scrollable(true))
        if (scrollable != null) {
            repeat(MAX_SCROLL_STEPS) {
                scrollable.scroll(Direction.DOWN, 0.75f)
                device.waitForIdle()
                clearA11yCache()
                device.findObject(By.text(text))?.let { return it }
            }
            repeat(MAX_SCROLL_STEPS) {
                scrollable.scroll(Direction.UP, 0.75f)
                device.waitForIdle()
                clearA11yCache()
                device.findObject(By.text(text))?.let { return it }
            }
        }
        return waitText(device, text)
    }

    /** Finds [desc] on screen, scrolling the first scrollable container down/up if off-screen. */
    fun findOrScrollToDesc(
        device: UiDevice,
        desc: String,
    ): UiObject2 {
        val selector = By.pkg(packageName()).desc(desc)
        pollObject(device, selector, SHORT_TIMEOUT_MS)?.let { return it }
        val scrollable = device.findObject(By.scrollable(true))
        if (scrollable != null) {
            repeat(MAX_SCROLL_STEPS) {
                scrollable.scroll(Direction.DOWN, 0.75f)
                device.waitForIdle()
                clearA11yCache()
                device.findObject(selector)?.let { return it }
            }
            repeat(MAX_SCROLL_STEPS) {
                scrollable.scroll(Direction.UP, 0.75f)
                device.waitForIdle()
                clearA11yCache()
                device.findObject(selector)?.let { return it }
            }
        }
        return waitDesc(device, desc)
    }

    fun waitGoneText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (true) {
            clearA11yCache()
            if (device.findObject(By.text(text)) == null) return true
            if (SystemClock.uptimeMillis() >= deadline) return false
            SystemClock.sleep(POLL_STEP_MS)
        }
    }

    /**
     * Waits for the in-game HUD to be uncovered and interactive.
     *
     * When `VoxelsNative.isAvailable` is false (e.g., arm64-only APK on an x86_64
     * headless emulator), `MainActivity` renders the fallback notice plus the full
     * HUD immediately with no loading overlay. When the native library is present,
     * waits for `LoadingOverlay` to clear; returns false if no Vulkan driver is
     * available so the overlay honestly remains up.
     */
    fun waitForHudInteractive(
        device: UiDevice,
        timeoutMs: Long = HUD_READY_TIMEOUT_MS,
    ): Boolean {
        if (!VoxelsNative.isAvailable) {
            waitDesc(device, SETTINGS_DESC)
            return true
        }
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearA11yCache()
            val generating = device.findObject(By.text(LOADING_GENERATING))
            val building = device.findObject(By.text(LOADING_BUILDING))
            if (generating == null &&
                building == null &&
                device.findObject(By.pkg(packageName()).desc(SETTINGS_DESC)) != null
            ) {
                return true
            }
            SystemClock.sleep(POLL_STEP_MS)
        }
        return false
    }

    /** Leaves MainActivity through the Pause menu and waits for the world list. */
    fun quitGameToMenu(device: UiDevice) {
        clearA11yCache()
        if (device.findObject(By.text(PAUSED_TITLE)) == null) {
            device.pressBack()
        }
        val quit = pollObject(device, By.text(SAVE_QUIT_BUTTON), CONTENT_TIMEOUT_MS)
        assertNotNull("Pause menu Save & Quit button never appeared", quit)
        assertNotNull("Pause menu opened without Paused heading", device.findObject(By.text(PAUSED_TITLE)))
        val b = quit!!.visibleBounds
        device.click(b.centerX(), b.centerY())
        waitText(device, MENU_SUBTITLE)
        assertEquals(packageName(), device.currentPackageName)
    }

    fun waitUntil(
        timeoutMs: Long = SHORT_TIMEOUT_MS,
        predicate: () -> Boolean,
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearA11yCache()
            if (predicate()) return true
            SystemClock.sleep(POLL_STEP_MS)
        }
        clearA11yCache()
        return predicate()
    }

    fun deleteDialogTitle(worldName: String): String = "Delete \"$worldName\"?"

    fun assertOnPackage(device: UiDevice) {
        assertEquals(packageName(), device.currentPackageName)
    }

    fun assertWorldCountOnDisk(expected: Int) {
        assertEquals(expected, WorldManager.listWorlds(targetContext()).size)
    }

    fun assertWorldExistsOnDisk(worldName: String) {
        assertTrue(
            "expected world \"$worldName\" on disk",
            WorldManager.listWorlds(targetContext()).any { it.meta.name == worldName },
        )
    }

    fun assertWorldAbsentOnDisk(worldName: String) {
        assertTrue(
            "expected world \"$worldName\" absent on disk",
            WorldManager.listWorlds(targetContext()).none { it.meta.name == worldName },
        )
    }

    private fun grantAllRequestedPermissions(
        uiAutomation: UiAutomation,
        packageManager: PackageManager,
        packageName: String,
    ) {
        val info =
            try {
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
                // Shell pipe failed: downstream assertions report missing grants.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: SecurityException) {
                // Appop missing on this release.
            } catch (ignored: IOException) {
                // Shell pipe failed.
            }
        }
    }
}
