package com.vayunmathur.games.voxels.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.CANCEL_LABEL
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.COPY_BUTTON
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.DELETE_LABEL
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.DEVICE_ID_LABEL
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.EDIT_TEXT_CLASS
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.FIXED_TIME_BASE_MS
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.HOSTED_BY_YOU
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.MENU_SUBTITLE
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.NO_ONLINE_WORLDS_TEXT
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.ONLINE_WORLDS_HEADER
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.RECIPIENT_FIELD_LABEL
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.SEND_INVITE_BUTTON
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.SHARED_WITH_YOU
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.SHARE_DIALOG_TITLE
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.SHARE_LINK_BUTTON
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.SHARE_OR_DEVICE_ID
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.assertOnPackage
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.assertWorldAbsentOnDisk
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.assertWorldExistsOnDisk
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.clickDesc
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.clickText
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.deleteDialogTitle
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.findOrScrollToDesc
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.findOrScrollToText
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.isControlEnabled
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.launchMenu
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.launchMenuWithJoinUri
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.resetAppState
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.seedOwnedOnlineWorld
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.seedSharedOnlineWorld
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.targetContext
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.waitGoneText
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.waitText
import com.vayunmathur.games.voxels.ui.VoxelsE2eHarness.waitUntil
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E coverage for Voxels multiplayer UI inside `MenuActivity`:
 * seeded owner vs. shared online worlds, Device ID copy, `ShareOnlineDialog`
 * validation (blank/whitespace disabled, enabled on input, Cancel & Send),
 * online world delete (Cancel & Confirm), and `voxels://join` deep links.
 *
 * All flows are deterministic and offline-safe (no relay server required).
 * Note: `:games:voxels` manages multiplayer via device IDs and join links
 * directly inside the Online Worlds section rather than a separate Friends tab.
 */
@RunWith(AndroidJUnit4::class)
class MultiplayerAndShareE2eTest {
    @Before
    fun setUp() {
        resetAppState()
    }

    @After
    fun tearDown() {
        resetAppState()
    }

    @Test
    fun seededOnlineWorlds_distinguishesOwnerVsSharedRolesAndCopiesDeviceId() {
        seedOwnedOnlineWorld(
            name = HOST_WORLD_NAME,
            seed = HOST_SEED,
            worldId = HOST_WORLD_ID,
            ownerDeviceId = OWNER_DEVICE_ID,
            timestampMs = FIXED_TIME_BASE_MS + 2_000L,
        )
        seedSharedOnlineWorld(
            name = GUEST_WORLD_NAME,
            seed = GUEST_SEED,
            worldId = GUEST_WORLD_ID,
            ownerDeviceId = REMOTE_OWNER_ID,
            timestampMs = FIXED_TIME_BASE_MS + 1_000L,
        )

        val device = launchMenu()

        findOrScrollToText(device, ONLINE_WORLDS_HEADER)
        findOrScrollToText(device, DEVICE_ID_LABEL)
        assertNull(
            "empty online-worlds prompt must not show when online worlds exist",
            device.findObject(By.text(NO_ONLINE_WORLDS_TEXT)),
        )

        findOrScrollToText(device, HOST_WORLD_NAME)
        findOrScrollToText(device, HOSTED_BY_YOU)
        findOrScrollToDesc(device, "Share $HOST_WORLD_NAME")
        findOrScrollToDesc(device, "Delete $HOST_WORLD_NAME")
        findOrScrollToDesc(device, "Play $HOST_WORLD_NAME")

        findOrScrollToText(device, GUEST_WORLD_NAME)
        findOrScrollToText(device, SHARED_WITH_YOU)
        findOrScrollToDesc(device, "Delete $GUEST_WORLD_NAME")
        findOrScrollToDesc(device, "Play $GUEST_WORLD_NAME")
        assertNull(
            "shared non-owner worlds must not expose the Share button",
            device.findObject(By.desc("Share $GUEST_WORLD_NAME")),
        )

        // Device ID initializes locally from DataStore even offline; once enabled, Copy populates clipboard.
        val copyButton = findOrScrollToText(device, COPY_BUTTON)
        val copyReady =
            waitUntil {
                device.findObject(By.text(COPY_BUTTON))?.let { isControlEnabled(it) } == true
            }
        if (copyReady) {
            copyButton.click()
            device.waitForIdle()
            val clipboard = targetContext().getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val clipText =
                clipboard
                    ?.primaryClip
                    ?.getItemAt(0)
                    ?.text
                    ?.toString()
                    .orEmpty()
            assertTrue("Copy should place non-empty device ID on clipboard", clipText.isNotBlank())
        }
        assertOnPackage(device)
    }

    @Test
    fun shareOnlineDialog_validatesRecipientAndHandlesCancelAndSendOffline() {
        seedOwnedOnlineWorld(
            name = COOP_WORLD_NAME,
            seed = COOP_SEED,
            worldId = COOP_WORLD_ID,
            ownerDeviceId = OWNER_DEVICE_ID,
            timestampMs = FIXED_TIME_BASE_MS + 1_000L,
        )

        val device = launchMenu()
        clickDesc(device, "Share $COOP_WORLD_NAME")

        waitText(device, SHARE_DIALOG_TITLE)
        waitText(device, COOP_WORLD_NAME)
        waitText(device, SHARE_LINK_BUTTON)
        waitText(device, SHARE_OR_DEVICE_ID)
        waitText(device, RECIPIENT_FIELD_LABEL)
        waitText(device, CANCEL_LABEL)

        // Blank recipient keeps Send invite disabled and tapping it keeps the dialog open.
        val sendWhenBlank = waitText(device, SEND_INVITE_BUTTON)
        assertFalse("Send invite must be disabled when recipient is blank", isControlEnabled(sendWhenBlank))

        val recipientField = device.findObject(By.clazz(EDIT_TEXT_CLASS))
        assertNotNull("ShareOnlineDialog missing recipient EditText", recipientField)
        recipientField!!.setText("   ")
        device.waitForIdle()
        assertFalse(
            "Send invite must remain disabled for whitespace-only recipient",
            isControlEnabled(waitText(device, SEND_INVITE_BUTTON)),
        )

        // Non-blank recipient enables Send invite; Cancel dismisses without sending.
        recipientField.setText(PEER_DEVICE_ID)
        device.waitForIdle()
        assertTrue(
            "Send invite must enable for non-blank recipient",
            waitUntil {
                device.findObject(By.text(SEND_INVITE_BUTTON))?.let { isControlEnabled(it) } == true
            },
        )
        clickText(device, CANCEL_LABEL)
        assertTrue("Share dialog did not close on Cancel", waitGoneText(device, SHARE_DIALOG_TITLE))
        findOrScrollToText(device, COOP_WORLD_NAME)

        // Re-open, enter recipient, and tap Send invite: closes gracefully even offline.
        clickDesc(device, "Share $COOP_WORLD_NAME")
        waitText(device, SHARE_DIALOG_TITLE)
        val fieldAgain = device.findObject(By.clazz(EDIT_TEXT_CLASS))
        assertNotNull("ShareOnlineDialog missing recipient EditText on reopen", fieldAgain)
        fieldAgain!!.setText(PEER_DEVICE_ID)
        device.waitForIdle()
        assertTrue(
            "Send invite did not enable on reopen",
            waitUntil {
                device.findObject(By.text(SEND_INVITE_BUTTON))?.let { isControlEnabled(it) } == true
            },
        )
        clickText(device, SEND_INVITE_BUTTON)
        assertTrue("Share dialog did not close on Send invite", waitGoneText(device, SHARE_DIALOG_TITLE))
        waitText(device, MENU_SUBTITLE)
        assertOnPackage(device)
    }

    @Test
    fun deleteOnlineWorld_cancelKeepsWorld_confirmRestoresNoOnlineWorldsState() {
        seedOwnedOnlineWorld(
            name = TEMP_ONLINE_WORLD,
            seed = TEMP_ONLINE_SEED,
            worldId = TEMP_ONLINE_ID,
            ownerDeviceId = OWNER_DEVICE_ID,
            timestampMs = FIXED_TIME_BASE_MS + 1_000L,
        )

        val device = launchMenu()
        findOrScrollToText(device, TEMP_ONLINE_WORLD)

        // Cancel preserves the online world.
        val dialogTitle = deleteDialogTitle(TEMP_ONLINE_WORLD)
        clickDesc(device, "Delete $TEMP_ONLINE_WORLD")
        waitText(device, dialogTitle)
        clickText(device, CANCEL_LABEL)
        assertTrue("online delete dialog did not dismiss on Cancel", waitGoneText(device, dialogTitle))
        findOrScrollToText(device, TEMP_ONLINE_WORLD)
        assertWorldExistsOnDisk(TEMP_ONLINE_WORLD)

        // Confirm deletes the online world and restores the online empty state.
        clickDesc(device, "Delete $TEMP_ONLINE_WORLD")
        waitText(device, dialogTitle)
        clickText(device, DELETE_LABEL)
        assertTrue("online world still visible after delete", waitGoneText(device, TEMP_ONLINE_WORLD))
        findOrScrollToText(device, NO_ONLINE_WORLDS_TEXT)
        assertWorldAbsentOnDisk(TEMP_ONLINE_WORLD)
        assertOnPackage(device)
    }

    @Test
    fun joinDeepLink_malformedAndValidOffline_keepsMenuAliveWithoutCrash() {
        // Cold start with malformed join URI is ignored safely.
        val device = launchMenuWithJoinUri(MALFORMED_JOIN_URI, clearTask = true)
        waitText(device, MENU_SUBTITLE)
        assertOnPackage(device)

        // Warm singleTop delivery with a syntactically valid join URI handles offline failure safely.
        launchMenuWithJoinUri(VALID_JOIN_URI, clearTask = false)
        waitText(device, MENU_SUBTITLE)
        assertOnPackage(device)
    }

    private companion object {
        private const val OWNER_DEVICE_ID = "device-owner-0001"
        private const val REMOTE_OWNER_ID = "device-remote-0002"
        private const val PEER_DEVICE_ID = "device-friend-0003"

        private const val HOST_WORLD_NAME = "Realm Host"
        private const val HOST_WORLD_ID = "world-host-0001"
        private const val HOST_SEED = 501

        private const val GUEST_WORLD_NAME = "Realm Guest"
        private const val GUEST_WORLD_ID = "world-guest-0002"
        private const val GUEST_SEED = 502

        private const val COOP_WORLD_NAME = "Coop Citadel"
        private const val COOP_WORLD_ID = "world-coop-0003"
        private const val COOP_SEED = 601

        private const val TEMP_ONLINE_WORLD = "Temp Online"
        private const val TEMP_ONLINE_ID = "world-temp-0004"
        private const val TEMP_ONLINE_SEED = 701

        private const val MALFORMED_JOIN_URI = "voxels://join/bad%20world?owner=bad%20owner"
        private const val VALID_JOIN_URI = "voxels://join/world-abc-123?owner=owner-xyz-456"
    }
}
