package com.vayunmathur.launcher.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.launcher.platform.TvHdmiInput
import com.vayunmathur.launcher.platform.TvHomeState
import com.vayunmathur.launcher.platform.TvTile
import com.vayunmathur.launcher.ui.components.TvBannerTile
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals

/**
 * Compose tests (Robolectric + createComposeRule) for the TV home screen:
 * [TvBannerTile] states and press handling, [TvAppGrid] rows, [TvInputsRow]/[TvActionsRow]
 * inputs/store tiles, and [TvHomeScreen] end to end.
 */
@RunWith(AndroidJUnit4::class)
class LauncherTvUiTest {

    @get:Rule val rule = createComposeRule()

    private fun tile(pkg: String, label: String) = TvTile(
        packageName = pkg,
        label = label,
        banner = null,
        appIcon = null,
        userInstalled = true,
    )

    private val tiles = listOf(
        tile("com.example.a", "Alpha"),
        tile("com.example.b", "Beta"),
        tile("com.example.c", "Gamma"),
    )

    @Test fun bannerTileRendersLabelAndPresses() {
        var pressed = false
        rule.setContent {
            TvBannerTile(
                tile = tiles[0],
                tileWidth = 200.dp,
                artHeight = 100.dp,
                moving = false,
                dimmed = false,
                focusRequester = null,
                onPress = { pressed = true },
                onEdit = {},
                onMove = {},
            )
        }
        // Label shows on the tile and in the caption below it.
        assertEquals(2, rule.onAllNodesWithText("Alpha").fetchSemanticsNodes().size)
        rule.onAllNodesWithText("Alpha")[0].performClick()
        assertEquals(true, pressed)
    }

    @Test fun tileWithBannerArtRenders() {
        rule.setContent {
            TvBannerTile(
                tile = tiles[0].copy(banner = android.graphics.drawable.ColorDrawable(0xFF112233.toInt())),
                tileWidth = 200.dp,
                artHeight = 100.dp,
                moving = false,
                dimmed = false,
                focusRequester = null,
                onPress = {},
                onEdit = {},
                onMove = {},
            )
        }
        rule.waitForIdle()
    }

    @Test fun tileTransitionsFromNullPlaceholderToDecodedBannerKeepingFocus() {
        val requester = androidx.compose.ui.focus.FocusRequester()
        var currentTile by mutableStateOf(tiles[0])
        var focusedPkg: String? = null
        rule.setContent {
            TvBannerTile(
                tile = currentTile,
                tileWidth = 200.dp,
                artHeight = 100.dp,
                moving = false,
                dimmed = false,
                focusRequester = requester,
                onPress = {},
                onEdit = {},
                onMove = {},
                onFocusTile = { focusedPkg = it },
            )
        }
        rule.runOnIdle { requester.requestFocus() }
        rule.waitForIdle()
        assertEquals("com.example.a", focusedPkg)
        assertEquals(2, rule.onAllNodesWithText("Alpha").fetchSemanticsNodes().size)

        rule.runOnIdle {
            currentTile = currentTile.copy(
                banner = android.graphics.drawable.ColorDrawable(0xFF224466.toInt()),
                versionCode = 1L,
                lastUpdateTime = 1000L,
            )
        }
        rule.waitForIdle()
        assertEquals("com.example.a", focusedPkg)
        rule.onNodeWithText("Alpha").assertIsDisplayed()
    }

    @Test fun focusedTileShowsRing() {
        val requester = androidx.compose.ui.focus.FocusRequester()
        rule.setContent {
            TvBannerTile(
                tile = tiles[0],
                tileWidth = 200.dp,
                artHeight = 100.dp,
                moving = false,
                dimmed = false,
                focusRequester = requester,
                onPress = {},
                onEdit = {},
                onMove = {},
            )
        }
        rule.runOnIdle { requester.requestFocus() }
        rule.waitForIdle()
        // Focused: caption still shows under the ring.
        assertEquals(2, rule.onAllNodesWithText("Alpha").fetchSemanticsNodes().size)
    }

    @Test fun dimmedTileRenders() {
        rule.setContent {
            TvBannerTile(
                tile = tiles[1],
                tileWidth = 200.dp,
                artHeight = 100.dp,
                moving = false,
                dimmed = true,
                focusRequester = null,
                onPress = {},
                onEdit = {},
                onMove = {},
            )
        }
        assertEquals(2, rule.onAllNodesWithText("Beta").fetchSemanticsNodes().size)
    }

    @Test fun movingTileShowsMovingBadge() {
        rule.setContent {
            TvBannerTile(
                tile = tiles[0],
                tileWidth = 200.dp,
                artHeight = 100.dp,
                moving = true,
                dimmed = false,
                focusRequester = null,
                onPress = {},
                onEdit = {},
                onMove = {},
            )
        }
        rule.onNodeWithText("MOVING", substring = true).assertIsDisplayed()
    }

    @Test fun appGridRendersRowTiles() {
        rule.setContent {
            TvAppGrid(
                state = TvHomeState(rowApps = tiles),
                onPressTile = {},
                onOpenEditMenu = {},
                onMoveKey = { _, _ -> },
            )
        }
        assertEquals(2, rule.onAllNodesWithText("Alpha").fetchSemanticsNodes().size)
        assertEquals(2, rule.onAllNodesWithText("Beta").fetchSemanticsNodes().size)
        assertEquals(2, rule.onAllNodesWithText("Gamma").fetchSemanticsNodes().size)
    }

    @Test fun appGridPressReachesCallback() {
        var pressed: String? = null
        rule.setContent {
            TvAppGrid(
                state = TvHomeState(rowApps = tiles),
                onPressTile = { pressed = it },
                onOpenEditMenu = {},
                onMoveKey = { _, _ -> },
            )
        }
        rule.onAllNodesWithText("Beta")[0].performClick()
        assertEquals("com.example.b", pressed)
    }

    @Test fun inputsRowRendersInputs() {
        rule.setContent {
            TvInputsRow(
                inputs = listOf(TvHdmiInput("hdmi1", "HDMI 1")),
                onOpenInput = {},
            )
        }
        rule.onNodeWithText("HDMI 1").assertIsDisplayed()
    }

    @Test fun actionsRowRendersStoreAndSettings() {
        rule.setContent {
            TvActionsRow(
                state = TvHomeState(showAppStore = true, isDefaultHome = true, systemSettingsAvailable = true),
                onOpenAppStore = {},
                onOpenAddMenu = {},
                onToggleReorder = {},
                onOpenSettings = {},
                onRequestHomeRole = {},
            )
        }
        rule.onNodeWithText("App Store").assertIsDisplayed()
        rule.onNodeWithText("Settings").assertIsDisplayed()
        rule.onNodeWithText("Add app").assertIsDisplayed()
    }

    @Test fun homeScreenRendersClockAndTiles() {
        var pressed: String? = null
        rule.setContent {
            TvHomeScreen(
                state = TvHomeState(rowApps = tiles),
                onPressTile = { pressed = it },
                onOpenAppStore = {},
                onOpenInput = {},
                onOpenSettings = {},
                onOpenNetworkSettings = {},
                onOpenEditMenu = {},
                onCloseEditMenu = {},
                onStartMove = {},
                onCancelMove = {},
                onToggleReorder = {},
                onDisarmReorder = {},
                onMoveKey = { _, _ -> },
                onRemoveTile = {},
                onOpenAddMenu = {},
                onPickAddCandidate = {},
                onUninstallOrInfo = {},
                        onRequestHomeRole = {},
            )
        }
        assertEquals(2, rule.onAllNodesWithText("Alpha").fetchSemanticsNodes().size)
        rule.onAllNodesWithText("Alpha")[0].performClick()
        assertEquals("com.example.a", pressed)
    }
}
