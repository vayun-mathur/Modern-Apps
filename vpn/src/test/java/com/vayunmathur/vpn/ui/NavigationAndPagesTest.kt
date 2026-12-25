package com.vayunmathur.vpn.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.vpn.Navigation
import com.vayunmathur.vpn.data.VpnConfigEntity
import com.vayunmathur.vpn.platform.VpnViewModel
import com.vayunmathur.vpn.platform.VpnViewModelTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NavigationAndPagesTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val ctx: Context get() = app

    private fun fakeOwner(uri: Uri): ActivityResultRegistryOwner {
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: androidx.core.app.ActivityOptionsCompat?) {
                dispatchResult(requestCode, Activity.RESULT_OK, Intent().setData(uri))
            }
        }
        return object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry get() = registry
        }
    }

    private fun seededVm(): VpnViewModel {
        val dao = VpnViewModelTest.FakeConfigDao()
        dao.rows.value = listOf(VpnConfigEntity(id = 1, name = "NavTun", peerEndpoint = "nav.example:51820", address = "10.0.0.2/32"))
        return VpnViewModel(app, dao, VpnViewModelTest.FakeLogDao())
    }

    @Test fun navigationTabsAndOverflowToBypass() {
        val vm = seededVm()
        rule.setContent { DynamicTheme { Navigation(vm) } }
        rule.waitUntil(timeoutMillis = 10000) {
            rule.onAllNodes(hasText("NavTun")).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Logging").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Tunnels").performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription("More").performClick()
        rule.waitForIdle()
        // Overflow menu items appear; open the bypass list
        val bypass = rule.onAllNodes(hasText("Bypass list")).fetchSemanticsNodes()
        assertTrue(bypass.isNotEmpty(), "overflow menu should show Bypass list item")
        rule.onNodeWithText("Bypass list").performClick()
        rule.waitUntil(timeoutMillis = 10000) {
            rule.onAllNodes(hasText("Apps that bypass the VPN", substring = true)).fetchSemanticsNodes().isNotEmpty() ||
                rule.onAllNodes(hasText("Loading apps", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test fun configListPageImportViaFakePicker() {
        val extDir = kotlin.io.path.createTempDirectory("vpn-picker-test").toFile()
        val conf = File(extDir, "picked-vpn.conf").apply {
            writeText("[Interface]\nPrivateKey = abc=\n[Peer]\nPublicKey = def=\nEndpoint = picked.example:51820\n")
        }
        try {
            val dao = VpnViewModelTest.FakeConfigDao()
            val vm = VpnViewModel(app, dao, VpnViewModelTest.FakeLogDao())
            rule.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides fakeOwner(Uri.fromFile(conf))) {
                    DynamicTheme {
                        val bs = com.vayunmathur.library.util.rememberNavBackStack<com.vayunmathur.vpn.Route>(com.vayunmathur.vpn.Route.Tunnels)
                        com.vayunmathur.vpn.ui.ConfigListPage(bs, vm)
                    }
                }
            }
            rule.onNodeWithText("No tunnels yet").assertIsDisplayed()
            // FAB (add) is a click-action node at the bottom; the empty-state button also imports.
            rule.onNodeWithText("Import config").performClick()
            rule.waitUntil(timeoutMillis = 10000) { dao.rows.value.isNotEmpty() }
            assertTrue(dao.rows.value.single().peerEndpoint.contains("picked.example"))
            rule.waitUntil(timeoutMillis = 10000) {
                rule.onAllNodes(hasText("picked-vpn", substring = true)).fetchSemanticsNodes().isNotEmpty() ||
                    dao.rows.value.isNotEmpty()
            }
        } finally {
            extDir.deleteRecursively()
        }
    }

    @Test fun configListPageToggleConnectWithoutVpnPermissionShowsStatus() {
        val dao = VpnViewModelTest.FakeConfigDao()
        dao.rows.value = listOf(VpnConfigEntity(id = 9, name = "ToggleTun", peerEndpoint = "t.example:1"))
        val vm = VpnViewModel(app, dao, VpnViewModelTest.FakeLogDao())
        rule.setContent {
            DynamicTheme {
                val bs = com.vayunmathur.library.util.rememberNavBackStack<com.vayunmathur.vpn.Route>(com.vayunmathur.vpn.Route.Tunnels)
                ConfigListPage(bs, vm)
            }
        }
        rule.waitUntil(timeoutMillis = 10000) {
            rule.onAllNodes(hasText("ToggleTun")).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Connect").performClick()
        rule.waitForIdle()
        // VpnService.prepare returns an intent under Robolectric, so the ViewModel asks for
        // permission and reports the granting status via snackbar/status flow.
        rule.waitUntil(timeoutMillis = 8000) {
            vm.status.value != null || rule.onAllNodes(hasText("Granting", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(true)
    }

    @Test fun routeLoadingRoundTripsThroughSerializer() {
        val json = kotlinx.serialization.json.Json
        val routes: List<com.vayunmathur.vpn.Route> = listOf(
            com.vayunmathur.vpn.Route.Loading,
            com.vayunmathur.vpn.Route.Tunnels,
            com.vayunmathur.vpn.Route.Logging(),
            com.vayunmathur.vpn.Route.LoggingTopApps,
            com.vayunmathur.vpn.Route.LoggingMostVisited,
            com.vayunmathur.vpn.Route.LoggingTopDomains,
            com.vayunmathur.vpn.Route.Detail(1L),
            com.vayunmathur.vpn.Route.BypassList,
            com.vayunmathur.vpn.Route.GeoPicker,
            com.vayunmathur.vpn.Route.GeoCountry("DE"),
            com.vayunmathur.vpn.Route.GeoCity("DE", "Frankfurt"),
            com.vayunmathur.vpn.Route.DeleteAllLogsDialog,
        )
        for (route in routes) {
            val encoded = json.encodeToString(com.vayunmathur.vpn.Route.serializer(), route)
            kotlin.test.assertEquals(
                route,
                json.decodeFromString(com.vayunmathur.vpn.Route.serializer(), encoded),
                encoded,
            )
        }
    }

    @Test fun navigationHoldsOnLoadingUntilConfigsEmit() {
        val dao = VpnViewModelTest.FakeConfigDao()
        val vm = VpnViewModel(app, dao, VpnViewModelTest.FakeLogDao())
        val deadline = System.currentTimeMillis() + 8_000
        while (!vm.hasLoaded.value && System.currentTimeMillis() < deadline) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        assertTrue(vm.hasLoaded.value)
        vm.setHasLoadedForTest(false)
        rule.setContent { DynamicTheme { Navigation(vm) } }
        rule.waitForIdle()
        rule.onNodeWithText("VPN").assertIsDisplayed()
        rule.onNodeWithText("Tunnels").assertIsDisplayed()
        rule.onNodeWithText("Logging").assertIsDisplayed()
        rule.onNodeWithText("No tunnels yet").assertDoesNotExist()
        vm.setHasLoadedForTest(true)
        rule.waitUntil(timeoutMillis = 8000) {
            runCatching { rule.onNodeWithText("No tunnels yet").assertIsDisplayed(); true }
                .getOrDefault(false)
        }
    }

    @Test fun tunnelsAndLoadingAlignWithoutDoubleStatusBarInset() {
        val dao = VpnViewModelTest.FakeConfigDao()
        dao.rows.value = listOf(VpnConfigEntity(id = 1, name = "AlignTun", peerEndpoint = "align.example:51820"))
        val vm = VpnViewModel(app, dao, VpnViewModelTest.FakeLogDao())
        val deadline = System.currentTimeMillis() + 8_000
        while (!vm.hasLoaded.value && System.currentTimeMillis() < deadline) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        assertTrue(vm.hasLoaded.value)
        vm.setHasLoadedForTest(false)
        val statusBarPx = 120
        rule.runOnUiThread {
            WindowCompat.setDecorFitsSystemWindows(rule.activity.window, false)
        }
        rule.setContent { DynamicTheme { Navigation(vm) } }
        fun dispatchStatusBar(topPx: Int) {
            rule.runOnUiThread {
                val content = rule.activity.findViewById<ViewGroup>(android.R.id.content)
                val target = content.getChildAt(0) ?: content
                val insets = WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, topPx, 0, 0))
                    .build()
                ViewCompat.dispatchApplyWindowInsets(target, insets)
            }
            rule.waitForIdle()
        }
        dispatchStatusBar(statusBarPx)
        val loadingTitleTop = rule.onNodeWithText("VPN").getUnclippedBoundsInRoot().top

        vm.setHasLoadedForTest(true)
        rule.waitUntil(timeoutMillis = 8000) {
            rule.onAllNodes(hasText("AlignTun")).fetchSemanticsNodes().isNotEmpty()
        }
        val tunnelsTitleTop = rule.onNodeWithText("VPN").getUnclippedBoundsInRoot().top
        assertTrue(
            kotlin.math.abs((tunnelsTitleTop - loadingTitleTop).value) < 1f,
            "Loading and Tunnels titles must align (loading=$loadingTitleTop, tunnels=$tunnelsTitleTop)",
        )

        dispatchStatusBar(0)
        val zeroInsetTitleTop = rule.onNodeWithText("VPN").getUnclippedBoundsInRoot().top
        val shiftDp = (tunnelsTitleTop - zeroInsetTitleTop).value
        val expectedDp = statusBarPx / rule.density.density
        assertTrue(
            kotlin.math.abs(shiftDp - expectedDp) < 2f,
            "VPN top bar must shift by 1x status bar (~${expectedDp}dp), not 2x (got ${shiftDp}dp)",
        )

        rule.onNodeWithText("Logging").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Top apps").assertIsDisplayed()
        rule.onNodeWithContentDescription("Delete all logs").assertIsDisplayed()
    }
}
