package com.vayunmathur.share.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.share.network.transport.Connection
import com.vayunmathur.share.platform.SendUiState
import com.vayunmathur.share.platform.ShareActions
import com.vayunmathur.share.platform.discovery.DiscoverySource
import com.vayunmathur.share.platform.discovery.NearbyDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * On-device E2E coverage for the share-sheet popup entry (`SharePopupActivity`,
 * `SharePopupSheet`, `SharePopupContent`, `SharePopupBody`) and `ShareIntentContract`
 * validation across `ACTION_SEND`, `ACTION_SEND_MULTIPLE`, invalid/disallowed intents,
 * permission-denied recovery, device selection, and back dismissal.
 */
@RunWith(AndroidJUnit4::class)
class SharePopupE2eTest {
    private class RecordingPopupActions : ShareActions {
        val connected = CopyOnWriteArrayList<NearbyDevice>()

        override fun startScan() {}

        override fun stopScan() {}

        override fun connectToDevice(device: NearbyDevice) {
            connected += device
        }

        override fun setOutgoingUris(uris: List<Uri>) {}

        override fun clearOutgoing() {}

        override fun disconnect(connection: Connection) {}
    }

    @Test
    fun popupActivity_actionSendText_stagesTextFileAndDismissesOnBack() {
        ShareE2eHarness.grantAllRequestedPermissions()
        val context = ShareE2eHarness.instrumentation().targetContext
        val device = ShareE2eHarness.device()
        val intent =
            Intent(context, SharePopupActivity::class.java).apply {
                action = Intent.ACTION_SEND
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, "Offline share text payload")
            }

        ActivityScenario.launch<SharePopupActivity>(intent).use { scenario ->
            ShareE2eHarness.waitForText(device, ShareE2eHarness.POPUP_TITLE)
            ShareE2eHarness.waitForText(device, "1 file selected")
            ShareE2eHarness.waitForText(device, "• shared_text.txt")

            // Popup summary is read-only: no Pick files / Clear controls.
            assertNull(device.findObject(By.text(ShareE2eHarness.PICK_FILES_LABEL)))
            assertNull(device.findObject(By.text(ShareE2eHarness.CLEAR_LABEL)))

            device.pressBack()
            assertTrue(
                "SharePopupActivity did not finish on Back press",
                ShareE2eHarness.pollUntil { scenario.state == Lifecycle.State.DESTROYED },
            )
        }
    }

    @Test
    fun popupActivity_actionSendSingleFileUri_displaysStagedFilename() {
        ShareE2eHarness.grantAllRequestedPermissions()
        val context = ShareE2eHarness.instrumentation().targetContext
        val device = ShareE2eHarness.device()
        val dir = File(context.cacheDir, "e2e_popup_single").apply { mkdirs() }
        val file = File(dir, "report.pdf").apply { writeText("deterministic-pdf-stub") }

        try {
            val intent =
                Intent(context, SharePopupActivity::class.java).apply {
                    action = Intent.ACTION_SEND
                    type = "application/pdf"
                    putExtra(Intent.EXTRA_STREAM, Uri.fromFile(file))
                }
            ActivityScenario.launch<SharePopupActivity>(intent).use { scenario ->
                ShareE2eHarness.waitForText(device, ShareE2eHarness.POPUP_TITLE)
                ShareE2eHarness.waitForText(device, "1 file selected")
                ShareE2eHarness.waitForText(device, "• report.pdf")

                device.pressBack()
                assertTrue(ShareE2eHarness.pollUntil { scenario.state == Lifecycle.State.DESTROYED })
            }
        } finally {
            file.delete()
            dir.delete()
        }
    }

    @Test
    fun popupActivity_actionSendMultiple_showsThreeFilesAndOverflowCounter() {
        ShareE2eHarness.grantAllRequestedPermissions()
        val context = ShareE2eHarness.instrumentation().targetContext
        val device = ShareE2eHarness.device()
        val dir = File(context.cacheDir, "e2e_popup_multi").apply { mkdirs() }
        val files =
            (1..5).map { idx ->
                File(dir, "multi_$idx.txt").apply { writeText("payload-$idx") }
            }

        try {
            val uris = ArrayList(files.map { Uri.fromFile(it) })
            val intent =
                Intent(context, SharePopupActivity::class.java).apply {
                    action = Intent.ACTION_SEND_MULTIPLE
                    type = "text/plain"
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                }
            ActivityScenario.launch<SharePopupActivity>(intent).use { scenario ->
                ShareE2eHarness.waitForText(device, ShareE2eHarness.POPUP_TITLE)
                ShareE2eHarness.waitForText(device, "5 files selected")
                ShareE2eHarness.waitForText(device, "• multi_1.txt")
                ShareE2eHarness.waitForText(device, "• multi_2.txt")
                ShareE2eHarness.waitForText(device, "• multi_3.txt")
                ShareE2eHarness.waitForText(device, "+2 more")
                assertNull(
                    "fourth file must be folded into popup overflow counter",
                    device.findObject(By.text("• multi_4.txt")),
                )

                device.pressBack()
                assertTrue(ShareE2eHarness.pollUntil { scenario.state == Lifecycle.State.DESTROYED })
            }
        } finally {
            files.forEach { it.delete() }
            dir.delete()
        }
    }

    @Test
    fun popupActivity_disallowedUriAndBlankTextIntents_showNoFilesSelected() {
        ShareE2eHarness.grantAllRequestedPermissions()
        val context = ShareE2eHarness.instrumentation().targetContext
        val device = ShareE2eHarness.device()

        // 1. Disallowed https:// URI rejected by ShareIntentContract.
        val disallowedIntent =
            Intent(context, SharePopupActivity::class.java).apply {
                action = Intent.ACTION_SEND
                type = "*/*"
                putExtra(Intent.EXTRA_STREAM, "https://example.invalid/secret.txt".toUri())
            }
        ActivityScenario.launch<SharePopupActivity>(disallowedIntent).use {
            ShareE2eHarness.waitForText(device, ShareE2eHarness.POPUP_TITLE)
            ShareE2eHarness.waitForText(device, ShareE2eHarness.NO_FILES_SELECTED)
            device.pressBack()
        }

        // 2. Blank EXTRA_TEXT rejected by ShareIntentContract.
        val blankTextIntent =
            Intent(context, SharePopupActivity::class.java).apply {
                action = Intent.ACTION_SEND
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, "   \n  ")
            }
        ActivityScenario.launch<SharePopupActivity>(blankTextIntent).use {
            ShareE2eHarness.waitForText(device, ShareE2eHarness.POPUP_TITLE)
            ShareE2eHarness.waitForText(device, ShareE2eHarness.NO_FILES_SELECTED)
            device.pressBack()
        }
    }

    @Test
    fun popupContent_permissionsDenied_grantRecoversToScanning() {
        val device = ShareE2eHarness.device()
        var permissionsDenied by mutableStateOf(true)
        var uiState by mutableStateOf(
            SendUiState(
                isScanning = false,
                outgoingUris = listOf("content://e2e.share/files/1".toUri()),
                outgoingDisplayNames = listOf("ticket.pdf"),
            ),
        )
        val grantRequests = AtomicInteger(0)

        ShareE2eHarness
            .launchCompose {
                SharePopupContent(
                    uiState = uiState,
                    actions = ShareActions.Noop,
                    permissionsDenied = permissionsDenied,
                    onDismiss = {},
                    onRequestPermissions = {
                        grantRequests.incrementAndGet()
                        permissionsDenied = false
                        uiState = uiState.copy(isScanning = true)
                    },
                )
            }.use {
                ShareE2eHarness.waitForText(device, ShareE2eHarness.POPUP_TITLE)
                ShareE2eHarness.waitForText(device, "1 file selected")
                ShareE2eHarness.waitForText(device, "• ticket.pdf")
                ShareE2eHarness.waitForText(device, ShareE2eHarness.POPUP_PERMISSION_NEEDED)
                ShareE2eHarness.waitForText(device, ShareE2eHarness.PERMISSION_GRANT_LABEL)

                ShareE2eHarness.clickText(device, ShareE2eHarness.PERMISSION_GRANT_LABEL)

                assertTrue(
                    "Grant button did not invoke onRequestPermissions",
                    ShareE2eHarness.pollUntil { grantRequests.get() == 1 },
                )
                ShareE2eHarness.waitForTextGone(device, ShareE2eHarness.POPUP_PERMISSION_NEEDED)
                ShareE2eHarness.waitForText(device, ShareE2eHarness.SCANNING_LABEL)
            }
    }

    @Test
    fun popupContent_idleEmptyDevicesAndSelectionAndBackDismiss() {
        val device = ShareE2eHarness.device()
        val connectable =
            NearbyDevice(
                endpointId = "OFF1",
                endpointName = "Office Pixel",
                host = "192.168.1.77",
                port = 41234,
                source = DiscoverySource.Nsd,
            )
        val bleOnly =
            NearbyDevice(
                endpointId = "BLE9",
                endpointName = "BLE Beacon",
                source = DiscoverySource.Ble,
            )
        var uiState by mutableStateOf(
            SendUiState(
                isScanning = false,
                discoveredDevices = emptyList(),
                outgoingUris = listOf("content://e2e.share/files/1".toUri()),
                outgoingDisplayNames = listOf("photo.jpg"),
            ),
        )
        val actions = RecordingPopupActions()
        val dismissals = AtomicInteger(0)

        ShareE2eHarness
            .launchCompose {
                SharePopupContent(
                    uiState = uiState,
                    actions = actions,
                    permissionsDenied = false,
                    onDismiss = { dismissals.incrementAndGet() },
                )
            }.use { scenario ->
                ShareE2eHarness.waitForText(device, ShareE2eHarness.POPUP_TITLE)
                ShareE2eHarness.waitForText(device, ShareE2eHarness.NO_DEVICES_FOUND)

                scenario.onActivity {
                    uiState = uiState.copy(discoveredDevices = listOf(connectable, bleOnly))
                }
                ShareE2eHarness.waitForText(device, "Office Pixel")
                ShareE2eHarness.waitForText(device, ShareE2eHarness.SOURCE_WIFI)
                ShareE2eHarness.waitForText(device, "BLE Beacon")
                ShareE2eHarness.waitForText(device, ShareE2eHarness.WAITING_FOR_NETWORK)
                ShareE2eHarness.waitForText(device, ShareE2eHarness.SOURCE_BLUETOOTH)

                // Non-connectable BLE row ignores click; connectable NSD row fires connectToDevice.
                ShareE2eHarness.clickText(device, "BLE Beacon")
                assertEquals(0, actions.connected.size)

                ShareE2eHarness.clickText(device, "Office Pixel")
                assertTrue(
                    "connectToDevice was not called for Office Pixel",
                    ShareE2eHarness.pollUntil { actions.connected.contains(connectable) },
                )

                // Back press dismisses ModalBottomSheet and triggers onDismiss.
                device.pressBack()
                assertTrue(
                    "ModalBottomSheet did not call onDismiss on Back press",
                    ShareE2eHarness.pollUntil { dismissals.get() >= 1 },
                )
            }
    }
}
