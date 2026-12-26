package com.vayunmathur.share.ui

import android.Manifest
import android.app.Application
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.library.ui.AppPermissionsGate
import com.vayunmathur.library.ui.AppPermissionsSpec
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.PermissionRequirement
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberNavBackStack
import com.vayunmathur.share.Route
import com.vayunmathur.share.domain.protocol.ShareState
import com.vayunmathur.share.network.transport.Connection
import com.vayunmathur.share.platform.SendUiState
import com.vayunmathur.share.platform.ShareActions
import com.vayunmathur.share.platform.SharePermissions
import com.vayunmathur.share.platform.ShareViewModel
import com.vayunmathur.share.platform.discovery.DiscoverySource
import com.vayunmathur.share.platform.discovery.NearbyDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * On-device Compose + UiDevice E2E coverage across every Send screen state,
 * startup loading screen, permissions gate, `OutgoingFilesCard`, `DeviceRow`
 * transport/connectability variants, `TransferCard` states, and ViewModel
 * empty-selection feedback.
 */
@RunWith(AndroidJUnit4::class)
class ShareSendStatesE2eTest {
    private class RecordingActions(
        private val onStartScan: () -> Unit = {},
        private val onStopScan: () -> Unit = {},
        private val onConnect: (NearbyDevice) -> Unit = {},
        private val onClear: () -> Unit = {},
    ) : ShareActions {
        val startScans = AtomicInteger(0)
        val stopScans = AtomicInteger(0)
        val clears = AtomicInteger(0)
        val connectedDevices = CopyOnWriteArrayList<NearbyDevice>()

        override fun startScan() {
            startScans.incrementAndGet()
            onStartScan()
        }

        override fun stopScan() {
            stopScans.incrementAndGet()
            onStopScan()
        }

        override fun connectToDevice(device: NearbyDevice) {
            connectedDevices += device
            onConnect(device)
        }

        override fun setOutgoingUris(uris: List<Uri>) {}

        override fun clearOutgoing() {
            clears.incrementAndGet()
            onClear()
        }

        override fun disconnect(connection: Connection) {}
    }

    @Test
    fun loadingScreen_showsTopBarAndScanningDescription_hidesEmptyPrompts() {
        val device = ShareE2eHarness.device()
        ShareE2eHarness
            .launchCompose {
                ShareLoadingScreen()
            }.use {
                ShareE2eHarness.waitForText(device, ShareE2eHarness.APP_TITLE)
                ShareE2eHarness.waitForDesc(device, ShareE2eHarness.SCANNING_LABEL)
                assertNull(
                    "loading screen must not flash No devices found",
                    device.findObject(By.text(ShareE2eHarness.NO_DEVICES_FOUND)),
                )
                assertNull(
                    "loading screen must not show Pick files prompt",
                    device.findObject(By.text(ShareE2eHarness.PICK_FILES_LABEL)),
                )
                assertNull(
                    "loading screen must not render Nearby devices heading",
                    device.findObject(By.text(ShareE2eHarness.NEARBY_DEVICES_TITLE)),
                )
            }
    }

    @Test
    fun permissionsGate_missingPermissionShowsWall_grantedShowsSendContent() {
        ShareE2eHarness.grantAllRequestedPermissions()
        val device = ShareE2eHarness.device()
        var requireUngranted by mutableStateOf(true)

        ShareE2eHarness
            .launchCompose {
                // CAMERA is never declared in :share's manifest, so it is deterministically
                // ungranted without revoking runtime permissions (which kills the target process).
                val requirement =
                    if (requireUngranted) {
                        PermissionRequirement.Runtime(arrayOf(Manifest.permission.CAMERA))
                    } else {
                        PermissionRequirement.Runtime(SharePermissions.allSharePermissions())
                    }
                AppPermissionsGate(
                    spec =
                        AppPermissionsSpec(
                            title = "Allow Bluetooth, Wi-Fi, and notifications",
                            requirements = listOf(requirement),
                        ),
                ) {
                    ShareSendContent(
                        uiState = SendUiState(isScanning = false),
                        actions = ShareActions.Noop,
                    )
                }
            }.use { scenario ->
                ShareE2eHarness.waitForText(device, ShareE2eHarness.PERMISSION_GATE_TITLE)
                ShareE2eHarness.waitForText(device, ShareE2eHarness.PERMISSION_GRANT_LABEL)
                assertNull(
                    "gated send content must stay hidden while permissions are missing",
                    device.findObject(By.text(ShareE2eHarness.NEARBY_DEVICES_TITLE)),
                )

                scenario.onActivity { requireUngranted = false }

                ShareE2eHarness.waitForTextGone(device, ShareE2eHarness.PERMISSION_GATE_TITLE)
                ShareE2eHarness.waitForText(device, ShareE2eHarness.NEARBY_DEVICES_TITLE)
                ShareE2eHarness.waitForText(device, ShareE2eHarness.PICK_FILES_LABEL)
            }
    }

    @Test
    fun outgoingFilesCard_emptySingleOverflowAndClearTransitions() {
        val device = ShareE2eHarness.device()
        var state by mutableStateOf(SendUiState(isScanning = false))
        val actions =
            RecordingActions(
                onClear = {
                    state = state.copy(outgoingUris = emptyList(), outgoingDisplayNames = emptyList())
                },
            )

        ShareE2eHarness
            .launchCompose {
                ShareSendContent(uiState = state, actions = actions)
            }.use { scenario ->
                // 1. Empty state.
                ShareE2eHarness.waitForText(device, ShareE2eHarness.NO_FILES_SELECTED)
                ShareE2eHarness.waitForText(device, ShareE2eHarness.PICK_FILES_LABEL)
                assertNull(device.findObject(By.text(ShareE2eHarness.CLEAR_LABEL)))
                assertNull(device.findObject(By.text(ShareE2eHarness.ADD_FILES_LABEL)))

                // 2. Single file selected.
                scenario.onActivity {
                    state =
                        state.copy(
                            outgoingUris = listOf("content://e2e.share/files/1".toUri()),
                            outgoingDisplayNames = listOf("photo.jpg"),
                        )
                }
                ShareE2eHarness.waitForText(device, "1 file selected")
                ShareE2eHarness.waitForText(device, "• photo.jpg")
                ShareE2eHarness.waitForText(device, ShareE2eHarness.ADD_FILES_LABEL)
                ShareE2eHarness.waitForText(device, ShareE2eHarness.CLEAR_LABEL)

                // 3. Overflow state (> 5 files shows 5 names + "+2 more").
                val sevenUris = (1..7).map { "content://e2e.share/files/$it".toUri() }
                val sevenNames = (1..7).map { "doc_$it.pdf" }
                scenario.onActivity {
                    state = state.copy(outgoingUris = sevenUris, outgoingDisplayNames = sevenNames)
                }
                ShareE2eHarness.waitForText(device, "7 files selected")
                for (i in 1..5) {
                    ShareE2eHarness.waitForText(device, "• doc_$i.pdf")
                }
                ShareE2eHarness.waitForText(device, "+2 more")
                assertNull(
                    "sixth file must be folded into overflow counter",
                    device.findObject(By.text("• doc_6.pdf")),
                )

                // 4. Tapping Clear removes staged files and restores Pick files.
                ShareE2eHarness.clickText(device, ShareE2eHarness.CLEAR_LABEL)
                assertTrue(
                    "clearOutgoing callback did not run",
                    ShareE2eHarness.pollUntil { actions.clears.get() == 1 },
                )
                ShareE2eHarness.waitForText(device, ShareE2eHarness.NO_FILES_SELECTED)
                ShareE2eHarness.waitForText(device, ShareE2eHarness.PICK_FILES_LABEL)
                ShareE2eHarness.waitForTextGone(device, ShareE2eHarness.CLEAR_LABEL)
                assertNull(device.findObject(By.text("• doc_1.pdf")))
            }
    }

    @Test
    fun discoveryStates_scanToggleAndAllDeviceSourcesAndConnectability() {
        val device = ShareE2eHarness.device()
        val nsdPeer =
            NearbyDevice(
                endpointId = "NSD1",
                endpointName = "Pixel 9",
                host = "192.168.1.24",
                port = 39184,
                source = DiscoverySource.Nsd,
            )
        val blePeer =
            NearbyDevice(
                endpointId = "BLE1",
                endpointName = "ThinkPad X1",
                source = DiscoverySource.Ble,
            )
        val bothPeer =
            NearbyDevice(
                endpointId = "BTH1",
                endpointName = "Galaxy S24",
                host = "192.168.1.31",
                port = 41022,
                source = DiscoverySource.Both,
            )
        val airDropPeer =
            NearbyDevice(
                endpointId = "ADP1",
                endpointName = "MacBook Air",
                host = "192.168.1.44",
                port = 49152,
                source = DiscoverySource.AirDrop,
            )
        val unnamedPeer =
            NearbyDevice(
                endpointId = "Z9K2",
                endpointName = "",
                host = "192.168.1.50",
                port = 40000,
                source = DiscoverySource.Nsd,
            )

        var state by mutableStateOf(
            SendUiState(
                isScanning = true,
                discoveredDevices = emptyList(),
                outgoingUris = listOf("content://e2e.share/files/1".toUri()),
                outgoingDisplayNames = listOf("notes.txt"),
            ),
        )
        val actions =
            RecordingActions(
                onStartScan = { state = state.copy(isScanning = true) },
                onStopScan = { state = state.copy(isScanning = false) },
            )

        ShareE2eHarness
            .launchCompose {
                ShareSendContent(uiState = state, actions = actions)
            }.use { scenario ->
                // Empty scanning card -> Stop -> No devices found -> Scan -> Scanning…
                ShareE2eHarness.waitForText(device, ShareE2eHarness.STOP_LABEL)
                ShareE2eHarness.waitForText(device, ShareE2eHarness.SCANNING_LABEL)
                ShareE2eHarness.clickText(device, ShareE2eHarness.STOP_LABEL)
                ShareE2eHarness.waitForText(device, ShareE2eHarness.SCAN_LABEL)
                ShareE2eHarness.waitForText(device, ShareE2eHarness.NO_DEVICES_FOUND)
                assertEquals(1, actions.stopScans.get())

                ShareE2eHarness.clickText(device, ShareE2eHarness.SCAN_LABEL)
                ShareE2eHarness.waitForText(device, ShareE2eHarness.STOP_LABEL)
                ShareE2eHarness.waitForText(device, ShareE2eHarness.SCANNING_LABEL)
                assertEquals(1, actions.startScans.get())

                // Populate all 4 DiscoverySource types + blank endpointName fallback.
                scenario.onActivity {
                    state =
                        state.copy(
                            discoveredDevices = listOf(nsdPeer, blePeer, bothPeer, airDropPeer, unnamedPeer),
                        )
                }
                ShareE2eHarness.waitForText(device, "Pixel 9")
                ShareE2eHarness.waitForText(device, "192.168.1.24:39184")
                ShareE2eHarness.waitForText(device, ShareE2eHarness.SOURCE_WIFI)

                ShareE2eHarness.waitForText(device, "ThinkPad X1")
                ShareE2eHarness.waitForText(device, ShareE2eHarness.WAITING_FOR_NETWORK)
                ShareE2eHarness.waitForText(device, ShareE2eHarness.SOURCE_BLUETOOTH)

                ShareE2eHarness.waitForText(device, "Galaxy S24")
                ShareE2eHarness.waitForText(device, "192.168.1.31:41022")
                ShareE2eHarness.waitForText(device, ShareE2eHarness.SOURCE_BOTH)

                // Non-connectable BLE-only device must ignore clicks.
                ShareE2eHarness.clickText(device, "ThinkPad X1")
                assertEquals(
                    "non-connectable BLE-only device must not trigger connectToDevice",
                    0,
                    actions.connectedDevices.size,
                )

                // Connectable NSD device triggers connectToDevice.
                ShareE2eHarness.clickText(device, "Pixel 9")
                assertTrue(
                    "tapping connectable NSD device did not invoke connectToDevice",
                    ShareE2eHarness.pollUntil { actions.connectedDevices.contains(nsdPeer) },
                )

                // Scroll to verify AirDrop row and blank-name endpointId fallback row.
                scrollUntilTextVisible(device, "MacBook Air")
                ShareE2eHarness.waitForText(device, "192.168.1.44:49152")
                ShareE2eHarness.waitForText(device, ShareE2eHarness.SOURCE_AIRDROP)
                ShareE2eHarness.clickText(device, "MacBook Air")
                assertTrue(
                    "tapping AirDrop device did not invoke connectToDevice",
                    ShareE2eHarness.pollUntil { actions.connectedDevices.contains(airDropPeer) },
                )

                scrollUntilTextVisible(device, "Z9K2")
                ShareE2eHarness.waitForText(device, "192.168.1.50:40000")
            }
    }

    @Test
    fun transferCard_allStatesAndActionButtonsInvokeDisconnect() {
        val device = ShareE2eHarness.device()
        var currentState by mutableStateOf(ShareState.Handshaking)
        var bytesSent by mutableStateOf(0L)
        var errorText by mutableStateOf<String?>(null)
        val disconnects = mutableIntStateOf(0)

        ShareE2eHarness
            .launchCompose {
                Box(Modifier.fillMaxSize()) {
                    TransferCard(
                        endpoint = "Pixel 9",
                        state = currentState,
                        bytesSent = bytesSent,
                        error = errorText,
                        onDisconnect = { disconnects.intValue++ },
                    )
                }
            }.use { scenario ->
                // 1. Handshaking -> Connecting… + progress bar + Cancel.
                ShareE2eHarness.waitForText(device, "Sending to Pixel 9")
                ShareE2eHarness.waitForText(device, ShareE2eHarness.CONNECTING_LABEL)
                ShareE2eHarness.waitForDesc(device, ShareE2eHarness.TRANSFER_PROGRESS_DESC)
                ShareE2eHarness.clickText(device, ShareE2eHarness.CANCEL_LABEL)
                assertTrue(ShareE2eHarness.pollUntil { disconnects.intValue == 1 })

                // 2. AwaitingAccept -> Waiting for recipient to accept… + Cancel.
                scenario.onActivity { currentState = ShareState.AwaitingAccept }
                ShareE2eHarness.waitForText(device, ShareE2eHarness.WAITING_FOR_ACCEPT)
                ShareE2eHarness.waitForDesc(device, ShareE2eHarness.TRANSFER_PROGRESS_DESC)
                ShareE2eHarness.clickText(device, ShareE2eHarness.CANCEL_LABEL)
                assertTrue(ShareE2eHarness.pollUntil { disconnects.intValue == 2 })

                // 3. Transferring with byte progress and non-terminal error warning + Cancel.
                scenario.onActivity {
                    currentState = ShareState.Transferring
                    bytesSent = 262_144L
                    errorText = "retrying chunk"
                }
                ShareE2eHarness.waitForText(device, "Sending… 256 KB")
                ShareE2eHarness.waitForText(device, "retrying chunk")
                ShareE2eHarness.waitForDesc(device, ShareE2eHarness.TRANSFER_PROGRESS_DESC)
                ShareE2eHarness.clickText(device, ShareE2eHarness.CANCEL_LABEL)
                assertTrue(ShareE2eHarness.pollUntil { disconnects.intValue == 3 })

                // 4. Completed -> Sent + Done.
                scenario.onActivity {
                    currentState = ShareState.Completed
                    errorText = null
                }
                ShareE2eHarness.waitForText(device, ShareE2eHarness.SENT_LABEL)
                ShareE2eHarness.clickText(device, ShareE2eHarness.DONE_LABEL)
                assertTrue(ShareE2eHarness.pollUntil { disconnects.intValue == 4 })

                // 5. Failed with explicit native failure reason + Dismiss.
                scenario.onActivity {
                    currentState = ShareState.Failed
                    errorText = "peer rejected transfer"
                }
                ShareE2eHarness.waitForText(device, "peer rejected transfer")
                ShareE2eHarness.clickText(device, ShareE2eHarness.DISMISS_LABEL)
                assertTrue(ShareE2eHarness.pollUntil { disconnects.intValue == 5 })

                // 6. Failed with null error falls back to Send failed + Dismiss.
                scenario.onActivity {
                    currentState = ShareState.Failed
                    errorText = null
                }
                ShareE2eHarness.waitForText(device, ShareE2eHarness.SEND_FAILED_LABEL)
                ShareE2eHarness.clickText(device, ShareE2eHarness.DISMISS_LABEL)
                assertTrue(ShareE2eHarness.pollUntil { disconnects.intValue == 6 })

                // 7. Unknown state -> Unknown state + Dismiss.
                scenario.onActivity {
                    currentState = ShareState.Unknown
                    errorText = null
                }
                ShareE2eHarness.waitForText(device, ShareE2eHarness.UNKNOWN_STATE_LABEL)
                ShareE2eHarness.clickText(device, ShareE2eHarness.DISMISS_LABEL)
                assertTrue(ShareE2eHarness.pollUntil { disconnects.intValue == 7 })
            }
    }

    @Test
    fun connectWithNoFilesSelected_realViewModelShowsPickFilesFirstSnackbar() {
        val device = ShareE2eHarness.device()
        val app = ShareE2eHarness.instrumentation().targetContext.applicationContext as Application
        val viewModel = ShareViewModel(app)
        val peer =
            NearbyDevice(
                endpointId = "NSD2",
                endpointName = "Pixel 9",
                host = "127.0.0.1",
                port = 39999,
                source = DiscoverySource.Nsd,
            )

        try {
            ShareE2eHarness
                .launchCompose {
                    val backStack = rememberNavBackStack<Route>(Route.Share)
                    MainNavigation(backStack) {
                        entry<Route.Share> {
                            AppScaffold(title = ShareE2eHarness.APP_TITLE) { padding ->
                                ShareSendContent(
                                    uiState =
                                        SendUiState(
                                            discoveredDevices = listOf(peer),
                                            isScanning = false,
                                            outgoingUris = emptyList(),
                                            outgoingDisplayNames = emptyList(),
                                        ),
                                    actions = viewModel,
                                    modifier = Modifier.padding(padding),
                                )
                            }
                        }
                    }
                }.use {
                    ShareE2eHarness.waitForText(device, "Pixel 9")
                    ShareE2eHarness.clickText(device, "Pixel 9")
                    ShareE2eHarness.waitForText(device, ShareE2eHarness.PICK_FILES_FIRST)
                }
        } finally {
            viewModel.stopScan()
        }
    }

    private fun scrollUntilTextVisible(
        device: androidx.test.uiautomator.UiDevice,
        text: String,
    ) {
        if (device.findObject(By.text(text)) != null) return
        val x = device.displayWidth / 2
        val startY = (device.displayHeight * 0.78).toInt()
        val endY = (device.displayHeight * 0.25).toInt()
        repeat(5) {
            device.swipe(x, startY, x, endY, 15)
            if (device.findObject(By.text(text)) != null) return
        }
        ShareE2eHarness.waitForText(device, text)
    }
}
