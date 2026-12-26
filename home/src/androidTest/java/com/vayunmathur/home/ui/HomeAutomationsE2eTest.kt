package com.vayunmathur.home.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import com.vayunmathur.home.domain.AutomationActionKind
import com.vayunmathur.home.domain.AutomationRule
import com.vayunmathur.home.domain.AutomationRunResult
import com.vayunmathur.home.domain.AutomationTrigger
import com.vayunmathur.home.domain.HomeNetwork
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
 * End-to-end coverage of `AutomationsScreen` and `AutomationEditorScreen`:
 * empty & seeded states, master switch and per-rule switch persistence,
 * home Wi-Fi network add/remove/BSSID-fallback, rule validation, all three
 * action kinds (Notification, Todo, Matter device), edit-discard (Back) vs
 * edit-save, and rule deletion.
 */
@RunWith(AndroidJUnit4::class)
class HomeAutomationsE2eTest {
    @Before
    fun setUp() {
        HomeE2eHarness.resetHomePrefs()
    }

    @After
    fun tearDown() {
        HomeE2eHarness.resetHomePrefs()
    }

    @Test
    fun automations_emptyState_showsDefaultsAndPersistsMasterToggle() {
        val device = launchAndOpenAutomations()

        HomeE2eHarness.waitText(device, PRIVACY_TEXT)
        HomeE2eHarness.waitText(device, MASTER_TOGGLE_TITLE)
        HomeE2eHarness.waitText(device, NETWORKS_EMPTY)
        assertNotNull(
            "Empty rules message missing",
            HomeE2eHarness.scrollToObject(device, By.text(RULES_EMPTY)),
        )

        // Toggle master arrive/leave automations switch ON and verify persistence across relaunch.
        val masterRow = HomeE2eHarness.scrollUpToObject(device, By.text(MASTER_TOGGLE_TITLE))
        assertNotNull(masterRow)
        HomeE2eHarness.clickObject(device, requireNotNull(masterRow))
        assertTrue(
            "Master automations switch did not check",
            HomeE2eHarness.pollUntil { findSwitchChecked(device, MASTER_TOGGLE_TITLE) == true },
        )

        val relaunched = launchAndOpenAutomations()
        assertTrue(
            "Master automations toggle did not persist across relaunch",
            HomeE2eHarness.pollUntil { findSwitchChecked(relaunched, MASTER_TOGGLE_TITLE) == true },
        )
        assertEquals(HomeE2eHarness.packageName(), relaunched.currentPackageName)
    }

    @Test
    fun automations_homeNetworks_blankRejectedAddRemoveAndUseCurrentWifi() {
        val device = launchAndOpenAutomations()

        // Blank manual SSID does not add a network.
        HomeE2eHarness.clickText(device, ADD_NETWORK)
        assertNotNull(
            "Blank SSID should keep empty networks state",
            HomeE2eHarness.scrollUpToObject(device, By.text(NETWORKS_EMPTY)),
        )

        // Tapping Use current Wi-Fi handles either offline snackbar or adding active Wi-Fi cleanly.
        HomeE2eHarness.clickText(device, USE_CURRENT_WIFI)
        assertTrue(
            "Use current Wi-Fi neither reported unavailable nor added a network",
            HomeE2eHarness.pollUntil {
                device.findObject(By.text(CURRENT_WIFI_UNAVAILABLE)) != null ||
                    device.findObject(By.descStartsWith("Remove ")) != null
            },
        )
        // Clean up if the emulator happened to be on Wi-Fi and added it.
        device.findObject(By.descStartsWith("Remove "))?.let { removeBtn ->
            HomeE2eHarness.clickObject(device, removeBtn)
        }

        // Add manual SSID, verify listed, verify persists across relaunch, then remove it.
        val ssidField = HomeE2eHarness.scrollToObject(device, By.clazz(HomeE2eHarness.EDIT_TEXT_CLASS))
        assertNotNull("Manual SSID field missing", ssidField)
        HomeE2eHarness.setFieldText(requireNotNull(ssidField), TEST_SSID)
        HomeE2eHarness.clickText(device, ADD_NETWORK)
        assertNotNull(
            "Added home network not listed",
            HomeE2eHarness.scrollUpToObject(device, By.text(TEST_SSID)),
        )
        assertNull(device.findObject(By.text(NETWORKS_EMPTY)))

        val relaunched = launchAndOpenAutomations()
        assertNotNull(
            "Added home network did not persist across relaunch",
            HomeE2eHarness.scrollToObject(relaunched, By.text(TEST_SSID)),
        )
        HomeE2eHarness.clickDesc(relaunched, "Remove $TEST_SSID")
        HomeE2eHarness.waitGone(relaunched, By.text(TEST_SSID))
        assertNotNull(
            "Empty networks message did not return after removal",
            HomeE2eHarness.scrollUpToObject(relaunched, By.text(NETWORKS_EMPTY)),
        )
        assertEquals(HomeE2eHarness.packageName(), relaunched.currentPackageName)
    }

    @Test
    fun automations_seededNetworksRulesAndResults_displaysBssidAndTogglesRule() {
        HomeE2eHarness.seedAutomations(
            enabled = true,
            networks =
                listOf(
                    HomeNetwork(ssid = "MainMesh", bssid = "aa:bb:cc:dd:ee:01"),
                    HomeNetwork(ssid = "", bssid = "aa:bb:cc:dd:ee:02"),
                ),
            rules =
                listOf(
                    AutomationRule(
                        id = "rule-arrive",
                        name = "Morning Arrive",
                        trigger = AutomationTrigger.ARRIVE_HOME,
                        actionKind = AutomationActionKind.NOTIFICATION,
                        enabled = true,
                        text = "Welcome home",
                    ),
                    AutomationRule(
                        id = "rule-leave",
                        name = "Leave Off",
                        trigger = AutomationTrigger.LEAVE_HOME,
                        actionKind = AutomationActionKind.MATTER_DEVICE,
                        enabled = false,
                        deviceNodeId = LoopbackMatterHub.NODE_LIVING_LAMP,
                        deviceName = "Living Lamp",
                        useLevel = true,
                        level = 180,
                    ),
                ),
            results =
                listOf(
                    AutomationRunResult("rule-arrive", FIXED_RESULT_TS_MS, ok = true, detail = "Notified"),
                    AutomationRunResult("rule-leave", FIXED_RESULT_TS_MS, ok = false, detail = "Hub unreachable"),
                ),
        )

        val device = launchAndOpenAutomations()

        // Seeded networks (SSID + BSSID, and BSSID-only fallback label).
        assertNotNull(HomeE2eHarness.scrollToObject(device, By.text("MainMesh")))
        assertNotNull(HomeE2eHarness.scrollToObject(device, By.text("aa:bb:cc:dd:ee:01")))
        assertNotNull(HomeE2eHarness.scrollToObject(device, By.text(BSSID_ONLY_LABEL)))
        assertNotNull(HomeE2eHarness.scrollToObject(device, By.text("aa:bb:cc:dd:ee:02")))

        // Seeded rules and OK / Failed last-fired results.
        assertNotNull(HomeE2eHarness.scrollToObject(device, By.text("Morning Arrive")))
        assertNotNull(HomeE2eHarness.scrollToObject(device, By.textContains("Notified")))
        assertNotNull(HomeE2eHarness.scrollToObject(device, By.text("Leave Off")))
        assertNotNull(HomeE2eHarness.scrollToObject(device, By.textContains("Hub unreachable")))

        // Toggle Morning Arrive switch OFF and verify persistence across relaunch.
        val toggle = HomeE2eHarness.scrollUpToObject(device, By.desc("Enable Morning Arrive"))
        assertNotNull("Per-rule enable switch missing", toggle)
        assertTrue(
            "Morning Arrive switch should start checked",
            HomeE2eHarness.isSwitchChecked(requireNotNull(toggle)),
        )
        HomeE2eHarness.clickObject(device, requireNotNull(toggle))
        assertTrue(
            "Morning Arrive switch did not uncheck",
            HomeE2eHarness.pollUntil {
                device.findObject(By.desc("Enable Morning Arrive"))?.let { !HomeE2eHarness.isSwitchChecked(it) } == true
            },
        )

        val relaunched = launchAndOpenAutomations()
        val persistedToggle = HomeE2eHarness.scrollToObject(relaunched, By.desc("Enable Morning Arrive"))
        assertNotNull(persistedToggle)
        assertFalse(
            "Disabled rule state did not persist across relaunch",
            HomeE2eHarness.isSwitchChecked(requireNotNull(persistedToggle)),
        )
        assertEquals(HomeE2eHarness.packageName(), relaunched.currentPackageName)
    }

    @Test
    fun automationEditor_createValidationActionKindsAndDeleteRule() {
        val device = launchAndOpenAutomations()
        HomeE2eHarness.clickText(device, ADD_RULE)
        HomeE2eHarness.waitText(device, NEW_RULE_TITLE)

        // Blank name keeps Save rule disabled.
        val saveInitially = HomeE2eHarness.scrollToObject(device, By.text(SAVE_RULE))
        assertNotNull(saveInitially)
        assertFalse(
            "Save rule must be disabled when name is blank",
            HomeE2eHarness.isButtonEnabled(requireNotNull(saveInitially)),
        )

        // Control device with no connected hub shows honest empty state and keeps Save disabled even with name.
        val nameField = HomeE2eHarness.scrollUpToObject(device, By.clazz(HomeE2eHarness.EDIT_TEXT_CLASS))
        assertNotNull(nameField)
        HomeE2eHarness.setFieldText(requireNotNull(nameField), TODO_RULE_NAME)
        HomeE2eHarness.clickText(device, ACTION_DEVICE)
        HomeE2eHarness.waitText(device, NO_DEVICES_TEXT)
        HomeE2eHarness.waitText(device, DEVICE_HONEST_NOTE)
        val saveForDevice = HomeE2eHarness.scrollToObject(device, By.text(SAVE_RULE))
        assertNotNull(saveForDevice)
        assertFalse(
            "Save rule must stay disabled for Control device with no device selected",
            HomeE2eHarness.isButtonEnabled(requireNotNull(saveForDevice)),
        )

        // Switch to Leave trigger + Add Todo task, enter text, save, verify listed, then delete.
        assertNotNull(HomeE2eHarness.scrollUpToObject(device, By.text(TRIGGER_LEAVE)))
        HomeE2eHarness.clickText(device, TRIGGER_LEAVE)
        HomeE2eHarness.clickText(device, ACTION_TODO)
        val fields = HomeE2eHarness.visibleEditTextsTopToBottom(device)
        assertTrue("Expected Rule name and Text fields for Todo action", fields.size >= 2)
        HomeE2eHarness.setFieldText(fields[1], "Lock back door")

        assertTrue(
            "Save rule did not enable for valid Todo rule",
            HomeE2eHarness.pollUntil {
                HomeE2eHarness
                    .scrollToObject(device, By.text(SAVE_RULE), maxScrolls = 3)
                    ?.let { HomeE2eHarness.isButtonEnabled(it) } == true
            },
        )
        HomeE2eHarness.clickText(device, SAVE_RULE)

        assertNotNull(
            "Saved Todo rule not listed",
            HomeE2eHarness.scrollToObject(device, By.text(TODO_RULE_NAME)),
        )
        assertNotNull(HomeE2eHarness.scrollToObject(device, By.text(TRIGGER_LEAVE)))

        // Delete the rule and verify empty rules state returns.
        HomeE2eHarness.clickDesc(device, "Delete $TODO_RULE_NAME")
        HomeE2eHarness.waitGone(device, By.text(TODO_RULE_NAME))
        assertNotNull(HomeE2eHarness.scrollToObject(device, By.text(RULES_EMPTY)))
        assertEquals(HomeE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun automationEditor_editRule_backDiscardsSavePersistsAndMatterDeviceLevelModes() {
        HomeE2eHarness.seedAutomations(
            enabled = true,
            rules =
                listOf(
                    AutomationRule(
                        id = "rule-edit",
                        name = "Evening Arrive",
                        trigger = AutomationTrigger.ARRIVE_HOME,
                        actionKind = AutomationActionKind.NOTIFICATION,
                        enabled = true,
                        text = "Welcome",
                    ),
                    AutomationRule(
                        id = "rule-dim",
                        name = "Dim Lights",
                        trigger = AutomationTrigger.LEAVE_HOME,
                        actionKind = AutomationActionKind.MATTER_DEVICE,
                        enabled = true,
                        deviceNodeId = LoopbackMatterHub.NODE_LIVING_LAMP,
                        deviceName = "Living Lamp",
                        useLevel = true,
                        level = 180,
                    ),
                ),
        )

        val device = launchAndOpenAutomations()

        // Edit Evening Arrive, change name, then tap Back (Cancel/discard): changes must not persist.
        HomeE2eHarness.clickText(device, "Evening Arrive")
        HomeE2eHarness.waitText(device, EDIT_RULE_TITLE)
        val draftFields = HomeE2eHarness.visibleEditTextsTopToBottom(device)
        assertTrue(draftFields.isNotEmpty())
        HomeE2eHarness.setFieldText(draftFields[0], "Discarded Draft")
        HomeE2eHarness.navigateUp(device)

        assertNotNull(
            "Original rule name should remain after Back discard",
            HomeE2eHarness.scrollToObject(device, By.text("Evening Arrive")),
        )
        assertNull(device.findObject(By.text("Discarded Draft")))

        // Re-open Evening Arrive, change name + trigger, and Save: changes persist.
        HomeE2eHarness.clickText(device, "Evening Arrive")
        HomeE2eHarness.waitText(device, EDIT_RULE_TITLE)
        val editFields = HomeE2eHarness.visibleEditTextsTopToBottom(device)
        assertTrue(editFields.isNotEmpty())
        HomeE2eHarness.setFieldText(editFields[0], "Evening Leave")
        HomeE2eHarness.clickText(device, TRIGGER_LEAVE)
        HomeE2eHarness.clickText(device, SAVE_RULE)

        assertNotNull(
            "Updated rule name did not appear after Save",
            HomeE2eHarness.scrollToObject(device, By.text("Evening Leave")),
        )
        assertNull(device.findObject(By.text("Evening Arrive")))

        // Open seeded Matter device rule: level readout is rendered and switching to Off saves cleanly.
        HomeE2eHarness.clickText(device, "Dim Lights")
        HomeE2eHarness.waitText(device, EDIT_RULE_TITLE)
        assertNotNull(
            "Seeded Matter device level readout missing",
            HomeE2eHarness.scrollToObject(device, By.text("Level 180 of 254")),
        )
        assertNotNull(HomeE2eHarness.scrollUpToObject(device, By.text(DEVICE_OFF)))
        HomeE2eHarness.clickText(device, DEVICE_OFF)
        HomeE2eHarness.waitGone(device, By.text("Level 180 of 254"))
        HomeE2eHarness.clickText(device, SAVE_RULE)
        assertNotNull(HomeE2eHarness.scrollToObject(device, By.text("Dim Lights")))
        assertEquals(HomeE2eHarness.packageName(), device.currentPackageName)
    }

    private fun launchAndOpenAutomations(): UiDevice {
        val device = HomeE2eHarness.launchHomeToHubPicker()
        HomeE2eHarness.clickText(device, HomeE2eHarness.AUTOMATIONS)
        // Wait on an AutomationsScreen-only element (not "Automations", which also exists on HubPicker).
        HomeE2eHarness.waitText(device, MASTER_TOGGLE_TITLE)
        return device
    }

    private fun findSwitchChecked(
        device: UiDevice,
        rowTitle: String,
    ): Boolean? {
        val titleNode = device.findObject(By.text(rowTitle)) ?: return null
        var current = titleNode
        repeat(4) {
            if (current.isCheckable) return current.isChecked
            current = current.parent ?: return null
        }
        return null
    }

    private companion object {
        const val FIXED_RESULT_TS_MS = 1_767_225_600_000L

        const val PRIVACY_TEXT = "Runs locally on this phone using your Wi-Fi. Nothing is shared."
        const val MASTER_TOGGLE_TITLE = "Arrive/leave automations"
        const val NETWORKS_EMPTY = "No home network yet. Join your home Wi-Fi, then use the button below."
        const val BSSID_ONLY_LABEL = "Home access point"
        const val USE_CURRENT_WIFI = "Use current Wi-Fi as home"
        const val CURRENT_WIFI_UNAVAILABLE = "Connect to Wi-Fi or enter its name below."
        const val ADD_NETWORK = "Add network"
        const val RULES_EMPTY = "No rules yet."
        const val ADD_RULE = "Add rule"
        const val NEW_RULE_TITLE = "New rule"
        const val EDIT_RULE_TITLE = "Edit rule"
        const val TRIGGER_LEAVE = "When I leave home"
        const val ACTION_TODO = "Add Todo task"
        const val ACTION_DEVICE = "Control device"
        const val DEVICE_OFF = "Off"
        const val NO_DEVICES_TEXT = "Connect to a hub first to choose a device."
        const val DEVICE_HONEST_NOTE = "Runs only when the hub responds; otherwise it records a failure."
        const val SAVE_RULE = "Save rule"

        const val TEST_SSID = "E2E Home WiFi"
        const val TODO_RULE_NAME = "Leave Checklist"
    }
}
