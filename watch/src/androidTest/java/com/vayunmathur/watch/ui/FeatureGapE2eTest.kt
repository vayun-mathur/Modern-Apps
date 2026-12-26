package com.vayunmathur.watch.ui

import android.app.NotificationManager
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlsState
import com.vayunmathur.watch.MainActivity
import com.vayunmathur.watch.platform.OpenOnPhoneNotifier
import com.vayunmathur.watch.platform.WatchRageshakeNotifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Feature-gap E2E for Watch (phone): the Media screen (`Route.Media`), all
 * [MediaControlsContent] UI states, notification channels/delivery, and the
 * watch rageshake dialog (Cancel & Save/Share actions).
 *
 * Uses [WatchE2eHarness] (`UiDevice` polling, deterministic fixtures, full
 * permission + setup preconditions).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    @Test
    fun mediaScreen_opensFromStatus_showsGrantOrSessions() {
        val device = WatchE2eHarness.launchMainActivity(setupComplete = true)
        WatchE2eHarness.clickText(device, WatchE2eHarness.MEDIA_CONTROLS)
        WatchE2eHarness.waitText(device, WatchE2eHarness.MEDIA_CONTROLS)

        val state =
            WatchE2eHarness.waitAnySelector(
                device,
                WatchE2eHarness.TIMEOUT_MS,
                "listener_needed" to By.text(WatchE2eHarness.LISTENER_NEEDED),
                "nothing_playing" to By.text(WatchE2eHarness.NOTHING_PLAYING),
                "playing" to By.textContains(WatchE2eHarness.PLAYING),
                "paused" to By.textContains(WatchE2eHarness.PAUSED),
            )
        assertTrue(
            "media screen showed neither its grant state nor a session state: $state",
            state in setOf("listener_needed", "nothing_playing", "playing", "paused"),
        )
        if (state == "listener_needed") {
            WatchE2eHarness.waitText(device, WatchE2eHarness.GRANT_LISTENER)
        }
        WatchE2eHarness.clickDesc(device, WatchE2eHarness.BACK_DESC)
        WatchE2eHarness.waitText(device, WatchE2eHarness.REGISTERED_APPS)
        assertEquals(WatchE2eHarness.packageName, device.currentPackageName)
    }

    @Test
    fun mediaGrant_opensListenerSettingsOrHonestUnavailable() {
        val device = WatchE2eHarness.launchMainActivity(setupComplete = true)
        WatchE2eHarness.clickText(device, WatchE2eHarness.MEDIA_CONTROLS)
        WatchE2eHarness.waitText(device, WatchE2eHarness.MEDIA_CONTROLS)

        val grant = device.wait(Until.findObject(By.text(WatchE2eHarness.GRANT_LISTENER)), WatchE2eHarness.SHORT_MS)
        if (grant == null) {
            // Already granted via AppPermissionsGate: the session state is the
            // honest outcome and no grant trampoline is rendered.
            WatchE2eHarness.waitAnySelector(
                device,
                WatchE2eHarness.TIMEOUT_MS,
                "nothing_playing" to By.text(WatchE2eHarness.NOTHING_PLAYING),
                "playing" to By.textContains(WatchE2eHarness.PLAYING),
                "paused" to By.textContains(WatchE2eHarness.PAUSED),
            )
            assertEquals(WatchE2eHarness.packageName, device.currentPackageName)
            return
        }
        grant.click()
        Thread.sleep(WatchE2eHarness.CLICK_SETTLE_MS)
        if (device.currentPackageName == WatchE2eHarness.packageName) {
            WatchE2eHarness.waitAnySelector(
                device,
                WatchE2eHarness.TIMEOUT_MS,
                "unavailable" to By.text(WatchE2eHarness.SETTINGS_UNAVAILABLE),
                "media_controls" to By.text(WatchE2eHarness.MEDIA_CONTROLS),
            )
        } else {
            assertNotEquals(WatchE2eHarness.packageName, device.currentPackageName)
            device.pressBack()
            WatchE2eHarness.waitText(device, WatchE2eHarness.MEDIA_CONTROLS)
        }
        assertEquals(WatchE2eHarness.packageName, device.currentPackageName)
    }

    @Test
    fun mediaControls_deterministicStates_ungrantedEmptyAndActiveSessions() {
        var currentState by mutableStateOf(
            MediaControlsState(
                sessions = emptyList(),
                activeSessionId = "",
                listenerGranted = false,
                volume = 0,
                maxVolume = 0,
            ),
        )
        val grantClicked = AtomicBoolean(false)
        val backClicked = AtomicBoolean(false)

        WatchE2eHarness.withComposeHost(
            content = {
                MediaControlsContent(
                    state = currentState,
                    onGrantListener = { grantClicked.set(true) },
                    onNavigateBack = { backClicked.set(true) },
                )
            },
        ) { device ->
            // 1) Missing listener access + empty sessions + maxVolume == 0 (no volume line).
            WatchE2eHarness.waitText(device, WatchE2eHarness.MEDIA_CONTROLS)
            WatchE2eHarness.waitText(device, WatchE2eHarness.LISTENER_NEEDED)
            WatchE2eHarness.waitText(device, WatchE2eHarness.NOTHING_PLAYING)
            assertNull(
                "volume line should be hidden when maxVolume == 0",
                device.findObject(By.textStartsWith(WatchE2eHarness.VOLUME_PREFIX)),
            )
            WatchE2eHarness.clickText(device, WatchE2eHarness.GRANT_LISTENER)
            assertTrue("Allow notification access button did not invoke onGrantListener", grantClicked.get())

            // 2) Listener granted + Playing, Paused, and title-less fallback sessions + Volume line.
            WatchE2eHarness.instrumentation.runOnMainSync {
                currentState = WatchE2eHarness.SAMPLE_MEDIA_PLAYING_STATE
            }
            WatchE2eHarness.waitText(device, "Starlight")
            WatchE2eHarness.waitText(device, "Synthwave Trio")
            WatchE2eHarness.waitText(device, "Music · Playing")
            WatchE2eHarness.waitText(device, "Daily Brief")
            WatchE2eHarness.waitText(device, "News Desk")
            WatchE2eHarness.waitText(device, "Podcasts · Paused")
            WatchE2eHarness.waitText(device, "Radio")
            WatchE2eHarness.waitText(device, WatchE2eHarness.PLAYING)
            WatchE2eHarness.waitText(device, "Volume 7 of 15")
            assertNull(
                "listener-needed card should disappear once listenerGranted is true",
                device.findObject(By.text(WatchE2eHarness.LISTENER_NEEDED)),
            )

            // 3) Back navigation callback.
            WatchE2eHarness.clickDesc(device, WatchE2eHarness.BACK_DESC)
            assertTrue("Back button did not invoke onNavigateBack", backClicked.get())
        }
    }

    @Test
    fun notifications_andRageshakeDialog_cancelDismissAndActionControls() {
        WatchE2eHarness.grantAllPermissions()
        val ctx = WatchE2eHarness.targetContext
        val notificationManager = ctx.getSystemService(NotificationManager::class.java)
        assertNotNull("NotificationManager unavailable", notificationManager)

        // 1) Open-on-phone fallback notification posts cleanly with POST_NOTIFICATIONS granted.
        val launchSelf =
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val posted =
            OpenOnPhoneNotifier.post(
                context = ctx,
                targetPackage = WatchE2eHarness.packageName,
                entityId = "e2e-entity-1",
                launchIntent = launchSelf,
            )
        assertTrue("OpenOnPhoneNotifier.post failed despite POST_NOTIFICATIONS grant", posted)
        assertNotNull(
            "watch_open_on_phone notification channel was not created",
            requireNotNull(notificationManager).getNotificationChannel(OpenOnPhoneNotifier.CHANNEL_ID),
        )

        // 2) Watch rageshake relay notification posts cleanly.
        WatchRageshakeNotifier.post(ctx)
        assertNotNull(
            "watch_rageshake notification channel was not created",
            notificationManager.getNotificationChannel("watch_rageshake"),
        )
        notificationManager.cancelAll()

        // 3) Launching MainActivity with EXTRA_OPEN_RAGESHAKE opens the Rageshake dialog;
        // verify description input, Save/Share/Add-media actions, and Cancel dismiss.
        val device =
            WatchE2eHarness.launchMainActivity(
                setupComplete = true,
                expectedLanding = WatchE2eHarness.RAGESHAKE_TITLE,
                configureIntent = { intent ->
                    intent.putExtra(WatchRageshakeNotifier.EXTRA_OPEN_RAGESHAKE, true)
                },
            )
        WatchE2eHarness.waitText(device, WatchE2eHarness.RAGESHAKE_TITLE)
        val descField = WatchE2eHarness.findEditField(device, WatchE2eHarness.RAGESHAKE_DESCRIPTION_LABEL)
        descField.click()
        descField.setText("Watch sync stalled after reconnect")
        WatchE2eHarness.waitText(device, "Watch sync stalled after reconnect")
        assertNotNull(
            "Attachments section missing in Rageshake dialog",
            WatchE2eHarness.scrollToObject(device, By.text(WatchE2eHarness.RAGESHAKE_ATTACHMENTS)),
        )
        assertNotNull(
            "Add image, video, or audio action missing in Rageshake dialog",
            WatchE2eHarness.scrollToObject(device, By.text(WatchE2eHarness.RAGESHAKE_ADD_MEDIA)),
        )
        assertNotNull(
            "Share button missing in Rageshake dialog",
            WatchE2eHarness.scrollToObject(device, By.text(WatchE2eHarness.RAGESHAKE_SHARE)),
        )
        assertNotNull(
            "Save button missing in Rageshake dialog",
            WatchE2eHarness.scrollToObject(device, By.text(WatchE2eHarness.RAGESHAKE_SAVE)),
        )
        assertTrue(
            "Share button should be enabled",
            WatchE2eHarness.isControlEnabled(device, By.text(WatchE2eHarness.RAGESHAKE_SHARE)) == true,
        )
        assertTrue(
            "Save button should be enabled",
            WatchE2eHarness.isControlEnabled(device, By.text(WatchE2eHarness.RAGESHAKE_SAVE)) == true,
        )

        // Dialog Cancel dismisses the sheet and leaves Watch status visible.
        WatchE2eHarness.clickText(device, WatchE2eHarness.RAGESHAKE_CANCEL)
        assertTrue(
            "Rageshake dialog did not dismiss on Cancel",
            WatchE2eHarness.pollUntil(WatchE2eHarness.SHORT_MS) {
                device.findObject(By.text(WatchE2eHarness.RAGESHAKE_TITLE)) == null
            },
        )
        WatchE2eHarness.waitText(device, WatchE2eHarness.WATCH_FACES)
        assertEquals(WatchE2eHarness.packageName, device.currentPackageName)
    }
}
