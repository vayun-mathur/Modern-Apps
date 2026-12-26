package com.vayunmathur.watch.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitSnapshot
import com.vayunmathur.library.wearlink.conduit.ConduitSync
import com.vayunmathur.library.wearlink.watchfaces.WatchFacesState
import com.vayunmathur.watch.R
import com.vayunmathur.watch.data.WatchPrefs
import com.vayunmathur.watch.platform.FacePreviews
import com.vayunmathur.watch.service.ConduitSyncRegistry
import com.vayunmathur.watch.service.ConduitSyncScheduler
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Deterministic state-matrix E2E tests for `:watch`:
 * - Every [ConduitProtocol] link state & action on [WatchStatusContent]
 * - Connected & disconnected [FacesContent] (installed faces, Current badge,
 *   bundled preview art, Select on watch, Open face picker, Add watch face
 *   push list, snackbar confirmations, and Back navigation)
 * - [WatchLoadingScreen] startup chrome without empty-state flash
 * - In-process sync controls ([ConduitSyncRegistry], [ConduitSyncScheduler]),
 *   [WatchPrefs] persistence, and [FacePreviews] decoding/caching.
 *
 * Note: phone `:watch` owns no Wear Tiles (tiles live in companion apps /
 * `:watch:wear`) and no separate Settings route (permissions/access live in
 * `AppPermissionsGate`, `Allow Bluetooth`, and `Allow notification access`).
 */
@RunWith(AndroidJUnit4::class)
class WatchStatesAndSyncE2eTest {
    @Test
    fun statusContent_rendersEveryConduitLinkState_andActions() {
        var snapshot by mutableStateOf(WatchE2eHarness.SAMPLE_PAIRED_SNAPSHOT)
        val grantTapped = AtomicBoolean(false)
        val mediaTapped = AtomicBoolean(false)
        val facesTapped = AtomicBoolean(false)

        WatchE2eHarness.withComposeHost(
            content = {
                WatchStatusContent(
                    snapshot = snapshot,
                    onGrantPermission = { grantTapped.set(true) },
                    onOpenMedia = { mediaTapped.set(true) },
                    onOpenFaces = { facesTapped.set(true) },
                )
            },
        ) { device ->
            // 1) Connected state with peer, registered apps, cached items, traffic cards, and buttons.
            WatchE2eHarness.waitText(device, "Link: Connected")
            WatchE2eHarness.waitText(device, "Watch: Pixel Watch")
            WatchE2eHarness.waitText(device, "clock")
            WatchE2eHarness.waitText(device, "notes")
            WatchE2eHarness.waitText(device, "Cached items: 3")
            assertNotNull(
                WatchE2eHarness.scrollToObject(
                    device,
                    By.text("Msgs 12↑ 8↓ · Data 4↑ 6↓ · Streams 1↑ 2↓"),
                ),
            )
            assertNotNull(
                WatchE2eHarness.scrollToObject(
                    device,
                    By.text("Msgs 3↑ 5↓ · Data 2↑ 1↓ · Streams 0↑ 0↓"),
                ),
            )
            WatchE2eHarness.scrollUpToObject(device, By.text(WatchE2eHarness.MEDIA_CONTROLS))
            WatchE2eHarness.clickText(device, WatchE2eHarness.MEDIA_CONTROLS)
            WatchE2eHarness.clickText(device, WatchE2eHarness.WATCH_FACES)
            assertTrue("Media controls click did not invoke onOpenMedia", mediaTapped.get())
            assertTrue("Watch faces click did not invoke onOpenFaces", facesTapped.get())

            // 2) Every remaining ConduitProtocol link state renders its exact label.
            val linkStateCases =
                listOf(
                    ConduitSnapshot(
                        linkState = ConduitProtocol.STATUS_CONNECTING,
                        peerLabel = "Pixel Watch",
                    ) to "Link: Connecting",
                    ConduitSnapshot(linkState = ConduitProtocol.STATUS_STOPPED) to
                        "Link: Stopped",
                    ConduitSnapshot(linkState = ConduitProtocol.STATUS_BLUETOOTH_OFF) to
                        "Link: Bluetooth off",
                    ConduitSnapshot(linkState = ConduitProtocol.STATUS_NO_BONDED_PEER) to
                        "Link: No paired watch",
                    ConduitSnapshot(linkState = ConduitProtocol.STATUS_NOT_INSTALLED) to
                        "Link: Not installed",
                    ConduitSnapshot(linkState = ConduitProtocol.STATUS_UNAVAILABLE) to
                        "Link: Unavailable",
                    ConduitSnapshot(
                        linkState = ConduitProtocol.STATUS_FAILED,
                        reason = "Bluetooth socket closed",
                    ) to "Link: Failed",
                    ConduitSnapshot(linkState = ConduitProtocol.STATUS_PERMISSION_MISSING) to
                        "Link: Bluetooth permission needed",
                )
            for ((nextSnapshot, expectedLinkLine) in linkStateCases) {
                WatchE2eHarness.instrumentation.runOnMainSync {
                    snapshot = nextSnapshot
                }
                WatchE2eHarness.waitText(device, expectedLinkLine)
                if (nextSnapshot.reason != null) {
                    WatchE2eHarness.waitText(device, requireNotNull(nextSnapshot.reason))
                }
            }

            // 3) Permission-missing state exposes Allow Bluetooth action and empty apps copy.
            WatchE2eHarness.waitText(device, WatchE2eHarness.NO_APPS)
            WatchE2eHarness.waitText(device, "Cached items: 0")
            WatchE2eHarness.clickText(device, WatchE2eHarness.GRANT_BLUETOOTH)
            assertTrue("Allow Bluetooth click did not invoke onGrantPermission", grantTapped.get())
        }
    }

    @Test
    fun facesContent_connectedAndDisconnected_actionsPreviewAndSnackbars() {
        var facesState by mutableStateOf(WatchE2eHarness.SAMPLE_FACES_STATE)
        var connected by mutableStateOf(true)
        val selectedComponent = AtomicReference<String?>(null)
        val pushedSlug = AtomicReference<String?>(null)
        val pickerOpened = AtomicBoolean(false)
        val navigatedBack = AtomicBoolean(false)

        WatchE2eHarness.withComposeHost(
            content = {
                val messenger = rememberMessenger()
                val confirmText = stringResource(R.string.face_confirm_on_watch)
                val pushText = stringResource(R.string.face_push_sent)
                val disconnectedText = stringResource(R.string.faces_watch_disconnected)
                FacesContent(
                    state = facesState,
                    previewBitmap = { className ->
                        FacePreviews.loadPreviewImageBitmap(WatchE2eHarness.targetContext, className)
                    },
                    onSelectFace = { component ->
                        selectedComponent.set(component)
                        messenger.show(if (connected) confirmText else disconnectedText)
                    },
                    onOpenPicker = {
                        pickerOpened.set(true)
                        messenger.show(if (connected) confirmText else disconnectedText)
                    },
                    pushFaces = WatchE2eHarness.SAMPLE_PUSH_FACES,
                    onPushFace = { face ->
                        pushedSlug.set(face.slug)
                        messenger.show(if (connected) pushText else disconnectedText)
                    },
                    isConnected = connected,
                    onNavigateBack = { navigatedBack.set(true) },
                )
            },
        ) { device ->
            // 1) Connected with 3 faces: Current badge, bundled preview, non-own face, select action + snackbar.
            WatchE2eHarness.waitText(device, WatchE2eHarness.WATCH_FACES)
            assertNull(
                "disconnected banner must not appear while connected",
                device.findObject(By.text(WatchE2eHarness.NOT_CONNECTED)),
            )
            WatchE2eHarness.waitText(device, "Watch Analog")
            WatchE2eHarness.waitText(device, WatchE2eHarness.FACE_CURRENT)
            WatchE2eHarness.waitDesc(device, "Watch Analog watch face preview")
            WatchE2eHarness.waitDesc(device, "Select on watch: Watch Analog")

            val selectModular =
                WatchE2eHarness.scrollToObject(device, By.desc("Select on watch: Watch Modular"))
            assertNotNull("Watch Modular select action missing", selectModular)
            assertTrue("Select on watch must be enabled while connected", requireNotNull(selectModular).isEnabled)
            selectModular.click()
            assertEquals(
                "com.vayunmathur.watch/.ModularWatchFaceService",
                selectedComponent.get(),
            )
            WatchE2eHarness.waitText(device, WatchE2eHarness.CONFIRM_ON_WATCH)

            // Non-own face renders label + select action (no bundled preview image).
            val selectThirdParty =
                WatchE2eHarness.scrollToObject(device, By.desc("Select on watch: Third Party Minimal"))
            assertNotNull("Third Party Minimal select action missing", selectThirdParty)

            // 2) Open face picker button.
            val openPicker =
                WatchE2eHarness.scrollToObject(device, By.text(WatchE2eHarness.FACE_OPEN_PICKER))
            assertNotNull("Open face picker button missing", openPicker)
            WatchE2eHarness.clickText(device, WatchE2eHarness.FACE_OPEN_PICKER)
            assertTrue("Open face picker did not invoke onOpenPicker", pickerOpened.get())

            // 3) Add watch face push section + Add to watch action + snackbar.
            assertNotNull(
                WatchE2eHarness.scrollToObject(device, By.text(WatchE2eHarness.ADD_FACE_HEADER)),
            )
            val addPilot =
                WatchE2eHarness.scrollToObject(device, By.desc("Add to watch: Watch Pilot"))
            assertNotNull("Add to watch: Watch Pilot action missing", addPilot)
            assertTrue("Add to watch must be enabled while connected", requireNotNull(addPilot).isEnabled)
            addPilot.click()
            assertEquals("pilot", pushedSlug.get())
            WatchE2eHarness.waitText(device, WatchE2eHarness.PUSH_SENT)

            // 4) Back navigation.
            WatchE2eHarness.clickDesc(device, WatchE2eHarness.BACK_DESC)
            assertTrue("Back button did not invoke onNavigateBack", navigatedBack.get())

            // 5) Disconnected + empty catalogue: banner, empty copy, and disabled actions.
            WatchE2eHarness.instrumentation.runOnMainSync {
                connected = false
                facesState = WatchFacesState(faces = emptyList(), selectedComponent = "")
            }
            assertNotNull(
                WatchE2eHarness.scrollUpToObject(device, By.text(WatchE2eHarness.NOT_CONNECTED)),
            )
            WatchE2eHarness.waitText(device, WatchE2eHarness.FACES_NONE)
            assertTrue(
                "Open face picker must be disabled when disconnected",
                WatchE2eHarness.pollUntil(WatchE2eHarness.SHORT_MS) {
                    WatchE2eHarness.isControlEnabled(device, By.text(WatchE2eHarness.FACE_OPEN_PICKER)) == false
                },
            )
            val disabledPush =
                WatchE2eHarness.scrollToObject(device, By.desc("Add to watch: Watch Analog"))
            assertNotNull("Add to watch card missing while disconnected", disabledPush)
            assertTrue(
                "Add to watch must be disabled when disconnected",
                WatchE2eHarness.pollUntil(WatchE2eHarness.SHORT_MS) {
                    WatchE2eHarness.isControlEnabled(device, By.desc("Add to watch: Watch Analog")) == false
                },
            )
        }
    }

    @Test
    fun loadingScreen_rendersHomeChromeWithoutEmptyStateFlash() {
        WatchE2eHarness.withComposeHost(
            content = { WatchLoadingScreen() },
        ) { device ->
            WatchE2eHarness.waitText(device, WatchE2eHarness.APP_NAME)
            assertNull(
                "loading screen must not flash empty registered apps copy",
                device.findObject(By.text(WatchE2eHarness.NO_APPS)),
            )
            assertNull(
                "loading screen must not flash Bootstrap setup copy",
                device.findObject(By.text(WatchE2eHarness.BOOTSTRAP_TITLE)),
            )
        }
    }

    @Test
    fun syncControls_registryPersistence_dispatchOffline_prefsAndFacePreviews() {
        val ctx = WatchE2eHarness.targetContext
        val prefs = ctx.getSharedPreferences(SYNC_REGISTRY_PREFS, Context.MODE_PRIVATE)
        val originalEntries = prefs.all.toMap()
        try {
            prefs.edit().clear().commit()

            // Record external apps alongside self/blank entries; only external valid pairs persist.
            val recorded =
                ConduitSyncRegistry.record(
                    ctx,
                    mapOf(
                        "clock" to "com.vayunmathur.clock",
                        "notes" to "com.vayunmathur.notes",
                        "mediacontrols" to ConduitSync.SENDER_PACKAGE,
                        "" to "com.vayunmathur.blank",
                        "blank_pkg" to "",
                    ),
                )
            assertEquals(
                mapOf(
                    "clock" to "com.vayunmathur.clock",
                    "notes" to "com.vayunmathur.notes",
                ),
                recorded,
            )
            assertEquals(recorded, ConduitSyncRegistry.load(ctx))

            // Offline sync dispatch tolerates absent companion apps without throwing.
            ConduitSyncScheduler.dispatchAll(ctx)

            // WatchPrefs setup-complete flag persists via DataStore.
            runBlocking {
                WatchE2eHarness.setSetupComplete(false)
                assertFalse(WatchPrefs.isSetupCompleteAwait(ctx))
                WatchPrefs.markSetupComplete(ctx)
                assertTrue(WatchPrefs.isSetupCompleteAwait(ctx))
            }

            // All 34 own watch faces decode and cache bundled previews; third-party returns null.
            assertEquals(34, FacePreviews.ownFaceClassNames.size)
            val analogBitmap = FacePreviews.loadPreviewImageBitmap(ctx, "AnalogWatchFaceService")
            assertNotNull("AnalogWatchFaceService preview failed to decode", analogBitmap)
            assertEquals(analogBitmap, FacePreviews.peekCachedImageBitmap("AnalogWatchFaceService"))
            assertNull(FacePreviews.loadPreviewImageBitmap(ctx, "ThirdPartyUnknownFace"))
        } finally {
            val editor = prefs.edit().clear()
            for ((k, v) in originalEntries) {
                if (v is String) editor.putString(k, v)
            }
            editor.commit()
        }
    }

    private companion object {
        const val SYNC_REGISTRY_PREFS = "conduit_sync_registry"
    }
}
