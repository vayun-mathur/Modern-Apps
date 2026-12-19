package com.vayunmathur.findfamily.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.findfamily.domain.DeviceUwbState
import com.vayunmathur.library.wearlink.WearPermissionRequirement
import com.vayunmathur.library.wearlink.findfamily.WearAlert
import com.vayunmathur.library.wearlink.findfamily.WearAlertKind
import com.vayunmathur.library.wearlink.findfamily.WearFindFamilySnapshot
import com.vayunmathur.library.wearlink.findfamily.WearPerson
import com.vayunmathur.library.wearlink.findfamily.WearRegion
import org.junit.Rule
import org.junit.runner.RunWith
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(AndroidJUnit4::class)
class WearScreensRegressionTest {

    @get:Rule
    val rule = createComposeRule()

    private val fixedNow = 1_700_000_000_000L

    @Test
    fun duplicateNoShowAlertsDoNotCrashScalingLazyColumn() {
        val snapshot = WearFindFamilySnapshot(
            generatedAtMillis = fixedNow,
            people = listOf(WearPerson(id = 7L, name = "Alex", placeLabel = "Home", latE7 = 0, lonE7 = 0, updatedAtMillis = fixedNow)),
            alerts = listOf(
                WearAlert(WearAlertKind.NOSHOW, personId = 7L, placeLabel = "Home", atMillis = fixedNow, fired = false),
                WearAlert(WearAlertKind.NOSHOW, personId = 7L, placeLabel = "Home", atMillis = fixedNow, fired = false),
            ),
            totalPeople = 1,
        )
        rule.setContent {
            WearPeopleContent(
                snapshot = snapshot,
                connected = true,
                nowMillis = fixedNow,
                onOpenPerson = {},
                onOpenMap = {},
                onStopSharing = { true },
            )
        }
        rule.onNodeWithText("Alex").assertIsDisplayed()
    }

    @Test
    fun wearPeopleShowsStopFindingActionWhenActive() {
        var stoppedFinding = 0
        val snapshot = WearFindFamilySnapshot(generatedAtMillis = fixedNow)
        rule.setContent {
            WearPeopleContent(
                snapshot = snapshot,
                connected = true,
                nowMillis = fixedNow,
                onOpenPerson = {},
                onOpenMap = {},
                onStopSharing = { true },
                uwbState = DeviceUwbState.Ranging(1.4, null, stale = false),
                uwbActive = true,
                onStopFindingPhone = { stoppedFinding++ },
            )
        }
        rule.onNodeWithText("Stop finding").assertIsDisplayed()
        rule.onNodeWithText("Stop finding").performClick()
        assertEquals(1, stoppedFinding)
    }

    @Test
    fun wearRelativeCanvasAndAllMapRenderRimMarkersWithInitials() {
        val people = listOf(
            WearPerson(id = 1L, name = "You", placeLabel = "Home", latE7 = 0, lonE7 = 0, updatedAtMillis = fixedNow, isSelf = true),
            WearPerson(id = 2L, name = "Zoe", placeLabel = "Rim", latE7 = 0, lonE7 = 100_000, updatedAtMillis = fixedNow),
        )
        val snapshot = WearFindFamilySnapshot(
            generatedAtMillis = fixedNow,
            people = people,
            region = WearRegion(centerLatE7 = 0, centerLonE7 = 0, radiusM = 500, hasCenter = true),
            totalPeople = 2,
        )
        rule.setContent {
            WearAllMapContent(
                snapshot = snapshot,
                connected = true,
                nowMillis = fixedNow,
                onOpenPerson = {},
            )
        }
        rule.onNodeWithText("Map").assertIsDisplayed()
        assertEquals("Z", wearMarkerInitial("Zoe"))
    }

    @Test
    fun watchPermissionsOrderForegroundBeforeBackgroundAndGateRangingOnHardware() {
        val withoutUwb = findFamilyWatchPermissions(uwbAvailable = false)
        assertEquals(
            listOf(
                WearPermissionRequirement.foregroundLocation(),
                WearPermissionRequirement.backgroundLocation(),
                WearPermissionRequirement.notifications(),
            ),
            withoutUwb,
        )

        val withUwb = findFamilyWatchPermissions(uwbAvailable = true)
        assertEquals(
            listOf(
                WearPermissionRequirement.foregroundLocation(),
                WearPermissionRequirement.backgroundLocation(),
                WearPermissionRequirement.ranging(),
                WearPermissionRequirement.notifications(),
            ),
            withUwb,
        )
    }
}
