package com.vayunmathur.things.ui

import android.content.Context
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.things.R
import com.vayunmathur.things.platform.DeviceController.LinkState
import com.vayunmathur.things.platform.Sex
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertTrue

/** Home (bottle/scale cards, empty state), devices picker and permissions gate. */
@RunWith(RobolectricTestRunner::class)
class ThingsPagesTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun str(
        id: Int,
        vararg a: Any,
    ): String = context.getString(id, *a)

    private fun home(
        bottlePaired: Boolean = false,
        scalePaired: Boolean = false,
        onOpenDevices: () -> Unit = {},
        onForgetBottle: () -> Unit = {},
    ) {
        composeRule.setContent {
            HomePage(
                bottlePaired = bottlePaired,
                bottleLink = LinkState.Connected,
                bottleConnectionState = "Connected",
                tempC = 22,
                tds = 45,
                batteryPct = 80,
                charging = false,
                volumePct = 65,
                lastUpdatedMillis = null,
                scalePaired = scalePaired,
                scaleLink = LinkState.Waiting,
                scaleConnectionState = "Waiting",
                scaleUserSlot = 1,
                scaleSex = Sex.Male,
                scaleAge = "30",
                scaleHeight = "175",
                scaleAthlete = false,
                onScaleSexChange = {},
                onScaleAgeChange = {},
                onScaleHeightChange = {},
                onScaleAthleteChange = {},
                onForgetBottle = onForgetBottle,
                onForgetScale = {},
                onOpenDevices = onOpenDevices,
            )
        }
    }

    @Test
    fun homeEmptyStatePromptsAddDevice() {
        var opened = false
        home(onOpenDevices = { opened = true })
        composeRule.onNodeWithText(str(R.string.no_devices)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.add_device)).performClick()
        assertTrue(opened)
    }

    @Test
    fun homeBottleCardShowsTelemetryAndForget() {
        var forgot = false
        home(bottlePaired = true, onForgetBottle = { forgot = true })
        composeRule
            .onNodeWithText(str(R.string.bottle_status))
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        composeRule
            .onNodeWithText("Connected")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        composeRule.onNodeWithText(str(R.string.percent, 80)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.percent, 65)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.forget_device)).performClick()
        assertTrue(forgot)
    }

    @Test
    fun homeTopBarActionHasAddDeviceContentDescription() {
        var opened = false
        home(bottlePaired = true, onOpenDevices = { opened = true })
        composeRule.onNodeWithContentDescription(str(R.string.add_device)).performClick()
        assertTrue(opened)
    }

    @Test
    @Config(qualifiers = "w1000dp-h800dp")
    fun homeExpandedRendersBothCardsSideBySide() {
        home(bottlePaired = true, scalePaired = true)
        composeRule.onNodeWithText(str(R.string.bottle_status)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.scale_title)).assertIsDisplayed()
    }

    @Test
    fun homeScaleCardShowsProfileInputs() {
        home(scalePaired = true)
        composeRule.onNodeWithText("175").assertIsDisplayed()
    }

    @Test
    fun permissionsNeededShowsRequestActions() {
        var bluetoothRequested = false
        var healthRequested = false
        composeRule.setContent {
            PermissionsPage(
                bluetooth = PermissionState.Needed,
                healthConnect = PermissionState.Needed,
                onRequestBluetooth = { bluetoothRequested = true },
                onRequestHealthConnect = { healthRequested = true },
                onResolveBluetooth = {},
                onResolveHealthConnect = {},
            )
        }
        composeRule
            .onNodeWithText(str(R.string.permissions_title))
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        composeRule.onNodeWithText(str(R.string.permission_bluetooth)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.permission_health_connect)).assertIsDisplayed()
        assertTrue(!bluetoothRequested && !healthRequested)
    }

    @Test
    @Config(qualifiers = "w1000dp-h800dp")
    fun permissionsExpandedRendersBothCards() {
        composeRule.setContent {
            PermissionsPage(
                bluetooth = PermissionState.Needed,
                healthConnect = PermissionState.Blocked,
                onRequestBluetooth = {},
                onRequestHealthConnect = {},
                onResolveBluetooth = {},
                onResolveHealthConnect = {},
            )
        }
        composeRule.onNodeWithText(str(R.string.permission_bluetooth)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.permission_health_connect)).assertIsDisplayed()
    }

    @Test
    fun permissionsGrantedShowsGrantedState() {
        composeRule.setContent {
            PermissionsPage(
                bluetooth = PermissionState.Granted,
                healthConnect = PermissionState.Granted,
                onRequestBluetooth = {},
                onRequestHealthConnect = {},
                onResolveBluetooth = {},
                onResolveHealthConnect = {},
            )
        }
        composeRule.onNodeWithText(str(R.string.permissions_title)).assertIsDisplayed()
    }

    @Test
    fun devicesPageScanButtonsFire() {
        var bottleScan = false
        var scaleScan = false
        composeRule.setContent {
            DevicesPage(
                onScanClick = { bottleScan = true },
                onScaleScanClick = { scaleScan = true },
                onNavigateBack = {},
            )
        }
        composeRule.onNodeWithText(str(R.string.connect_new_bottle)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.connect_new_bottle)).performClick()
        assertTrue(bottleScan)
        assertTrue(!scaleScan)
    }

    @Test
    @Config(qualifiers = "w1000dp-h800dp")
    fun devicesPageExpandedRendersBothActions() {
        var scaleScan = false
        composeRule.setContent {
            DevicesPage(
                onScanClick = {},
                onScaleScanClick = { scaleScan = true },
                onNavigateBack = {},
            )
        }
        composeRule.onNodeWithText(str(R.string.connect_new_bottle)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.connect_new_scale)).assertIsDisplayed().performClick()
        assertTrue(scaleScan)
    }
}
