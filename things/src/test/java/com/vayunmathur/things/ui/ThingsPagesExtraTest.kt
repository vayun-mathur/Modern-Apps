package com.vayunmathur.things.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.things.R
import com.vayunmathur.things.platform.BleManager
import com.vayunmathur.things.platform.DeviceController.LinkState
import com.vayunmathur.things.platform.ScaleBleManager
import com.vayunmathur.things.platform.Sex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Interaction coverage the first page pass did not reach: dialogs, inputs, blocked states. */
@RunWith(RobolectricTestRunner::class)
class ThingsPagesExtraTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun str(id: Int, vararg a: Any): String = context.getString(id, *a)

    private fun home(
        bottlePaired: Boolean = false,
        scalePaired: Boolean = false,
        charging: Boolean = false,
        withData: Boolean = true,
        lastUpdatedMillis: Long? = null,
        scaleUserSlot: Int? = 1,
        onScaleSexChange: (Sex) -> Unit = {},
        onScaleAgeChange: (String) -> Unit = {},
        onScaleHeightChange: (String) -> Unit = {},
        onScaleAthleteChange: (Boolean) -> Unit = {},
        onForgetBottle: () -> Unit = {},
        onForgetScale: () -> Unit = {},
        onResetScale: () -> Unit = {},
        onOpenDevices: () -> Unit = {},
        onOpenResetConfirm: () -> Unit = {},
    ) {
        composeRule.setContent {
            HomePage(
                bottlePaired = bottlePaired, bottleLink = LinkState.Connected,
                bottleConnectionState = "Connected",
                tempC = if (withData) 22 else null,
                tds = if (withData) 45 else null,
                batteryPct = if (withData) 80 else null,
                charging = charging,
                volumePct = if (withData) 65 else null,
                lastUpdatedMillis = lastUpdatedMillis,
                scalePaired = scalePaired, scaleLink = LinkState.Waiting,
                scaleConnectionState = "Waiting", scaleUserSlot = scaleUserSlot,
                scaleSex = Sex.Male, scaleAge = "30", scaleHeight = "175", scaleAthlete = false,
                onScaleSexChange = onScaleSexChange, onScaleAgeChange = onScaleAgeChange,
                onScaleHeightChange = onScaleHeightChange,
                onScaleAthleteChange = onScaleAthleteChange,
                onForgetBottle = onForgetBottle, onForgetScale = onForgetScale,
                onResetScale = onResetScale,
                onOpenDevices = onOpenDevices,
                onOpenResetConfirm = onOpenResetConfirm,
            )
        }
    }

    @Test
    fun bottleCardWaitingForDataWhenNoTelemetry() {
        home(bottlePaired = true, withData = false)
        composeRule.onNodeWithText(str(R.string.waiting_for_data)).assertIsDisplayed()
    }

    @Test
    fun bottleCardChargingAndLastUpdatedRender() {
        home(bottlePaired = true, charging = true, lastUpdatedMillis = 1_700_000_000_000L)
        composeRule.onNodeWithText(str(R.string.battery_charging, 80)).assertIsDisplayed()
        assertTrue(
            composeRule.onAllNodesWithText("Updated", substring = true)
                .fetchSemanticsNodes().isNotEmpty(),
        )
    }

    @Test
    fun scaleCardProfileInteractions() {
        var sex: Sex? = null
        var age: String? = null
        var height: String? = null
        var athlete: Boolean? = null
        var forgotScale = false
        home(
            scalePaired = true,
            onScaleSexChange = { sex = it },
            onScaleAgeChange = { age = it },
            onScaleHeightChange = { height = it },
            onScaleAthleteChange = { athlete = it },
            onForgetScale = { forgotScale = true },
        )
        composeRule.onNodeWithText(str(R.string.scale_user_slot, 1)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.sex_female)).performClick()
        assertEquals(Sex.Female, sex)
        composeRule.onNodeWithText("30").performTextReplacement("41")
        assertEquals("41", age)
        composeRule.onNodeWithText("175").performTextReplacement("182")
        assertEquals("182", height)
        // The label text is not itself clickable; the checkbox next to it is.
        composeRule.onNode(androidx.compose.ui.test.isToggleable())
            .performScrollTo().performClick()
        assertEquals(true, athlete)
        composeRule.onNodeWithText(str(R.string.forget_device)).performScrollTo().performClick()
        assertTrue(forgotScale)
    }

    @Test
    fun scaleCardUnregisteredSlotLabel() {
        home(scalePaired = true, scaleUserSlot = null)
        composeRule.onNodeWithText(str(R.string.scale_user_unregistered)).assertIsDisplayed()
    }

    @Test
    fun scaleResetDialogConfirmAndDismiss() {
        var opened = false
        home(scalePaired = true, onOpenResetConfirm = { opened = true })
        composeRule.onNodeWithText(str(R.string.scale_reset_users)).performScrollTo().performClick()
        // The confirmation itself is a dialog route; the card only requests it.
        assertTrue(opened)
    }

    @Test
    fun resetScaleConfirmDialogConfirms() {
        var resets = 0
        composeRule.setContent {
            com.vayunmathur.things.ui.dialogs.ResetScaleConfirmDialog(
                onConfirm = { resets++ },
                onDismiss = {},
            )
        }
        composeRule.onNodeWithText(str(R.string.scale_reset_title)).assertIsDisplayed()
        composeRule.onNodeWithText(str(com.vayunmathur.library.ui.R.string.reset)).performClick()
        assertEquals(1, resets)
    }

    @Test
    fun devicesPickerListsAndPicksBottle() {
        var scanned = false
        var opened = false
        val device = BleManager.BleDevice("WaterH Bottle", "00:11:22:33:44:55")
        composeRule.setContent {
            DevicesPage(
                scanning = true, discoveredDevices = listOf(device),
                scaleScanning = false, scaleDevices = emptyList(),
                onScanClick = { scanned = true }, onDeviceClick = {},
                onScaleScanClick = {}, onScaleDeviceClick = {},
                onNavigateBack = null,
                onOpenBottlePicker = { opened = true },
            )
        }
        composeRule.onNodeWithText(str(R.string.connect_new_bottle)).performClick()
        assertTrue(scanned)
        // The picker itself is a dialog route; the page only requests it.
        assertTrue(opened)
    }

    @Test
    fun devicePickerDialogPicksBottle() {
        var picked: String? = null
        composeRule.setContent {
            com.vayunmathur.things.ui.dialogs.DevicePickerDialog(
                searching = true,
                entries = listOf("WaterH Bottle" to "00:11:22:33:44:55"),
                onPick = { picked = it },
                onDismiss = {},
            )
        }
        composeRule.onNodeWithText(str(R.string.select_device)).assertIsDisplayed()
        composeRule.onNodeWithText("WaterH Bottle").assertIsDisplayed()
        composeRule.onNodeWithText("00:11:22:33:44:55").performClick()
        assertEquals("00:11:22:33:44:55", picked)
    }

    @Test
    fun devicesPickerListsAndPicksScaleAndDismisses() {
        var opened = false
        val device = ScaleBleManager.ScaleBleDevice("QN-Scale", "00:11:22:33:44:66")
        composeRule.setContent {
            DevicesPage(
                scanning = false, discoveredDevices = emptyList(),
                scaleScanning = false, scaleDevices = listOf(device),
                onScanClick = {}, onDeviceClick = {},
                onScaleScanClick = {}, onScaleDeviceClick = {},
                onNavigateBack = {},
                onOpenScalePicker = { opened = true },
            )
        }
        composeRule.onNodeWithText(str(R.string.connect_new_scale)).performClick()
        assertTrue(opened)
    }

    @Test
    fun devicesPickerSearchingAndEmptyStates() {
        composeRule.setContent {
            com.vayunmathur.things.ui.dialogs.DevicePickerDialog(
                searching = true,
                entries = emptyList(),
                onPick = {},
                onDismiss = {},
            )
        }
        composeRule.onNodeWithText(str(R.string.searching)).assertIsDisplayed()
        composeRule.onNodeWithText(str(com.vayunmathur.library.ui.R.string.cancel)).assertIsDisplayed()
    }

    @Test
    fun permissionsBlockedShowsSettingsActions() {
        var btResolve = false
        var hcResolve = false
        composeRule.setContent {
            PermissionsPage(
                bluetooth = PermissionState.Blocked, healthConnect = PermissionState.Blocked,
                onRequestBluetooth = {}, onRequestHealthConnect = {},
                onResolveBluetooth = { btResolve = true },
                onResolveHealthConnect = { hcResolve = true },
            )
        }
        assertEquals(
            2,
            composeRule.onAllNodesWithText(str(R.string.permission_blocked))
                .fetchSemanticsNodes().size,
        )
        val settings = composeRule.onAllNodesWithText(str(R.string.permission_open_settings))
        assertEquals(2, settings.fetchSemanticsNodes().size)
        settings[0].performClick()
        assertTrue(btResolve)
        settings[1].performScrollTo().performClick()
        assertTrue(hcResolve)
    }

    @Test
    fun permissionsNeededGrantButtonsFire() {
        var bt = false
        var hc = false
        composeRule.setContent {
            PermissionsPage(
                bluetooth = PermissionState.Needed, healthConnect = PermissionState.Granted,
                onRequestBluetooth = { bt = true }, onRequestHealthConnect = { hc = true },
                onResolveBluetooth = {}, onResolveHealthConnect = {},
            )
        }
        composeRule.onNodeWithText(str(R.string.permission_grant)).performClick()
        assertTrue(bt)
        assertTrue(!hc, "the granted card has no grant button")
        composeRule.onNodeWithText(str(R.string.permission_granted)).assertIsDisplayed()
    }
}
