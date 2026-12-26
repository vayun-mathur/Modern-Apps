package com.vayunmathur.home.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.home.protocol.AttributeDto
import com.vayunmathur.home.protocol.ClusterId
import com.vayunmathur.home.protocol.OnOffAttribute
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive phone E2E coverage for `:home` hub discovery, BLE hub setup
 * gating, remembered hub connection, empty & seeded hub snapshots, live
 * attribute pushes, refusal handling, and clean disconnect.
 *
 * Uses [LoopbackMatterHub] over `127.0.0.1` for hub-connected journeys so the
 * real `MainActivity` -> `HomeViewModel` -> `Networking` -> `HubConnection`
 * framed TCP stack runs 100% offline on headless `Medium_Phone`. BLE hub
 * provisioning still asserts the honest `HARDWARE_REQUIRED` unavailable state
 * without faking a BLE peripheral.
 */
@RunWith(AndroidJUnit4::class)
class HomeComprehensiveE2eTest {
    private var hub: LoopbackMatterHub? = null

    @Before
    fun setUp() {
        HomeE2eHarness.resetHomePrefs()
    }

    @After
    fun tearDown() {
        hub?.close()
        hub = null
        HomeE2eHarness.resetHomePrefs()
    }

    @Test
    fun launch_emptyState_showsHubPickerRetrySetupAndAutomations() {
        val device = HomeE2eHarness.launchHomeToHubPicker()

        // Hub picker settles honestly on empty or blocked state with no Last hub.
        assertTrue(
            "hub picker never settled on an empty, blocked, or hub state",
            HomeE2eHarness.pollUntil {
                device.findObject(By.text(HomeE2eHarness.NO_HUB_TITLE)) != null ||
                    device.findObject(By.text(HomeE2eHarness.BLOCKED_TITLE)) != null ||
                    device.findObject(By.text(HomeE2eHarness.CONNECT_BUTTON)) != null
            },
        )
        assertNull(
            "Last hub section should not appear when no hub is remembered",
            device.findObject(By.text(HomeE2eHarness.LAST_HUB_HEADING)),
        )
        assertNotNull(
            "Set up hub entry missing from hub picker",
            HomeE2eHarness.scrollToObject(device, By.text(HomeE2eHarness.SETUP_HUB)),
        )
        assertNotNull(
            "Automations entry missing from hub picker",
            HomeE2eHarness.scrollToObject(device, By.text(HomeE2eHarness.AUTOMATIONS)),
        )

        // Search again re-runs discovery in place without leaving the picker.
        val retry = HomeE2eHarness.scrollUpToObject(device, By.text(HomeE2eHarness.SEARCH_AGAIN))
        if (retry != null) {
            HomeE2eHarness.clickObject(device, retry)
            assertNotNull(
                "Hub picker disappeared after Search again",
                HomeE2eHarness.scrollToObject(device, By.text(HomeE2eHarness.AUTOMATIONS)),
            )
        }
        assertEquals(HomeE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun hubSetup_hardwareHubRequired_showsHonestUnavailableStateAndNavigatesBack() {
        val device = HomeE2eHarness.launchHomeToHubPicker()
        HomeE2eHarness.clickText(device, HomeE2eHarness.SETUP_HUB)

        // Wait on a HubSetupScreen-only element (not "Set up hub", which also exists on HubPicker).
        HomeE2eHarness.waitText(device, SETUP_HINT)

        // HARDWARE_REQUIRED: without a real MA-Hub-* BLE peripheral, the Wi-Fi form stays hidden.
        assertTrue(
            "Hub setup showed neither no-hubs nor Bluetooth/permission unavailable state",
            HomeE2eHarness.pollUntil {
                device.findObject(By.text(SETUP_NONE)) != null ||
                    device.findObject(By.text(SETUP_BT_OFF)) != null ||
                    device.findObject(By.text(SETUP_BLE_TITLE)) != null
            },
        )
        assertNull(
            "Wi-Fi SSID field must not render without a selected BLE hub candidate",
            device.findObject(By.text(SSID_LABEL)),
        )
        assertNull(
            "Connect hub to Wi-Fi button must not render without a selected BLE hub candidate",
            device.findObject(By.text(SEND_TO_HUB)),
        )

        // If BLE is enabled and Scan button is present, tapping it stays on the honest empty state.
        device.findObject(By.text(SCAN_BUTTON))?.let { scan ->
            HomeE2eHarness.clickObject(device, scan)
            HomeE2eHarness.waitText(device, SETUP_HINT)
            assertNull(device.findObject(By.text(SEND_TO_HUB)))
        }

        // Back button returns cleanly to HubPicker.
        HomeE2eHarness.navigateUp(device)
        HomeE2eHarness.waitText(device, HomeE2eHarness.AUTOMATIONS)
        assertEquals(HomeE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun hubPicker_rememberedEmptyHub_connectsDisplaysEmptyStateAndDisconnects() {
        val emptyHub = LoopbackMatterHub(LoopbackMatterHub.emptySnapshot()).also { hub = it }
        HomeE2eHarness.seedRememberedHub(emptyHub.rememberedHub())

        val device = HomeE2eHarness.launchHomeToHubPicker()
        HomeE2eHarness.connectToRememberedHub(device, EMPTY_HUB_NAME)

        HomeE2eHarness.waitText(device, EMPTY_HUB_NAME)
        HomeE2eHarness.waitText(device, HUB_ADD_DEVICE)
        HomeE2eHarness.waitText(device, HUB_NO_DEVICES)
        HomeE2eHarness.waitText(device, HUB_THREAD_INACTIVE)
        HomeE2eHarness.waitText(device, HUB_FIRMWARE)
        HomeE2eHarness.waitText(device, HUB_WIFI_SSID)

        // Disconnect returns cleanly to the hub picker with the remembered hub still listed.
        HomeE2eHarness.clickText(device, HomeE2eHarness.DISCONNECT_BUTTON)
        HomeE2eHarness.waitText(device, HomeE2eHarness.AUTOMATIONS)
        assertNotNull(
            "Remembered hub missing after disconnect",
            HomeE2eHarness.scrollToObject(device, By.text(EMPTY_HUB_NAME)),
        )
        assertEquals(HomeE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun hubPicker_refusedHandshake_showsErrorReasonAndNavigatesBack() {
        val refusingHub =
            LoopbackMatterHub(
                initialSnapshot = LoopbackMatterHub.emptySnapshot(hubName = "Refusing Hub"),
                refuseReason = REFUSE_REASON,
            ).also { hub = it }
        HomeE2eHarness.seedRememberedHub(refusingHub.rememberedHub())

        val device = HomeE2eHarness.launchHomeToHubPicker()
        HomeE2eHarness.connectToRememberedHub(device, "Refusing Hub")

        HomeE2eHarness.waitText(device, REFUSE_REASON)
        HomeE2eHarness.navigateUp(device)
        HomeE2eHarness.waitText(device, HomeE2eHarness.AUTOMATIONS)
        assertEquals(HomeE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun hubScreen_seededRoomsAndDevices_rendersHealthGroupsSummariesAndLivePush() {
        val seededHub = LoopbackMatterHub(LoopbackMatterHub.seededSnapshot()).also { hub = it }
        HomeE2eHarness.seedRememberedHub(seededHub.rememberedHub())

        val device = HomeE2eHarness.launchHomeToHubPicker()
        HomeE2eHarness.connectToRememberedHub(device, SEEDED_HUB_NAME)

        // Hub health metadata.
        HomeE2eHarness.waitText(device, SEEDED_HUB_NAME)
        HomeE2eHarness.waitText(device, HUB_WIFI_SSID)
        HomeE2eHarness.waitText(device, HUB_THREAD_ACTIVE)
        HomeE2eHarness.waitText(device, HUB_FIRMWARE)

        // Room headings and device summaries.
        assertNotNull("Living Room heading missing", HomeE2eHarness.scrollToObject(device, By.text("Living Room")))
        assertNotNull("Living Lamp card missing", HomeE2eHarness.scrollToObject(device, By.text("Living Lamp")))
        assertNotNull(
            "Living Lamp initial summary missing",
            HomeE2eHarness.scrollToObject(device, By.text("Off · Level 128")),
        )
        assertNotNull("Climate Sensor card missing", HomeE2eHarness.scrollToObject(device, By.text("Climate Sensor")))
        assertNotNull(
            "Climate Sensor summary missing",
            HomeE2eHarness.scrollToObject(device, By.text("21.5°C · 48% · Occupied")),
        )

        assertNotNull("Kitchen heading missing", HomeE2eHarness.scrollToObject(device, By.text("Kitchen")))
        assertNotNull("Kitchen Plug card missing", HomeE2eHarness.scrollToObject(device, By.text("Kitchen Plug")))
        assertNotNull(
            "Kitchen Plug unreachable summary missing",
            HomeE2eHarness.scrollToObject(device, By.text("On · Unreachable")),
        )
        assertNotNull("Hallway Sensor card missing", HomeE2eHarness.scrollToObject(device, By.text("Hallway Sensor")))

        assertNotNull(
            "Other devices heading missing for unassigned lock",
            HomeE2eHarness.scrollToObject(device, By.text(UNASSIGNED_ROOM)),
        )
        assertNotNull("Porch Lock card missing", HomeE2eHarness.scrollToObject(device, By.text("Porch Lock")))
        assertNotNull("Porch Lock summary missing", HomeE2eHarness.scrollToObject(device, By.text("Locked")))

        // Live StateChanged push from hub updates the rendered device summary in place.
        assertNotNull(HomeE2eHarness.scrollUpToObject(device, By.text("Living Lamp")))
        seededHub.pushStateChanged(
            AttributeDto(
                nodeId = LoopbackMatterHub.NODE_LIVING_LAMP,
                endpointId = 1,
                clusterId = ClusterId.ON_OFF,
                attributeId = OnOffAttribute.ON_OFF,
                value = "true",
            ),
        )
        HomeE2eHarness.waitText(device, "On · Level 128")
        assertEquals(HomeE2eHarness.packageName(), device.currentPackageName)
    }

    private companion object {
        const val SETUP_HINT = "Power on a new hub (MA-Hub-xxxx) nearby."
        const val SETUP_NONE = "No nearby hubs found."
        const val SETUP_BT_OFF = "Turn on Bluetooth to find nearby hubs."
        const val SETUP_BLE_TITLE = "Bluetooth access needed"
        const val SCAN_BUTTON = "Scan for hubs"
        const val SSID_LABEL = "Wi-Fi name (SSID)"
        const val SEND_TO_HUB = "Connect hub to Wi-Fi"

        const val EMPTY_HUB_NAME = "Empty Lab Hub"
        const val SEEDED_HUB_NAME = "Seeded Home Hub"
        const val HUB_ADD_DEVICE = "Add device"
        const val HUB_NO_DEVICES = "No devices paired yet."
        const val HUB_WIFI_SSID = "LabWiFi"
        const val HUB_THREAD_INACTIVE = "Thread inactive"
        const val HUB_THREAD_ACTIVE = "Thread ch 15 · HomeThread"
        const val HUB_FIRMWARE = "Firmware 1.4.2"
        const val UNASSIGNED_ROOM = "Other devices"
        const val REFUSE_REASON = "Hub requires firmware update"
    }
}
