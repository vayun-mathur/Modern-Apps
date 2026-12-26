package com.vayunmathur.home.ui

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Form-factor E2E coverage for `:home`: verifies `Route.TvHubs` / `TvHub` /
 * `TvDevice` on TV devices and the honest phone picker gate on non-TV devices.
 *
 * One APK serves both form factors: `MainActivity` picks the TV host when
 * `FormFactor.isTv` is true (TV UI mode, or leanback without a touchscreen)
 * and the phone host otherwise. Uses monotonic [System.nanoTime] polling via
 * [HomeE2eHarness] and resets [com.vayunmathur.home.data.HomePrefs] between tests.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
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
    fun tvHubs_opensOnTv_honestPhoneGateOnNonTv() {
        val device = launchForFormFactor()
        val packageName = HomeE2eHarness.packageName()
        if (isTv(HomeE2eHarness.targetContext())) {
            HomeE2eHarness.waitText(device, TV_HUBS_TITLE)
            val state = waitAny(device, TV_NO_HUBS, BLOCKED, HomeE2eHarness.SEARCH_AGAIN)
            assertTrue(
                "TvHubs showed an unexpected state: $state",
                state == TV_NO_HUBS || state == BLOCKED || state == HomeE2eHarness.SEARCH_AGAIN,
            )
            HomeE2eHarness.waitText(device, HomeE2eHarness.SEARCH_AGAIN)
        } else {
            waitAny(device, HomeE2eHarness.NO_HUB_TITLE, BLOCKED, HomeE2eHarness.CONNECT_BUTTON)
            assertNull(
                "TV hub picker opened on a non-TV device",
                device.findObject(By.text(TV_HUBS_TITLE)),
            )
        }
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun tvHubsRetry_keepsTvPickerOnTv_honestPhoneGateOnNonTv() {
        val device = launchForFormFactor()
        val packageName = HomeE2eHarness.packageName()
        if (isTv(HomeE2eHarness.targetContext())) {
            HomeE2eHarness.waitText(device, TV_HUBS_TITLE)
            HomeE2eHarness.clickText(device, HomeE2eHarness.SEARCH_AGAIN)
            HomeE2eHarness.waitText(device, TV_HUBS_TITLE)
            waitAny(device, TV_NO_HUBS, BLOCKED, HomeE2eHarness.SEARCH_AGAIN)
        } else {
            waitAny(device, HomeE2eHarness.NO_HUB_TITLE, BLOCKED, HomeE2eHarness.CONNECT_BUTTON)
            assertNull(
                "TV hub picker opened on a non-TV device",
                device.findObject(By.text(TV_HUBS_TITLE)),
            )
        }
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun tvHubAndDevice_rememberedHubConnectsOnTv_orShowsPhoneLastHubOnPhone() {
        val seededHub = LoopbackMatterHub(LoopbackMatterHub.seededSnapshot()).also { hub = it }
        HomeE2eHarness.seedRememberedHub(seededHub.rememberedHub())

        val device = launchForFormFactor()
        val packageName = HomeE2eHarness.packageName()
        if (isTv(HomeE2eHarness.targetContext())) {
            HomeE2eHarness.waitText(device, TV_HUBS_TITLE)
            HomeE2eHarness.clickText(device, SEEDED_HUB_NAME)
            HomeE2eHarness.waitText(device, TV_DISCONNECT)
            HomeE2eHarness.clickText(device, "Living Lamp")
            HomeE2eHarness.waitText(device, TV_LEVEL_DOWN)
            HomeE2eHarness.waitText(device, TV_LEVEL_UP)
            HomeE2eHarness.clickText(device, TV_BACK)
            HomeE2eHarness.waitText(device, TV_DISCONNECT)
            HomeE2eHarness.clickText(device, TV_DISCONNECT)
            HomeE2eHarness.waitText(device, TV_HUBS_TITLE)
        } else {
            HomeE2eHarness.waitText(device, HomeE2eHarness.AUTOMATIONS)
            assertNotNull(
                "Remembered hub card missing on phone picker",
                HomeE2eHarness.scrollToObject(device, By.text(SEEDED_HUB_NAME)),
            )
            assertNull(device.findObject(By.text(TV_HUBS_TITLE)))
        }
        assertEquals(packageName, device.currentPackageName)
    }

    private fun launchForFormFactor(): UiDevice {
        val instrumentation = HomeE2eHarness.instrumentation()
        val device = UiDevice.getInstance(instrumentation)
        HomeE2eHarness.grantAllRequestedPermissions(instrumentation)
        HomeE2eHarness.startFreshMainActivity(instrumentation.targetContext)
        assertNull(
            "permission gate showing",
            device.wait(Until.findObject(By.text(GATE)), GATE_MS),
        )
        return device
    }

    private fun isTv(ctx: Context): Boolean {
        val uiMode =
            (ctx.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager)
                ?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
        if (uiMode) return true
        val pm = ctx.packageManager
        return pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK) &&
            !pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
    }

    private fun waitAny(
        device: UiDevice,
        vararg texts: String,
    ): String {
        var matched: String? = null
        val found =
            HomeE2eHarness.pollUntil(TIMEOUT_MS) {
                matched = texts.firstOrNull { device.findObject(By.text(it)) != null }
                matched != null
            }
        if (!found) {
            throw AssertionError("none appeared: ${texts.joinToString()}")
        }
        return requireNotNull(matched)
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val GATE_MS = 5_000L
        const val GATE = "Grant Required Permissions"
        const val TV_HUBS_TITLE = "Matter hubs"
        const val TV_NO_HUBS = "No hubs found. Set up a hub on your phone."
        const val BLOCKED = "Allow local network access to find hubs on your Wi-Fi."
        const val SEEDED_HUB_NAME = "Seeded Home Hub"
        const val TV_DISCONNECT = "Switch hub"
        const val TV_LEVEL_DOWN = "Level down"
        const val TV_LEVEL_UP = "Level up"
        const val TV_BACK = "Back"
    }
}
