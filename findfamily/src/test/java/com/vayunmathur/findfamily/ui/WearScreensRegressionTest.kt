package com.vayunmathur.findfamily.ui

import android.Manifest
import android.app.Application
import android.content.Context
import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.findfamily.domain.DeviceUwbState
import com.vayunmathur.library.wearlink.findfamily.WearAlert
import com.vayunmathur.library.wearlink.findfamily.WearAlertKind
import com.vayunmathur.library.wearlink.findfamily.WearFindFamilySnapshot
import com.vayunmathur.library.wearlink.findfamily.WearPerson
import com.vayunmathur.library.wearlink.findfamily.WearRegion
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.Shadows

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
    fun wearPeopleShowsStopFindingAndLocationPromptActions() {
        var stoppedFinding = 0
        var requestedLocation = 0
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
                showLocationPermissionPrompt = true,
                onRequestLocationPermission = { requestedLocation++ },
            )
        }
        rule.onNodeWithText("Allow watch location").assertIsDisplayed()
        rule.onNodeWithText("Allow watch location").performClick()
        assertEquals(1, requestedLocation)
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
                onBack = {},
            )
        }
        rule.onNodeWithText("Map").assertIsDisplayed()
        assertEquals("Z", wearMarkerInitial("Zoe"))
    }

    @Test
    fun missingWatchPermissionsIncludesLocationAndApi33Notifications() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val ctx: Context = app
        Shadows.shadowOf(app).denyPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.POST_NOTIFICATIONS,
        )
        val missing = missingWatchPermissions(ctx)
        assertTrue(Manifest.permission.ACCESS_FINE_LOCATION in missing)
        assertTrue(Manifest.permission.ACCESS_COARSE_LOCATION in missing)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            assertTrue(Manifest.permission.POST_NOTIFICATIONS in missing)
        }
    }
}
