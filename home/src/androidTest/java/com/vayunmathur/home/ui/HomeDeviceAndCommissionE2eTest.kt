package com.vayunmathur.home.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import com.vayunmathur.home.protocol.AttributeDto
import com.vayunmathur.home.protocol.ClusterId
import com.vayunmathur.home.protocol.ColorCommand
import com.vayunmathur.home.protocol.DoorLockCommand
import com.vayunmathur.home.protocol.LevelCommand
import com.vayunmathur.home.protocol.OccupancyAttribute
import com.vayunmathur.home.protocol.OnOffCommand
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end coverage of `DeviceScreen`, `DeviceControlsSection`,
 * `DeviceManagementSection`, and `CommissionScreen` against an offline
 * [LoopbackMatterHub].
 *
 * Exercises every interactive control (OnOff toggle, Level slider, Color
 * temperature slider, DoorLock toggle, sensor readouts, command error banner,
 * rename validation & save, multi-admin sharing code, device removal) and both
 * commissioning flows (new payload + optional Wi-Fi validation, and
 * commissioning an already-discovered node).
 */
@RunWith(AndroidJUnit4::class)
class HomeDeviceAndCommissionE2eTest {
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
    fun deviceControls_lightPowerLevelColorTempAndCommandFailure() {
        val seededHub = LoopbackMatterHub(LoopbackMatterHub.seededSnapshot()).also { hub = it }
        val device = launchAndConnectSeededHub(seededHub)

        HomeE2eHarness.clickText(device, "Living Lamp")
        HomeE2eHarness.waitText(device, "Vendor 65521 · Product 32769")
        HomeE2eHarness.waitText(device, POWER_LABEL)
        HomeE2eHarness.waitText(device, STATE_OFF)
        HomeE2eHarness.waitText(device, "Level 128 of 254")
        HomeE2eHarness.waitText(device, "3125 K")

        // Power switch: Off -> On -> Off.
        HomeE2eHarness.clickText(device, POWER_LABEL)
        HomeE2eHarness.waitText(device, STATE_ON)
        assertTrue(
            "Hub did not receive OnOff ON command",
            HomeE2eHarness.pollUntil {
                seededHub.receivedCommands.any {
                    it.nodeId == LoopbackMatterHub.NODE_LIVING_LAMP &&
                        it.clusterId == ClusterId.ON_OFF &&
                        it.commandId == OnOffCommand.ON
                }
            },
        )

        HomeE2eHarness.clickText(device, POWER_LABEL)
        HomeE2eHarness.waitText(device, STATE_OFF)
        assertTrue(
            "Hub did not receive OnOff OFF command",
            HomeE2eHarness.pollUntil {
                seededHub.receivedCommands.any {
                    it.nodeId == LoopbackMatterHub.NODE_LIVING_LAMP &&
                        it.clusterId == ClusterId.ON_OFF &&
                        it.commandId == OnOffCommand.OFF
                }
            },
        )

        // Level slider drag commits MoveToLevel on release.
        val levelSlider = HomeE2eHarness.scrollToObject(device, By.desc(LEVEL_LABEL))
        assertNotNull("Level slider missing", levelSlider)
        val levelBounds = requireNotNull(levelSlider).visibleBounds
        device.swipe(
            levelBounds.centerX(),
            levelBounds.centerY(),
            levelBounds.right - levelBounds.width() / 5,
            levelBounds.centerY(),
            SLIDER_STEPS,
        )
        assertTrue(
            "Hub did not receive MoveToLevel command after slider drag",
            HomeE2eHarness.pollUntil {
                seededHub.receivedCommands.any {
                    it.nodeId == LoopbackMatterHub.NODE_LIVING_LAMP &&
                        it.clusterId == ClusterId.LEVEL_CONTROL &&
                        it.commandId == LevelCommand.MOVE_TO_LEVEL
                }
            },
        )

        // Color temperature slider drag commits MoveToColorTemp on release.
        val colorSlider = HomeE2eHarness.scrollToObject(device, By.desc(COLOR_TEMP_LABEL))
        assertNotNull("Color temperature slider missing", colorSlider)
        val colorBounds = requireNotNull(colorSlider).visibleBounds
        device.swipe(
            colorBounds.centerX(),
            colorBounds.centerY(),
            colorBounds.left + colorBounds.width() / 5,
            colorBounds.centerY(),
            SLIDER_STEPS,
        )
        assertTrue(
            "Hub did not receive MoveToColorTemp command after slider drag",
            HomeE2eHarness.pollUntil {
                seededHub.receivedCommands.any {
                    it.nodeId == LoopbackMatterHub.NODE_LIVING_LAMP &&
                        it.clusterId == ClusterId.COLOR_CONTROL &&
                        it.commandId == ColorCommand.MOVE_TO_COLOR_TEMP
                }
            },
        )

        // Command failure from hub surfaces honestly in the live-region status banner.
        seededHub.failNextCommand(COMMAND_ERROR_DETAIL)
        assertNotNull(HomeE2eHarness.scrollUpToObject(device, By.text(POWER_LABEL)))
        HomeE2eHarness.clickText(device, POWER_LABEL)
        HomeE2eHarness.waitText(device, COMMAND_ERROR_DETAIL)
        assertEquals(HomeE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun deviceControls_doorLockToggleAndSensorReadoutsWithLiveUpdate() {
        val seededHub = LoopbackMatterHub(LoopbackMatterHub.seededSnapshot()).also { hub = it }
        val device = launchAndConnectSeededHub(seededHub)

        // DoorLock: Locked -> Unlocked -> Locked.
        HomeE2eHarness.clickText(device, "Porch Lock")
        HomeE2eHarness.waitText(device, LOCK_LABEL)
        HomeE2eHarness.waitText(device, STATE_LOCKED)

        HomeE2eHarness.clickText(device, LOCK_LABEL)
        HomeE2eHarness.waitText(device, STATE_UNLOCKED)
        assertTrue(
            "Hub did not receive DoorLock UNLOCK command",
            HomeE2eHarness.pollUntil {
                seededHub.receivedCommands.any {
                    it.nodeId == LoopbackMatterHub.NODE_PORCH_LOCK &&
                        it.clusterId == ClusterId.DOOR_LOCK &&
                        it.commandId == DoorLockCommand.UNLOCK
                }
            },
        )

        HomeE2eHarness.clickText(device, LOCK_LABEL)
        HomeE2eHarness.waitText(device, STATE_LOCKED)
        assertTrue(
            "Hub did not receive DoorLock LOCK command",
            HomeE2eHarness.pollUntil {
                seededHub.receivedCommands.any {
                    it.nodeId == LoopbackMatterHub.NODE_PORCH_LOCK &&
                        it.clusterId == ClusterId.DOOR_LOCK &&
                        it.commandId == DoorLockCommand.LOCK
                }
            },
        )

        // Navigate back to HubScreen and open Climate Sensor.
        HomeE2eHarness.navigateUp(device)
        assertNotNull(HomeE2eHarness.scrollUpToObject(device, By.text("Climate Sensor")))
        HomeE2eHarness.clickText(device, "Climate Sensor")
        HomeE2eHarness.waitText(device, "Temperature")
        HomeE2eHarness.waitText(device, "21.5°C")
        HomeE2eHarness.waitText(device, "Humidity")
        HomeE2eHarness.waitText(device, "48%")
        HomeE2eHarness.waitText(device, "Occupancy")
        HomeE2eHarness.waitText(device, "Occupied")

        // Live push transitions Occupancy from Occupied -> Clear.
        seededHub.pushStateChanged(
            AttributeDto(
                nodeId = LoopbackMatterHub.NODE_CLIMATE_SENSOR,
                endpointId = 1,
                clusterId = ClusterId.OCCUPANCY_SENSING,
                attributeId = OccupancyAttribute.OCCUPANCY,
                value = "0",
            ),
        )
        HomeE2eHarness.waitText(device, "Clear")
        assertEquals(HomeE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun deviceManagement_renameShareAndRemoveDevice() {
        val seededHub = LoopbackMatterHub(LoopbackMatterHub.seededSnapshot()).also { hub = it }
        val device = launchAndConnectSeededHub(seededHub)

        HomeE2eHarness.clickText(device, "Living Lamp")
        HomeE2eHarness.waitText(device, POWER_LABEL)

        // Save name starts disabled while unchanged.
        val saveNameBtn = HomeE2eHarness.scrollToObject(device, By.text(SAVE_NAME_BUTTON))
        assertNotNull("Save name button missing", saveNameBtn)
        assertFalse(
            "Save name should be disabled before editing",
            HomeE2eHarness.isButtonEnabled(requireNotNull(saveNameBtn)),
        )

        // Edit device name -> Save name enables -> rename persists via hub snapshot.
        val nameField = HomeE2eHarness.scrollToObject(device, By.clazz(HomeE2eHarness.EDIT_TEXT_CLASS))
        assertNotNull("Device name field missing", nameField)
        HomeE2eHarness.setFieldText(requireNotNull(nameField), RENAMED_LAMP)
        assertTrue(
            "Save name did not enable after changing device name",
            HomeE2eHarness.pollUntil {
                HomeE2eHarness
                    .scrollToObject(device, By.text(SAVE_NAME_BUTTON), maxScrolls = 3)
                    ?.let { HomeE2eHarness.isButtonEnabled(it) } == true
            },
        )
        HomeE2eHarness.clickText(device, SAVE_NAME_BUTTON)
        assertTrue(
            "Hub did not receive RenameDevice request",
            HomeE2eHarness.pollUntil {
                seededHub.receivedRenames.any {
                    it.nodeId == LoopbackMatterHub.NODE_LIVING_LAMP && it.name == RENAMED_LAMP
                }
            },
        )
        assertNotNull(
            "Renamed title did not appear",
            HomeE2eHarness.scrollUpToObject(device, By.text(RENAMED_LAMP)),
        )

        // Multi-admin sharing opens commissioning window and displays manual + QR code.
        HomeE2eHarness.clickText(device, SHARE_DEVICE_BUTTON)
        assertNotNull(
            "Sharing code card did not appear",
            HomeE2eHarness.scrollToObject(device, By.text("Sharing code: ${LoopbackMatterHub.SHARE_MANUAL_CODE}")),
        )
        assertNotNull(
            "Sharing QR code did not appear",
            HomeE2eHarness.scrollToObject(device, By.text(LoopbackMatterHub.SHARE_QR_CODE)),
        )
        assertTrue(seededHub.receivedShares.any { it.nodeId == LoopbackMatterHub.NODE_LIVING_LAMP })

        // Remove device pops back to HubScreen and removes the device from the list.
        HomeE2eHarness.clickText(device, REMOVE_DEVICE_BUTTON)
        HomeE2eHarness.waitText(device, HomeE2eHarness.DISCONNECT_BUTTON)
        assertTrue(
            "Hub did not receive RemoveDevice request",
            HomeE2eHarness.pollUntil {
                seededHub.receivedRemovals.any { it.nodeId == LoopbackMatterHub.NODE_LIVING_LAMP }
            },
        )
        HomeE2eHarness.waitGone(device, By.text(RENAMED_LAMP))
        assertNull(device.findObject(By.text("Living Lamp")))
        assertEquals(HomeE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun commissionScreen_newDevicePayloadAndWifiValidationThenCommissionSuccess() {
        val seededHub = LoopbackMatterHub(LoopbackMatterHub.seededSnapshot()).also { hub = it }
        val device = launchAndConnectSeededHub(seededHub)

        HomeE2eHarness.clickText(device, ADD_DEVICE_BUTTON)
        HomeE2eHarness.waitText(device, COMMISSION_BODY)
        HomeE2eHarness.waitText(device, WIFI_OVERRIDE_HEADING)

        // Invalid pairing code triggers validation error without calling hub.
        val initialFields = HomeE2eHarness.visibleEditTextsTopToBottom(device)
        assertTrue("Expected pairing code EditText on CommissionScreen", initialFields.isNotEmpty())
        HomeE2eHarness.setFieldText(initialFields[0], "bad-code")
        HomeE2eHarness.clickText(device, COMMISSION_START)
        assertNotNull(
            "Invalid pairing code error never appeared",
            HomeE2eHarness.scrollUpToObject(device, By.text(CODE_INVALID_ERROR)),
        )
        assertTrue("Invalid payload must not send CommissionByPayload", seededHub.receivedPayloadCommissions.isEmpty())

        // Valid pairing code + device name + short Wi-Fi password triggers Wi-Fi PSK error.
        val topFields = HomeE2eHarness.visibleEditTextsTopToBottom(device)
        HomeE2eHarness.setFieldText(topFields[0], VALID_MANUAL_CODE_FORMATTED)
        assertTrue("Expected optional device name EditText", topFields.size >= 2)
        HomeE2eHarness.setFieldText(topFields[1], NEW_DEVICE_NAME)

        val wifiHeader = HomeE2eHarness.scrollToObject(device, By.text(WIFI_OVERRIDE_HEADING))
        assertNotNull(wifiHeader)
        val wifiHeaderTop = requireNotNull(wifiHeader).visibleBounds.top
        val wifiFields =
            HomeE2eHarness
                .visibleEditTextsTopToBottom(device)
                .filter { it.visibleBounds.top > wifiHeaderTop }
        assertTrue("Expected Wi-Fi SSID and PSK fields below Wi-Fi override heading", wifiFields.size >= 2)
        HomeE2eHarness.setFieldText(wifiFields[0], "GuestNet")
        HomeE2eHarness.setFieldText(wifiFields[1], "1234")

        // Toggle password visibility icon Show -> Hide.
        HomeE2eHarness.clickDesc(device, SHOW_PASSWORD_DESC)
        assertNotNull(
            "Hide password toggle did not appear",
            HomeE2eHarness.scrollToObject(device, By.desc(HIDE_PASSWORD_DESC), maxScrolls = 2),
        )

        HomeE2eHarness.clickText(device, COMMISSION_START)
        assertNotNull(
            "Short Wi-Fi password validation error never appeared",
            HomeE2eHarness.scrollToObject(device, By.text(PSK_SHORT_ERROR)),
        )
        assertTrue(seededHub.receivedPayloadCommissions.isEmpty())

        // Fix password to valid >= 8 chars and submit.
        val updatedWifiHeader = HomeE2eHarness.scrollUpToObject(device, By.text(WIFI_OVERRIDE_HEADING))
        assertNotNull(updatedWifiHeader)
        val pskField =
            HomeE2eHarness
                .visibleEditTextsTopToBottom(device)
                .last { it.visibleBounds.top > requireNotNull(updatedWifiHeader).visibleBounds.top }
        HomeE2eHarness.setFieldText(pskField, "longpassword123")
        HomeE2eHarness.clickText(device, COMMISSION_START)

        assertTrue(
            "Hub did not receive CommissionByPayload request",
            HomeE2eHarness.pollUntil {
                seededHub.receivedPayloadCommissions.any {
                    it.payload == VALID_MANUAL_CODE_NORMALIZED &&
                        it.wifiSsid == "GuestNet" &&
                        it.name == NEW_DEVICE_NAME
                }
            },
        )

        // Navigating back to HubScreen shows the newly commissioned device.
        HomeE2eHarness.navigateUp(device)
        HomeE2eHarness.waitText(device, HomeE2eHarness.DISCONNECT_BUTTON)
        assertNotNull(
            "Commissioned device did not appear on HubScreen",
            HomeE2eHarness.scrollToObject(device, By.text(NEW_DEVICE_NAME)),
        )
        assertEquals(HomeE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun commissionScreen_discoveredNode_validatesCodeAndTransitionsToOperational() {
        val seededHub = LoopbackMatterHub(LoopbackMatterHub.seededSnapshot()).also { hub = it }
        val device = launchAndConnectSeededHub(seededHub)

        HomeE2eHarness.clickText(device, "Hallway Sensor")
        HomeE2eHarness.waitText(device, STATE_DISCOVERED)
        HomeE2eHarness.waitText(device, NO_CONTROLS_TEXT)
        HomeE2eHarness.waitText(device, COMMISSION_DEVICE_BUTTON)
        assertNull(
            "Share device should not show for an uncommissioned node",
            device.findObject(By.text(SHARE_DEVICE_BUTTON)),
        )

        // Open CommissionScreen for discovered node.
        HomeE2eHarness.clickText(device, COMMISSION_DEVICE_BUTTON)
        HomeE2eHarness.waitText(device, "Hallway Sensor")
        HomeE2eHarness.waitText(device, STATE_DISCOVERED)

        // Invalid manual code shows validation error.
        val codeField = HomeE2eHarness.scrollToObject(device, By.clazz(HomeE2eHarness.EDIT_TEXT_CLASS))
        assertNotNull("Manual pairing code field missing", codeField)
        HomeE2eHarness.setFieldText(requireNotNull(codeField), "123")
        HomeE2eHarness.clickText(device, COMMISSION_START)
        HomeE2eHarness.waitText(device, CODE_INVALID_ERROR)
        assertTrue(seededHub.receivedNodeCommissions.isEmpty())

        // Valid manual code commissions the node and transitions state to Commissioned.
        val validField = HomeE2eHarness.scrollUpToObject(device, By.clazz(HomeE2eHarness.EDIT_TEXT_CLASS))
        assertNotNull(validField)
        HomeE2eHarness.setFieldText(requireNotNull(validField), VALID_MANUAL_CODE_FORMATTED)
        HomeE2eHarness.clickText(device, COMMISSION_START)
        assertTrue(
            "Hub did not receive CommissionDevice request",
            HomeE2eHarness.pollUntil {
                seededHub.receivedNodeCommissions.any {
                    it.nodeId == LoopbackMatterHub.NODE_HALLWAY_SENSOR &&
                        it.setupCode == VALID_MANUAL_CODE_NORMALIZED
                }
            },
        )
        HomeE2eHarness.waitText(device, STATE_OPERATIONAL)
        HomeE2eHarness.waitGone(device, By.text(COMMISSION_START))

        // Back on DeviceScreen, the node is now operational and offers Share device.
        HomeE2eHarness.navigateUp(device)
        assertNotNull(
            "Share device did not appear after commissioning succeeded",
            HomeE2eHarness.scrollToObject(device, By.text(SHARE_DEVICE_BUTTON)),
        )
        assertNull(device.findObject(By.text(COMMISSION_DEVICE_BUTTON)))
        assertEquals(HomeE2eHarness.packageName(), device.currentPackageName)
    }

    private fun launchAndConnectSeededHub(seededHub: LoopbackMatterHub): UiDevice {
        HomeE2eHarness.seedRememberedHub(seededHub.rememberedHub())
        val device = HomeE2eHarness.launchHomeToHubPicker()
        HomeE2eHarness.connectToRememberedHub(device, SEEDED_HUB_NAME)
        HomeE2eHarness.waitText(device, SEEDED_HUB_NAME)
        return device
    }

    private companion object {
        const val SLIDER_STEPS = 10
        const val SEEDED_HUB_NAME = "Seeded Home Hub"
        const val ADD_DEVICE_BUTTON = "Add device"
        const val POWER_LABEL = "Power"
        const val STATE_ON = "On"
        const val STATE_OFF = "Off"
        const val LEVEL_LABEL = "Level"
        const val COLOR_TEMP_LABEL = "Color temperature"
        const val LOCK_LABEL = "Lock"
        const val STATE_LOCKED = "Locked"
        const val STATE_UNLOCKED = "Unlocked"
        const val NO_CONTROLS_TEXT = "No controls available."
        const val SAVE_NAME_BUTTON = "Save name"
        const val SHARE_DEVICE_BUTTON = "Share device"
        const val REMOVE_DEVICE_BUTTON = "Remove device"
        const val RENAMED_LAMP = "Reading Lamp"
        const val COMMAND_ERROR_DETAIL = "Device did not respond"

        const val STATE_DISCOVERED = "Not commissioned"
        const val STATE_OPERATIONAL = "Commissioned"
        const val COMMISSION_DEVICE_BUTTON = "Commission device"
        const val COMMISSION_BODY = "Enter the Matter QR or manual pairing code."
        const val WIFI_OVERRIDE_HEADING = "Wi-Fi override (optional)"
        const val COMMISSION_START = "Commission"
        const val CODE_INVALID_ERROR = "Enter an MT:… QR code or 11/21-digit code."
        const val PSK_SHORT_ERROR = "Password must be at least 8 characters."
        const val SHOW_PASSWORD_DESC = "Show password"
        const val HIDE_PASSWORD_DESC = "Hide password"
        const val VALID_MANUAL_CODE_FORMATTED = "3497-011-2332"
        const val VALID_MANUAL_CODE_NORMALIZED = "34970112332"
        const val NEW_DEVICE_NAME = "Desk Lamp"
    }
}
