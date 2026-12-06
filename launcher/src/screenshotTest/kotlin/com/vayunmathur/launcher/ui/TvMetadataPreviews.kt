package com.vayunmathur.launcher.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.launcher.platform.TvHdmiInput
import com.vayunmathur.launcher.platform.TvHomeState
import com.vayunmathur.launcher.platform.TvTile
import com.vayunmathur.library.ui.DynamicTheme

/** TV-shaped 1080p at TV density, so dp geometry matches a real 10-foot panel. */
private const val TV = "spec:width=1920px,height=1080px,dpi=320"

/**
 * TV listing images for `:launcher` (group = "tv"), rendered by
 * `:launcher:metadata`. Literal state only: banner drawables are absent, so
 * tiles show the large-icon fallback the home uses for apps without banner
 * art — the layout, rows, focus captions and type scale are the real ones.
 */
class TvMetadataPreviews {

    @PreviewTest
    @Preview(name = "1-tv-home", device = TV, group = "tv", showSystemUi = true)
    @Composable
    fun Preview1TvHome() {
        DynamicTheme(darkTheme = true) {
            TvHomeScreen(
                state = tvState(),
                onPressTile = {},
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
    }

    @PreviewTest
    @Preview(name = "2-tv-settings", device = TV, group = "tv", showSystemUi = true)
    @Composable
    fun Preview2TvSettings() {
        DynamicTheme(darkTheme = true) {
            TvSettingsScreen(
                state = tvState(),
                onBack = {},
                onShowLabelsChange = {},
                onOpenSystemSettings = {},
                onOpenNetworkSettings = {},
                onRequestHomeRole = {},
                onArmReorder = {},
                onOpenAddMenu = {},
            )
        }
    }

    private fun tvState() = TvHomeState(
        rowApps = listOf(
            "YouTube", "Netflix", "Prime Video", "Disney+", "Hulu", "Max",
            "Photos", "Music", "Maps", "Weather", "Files", "Camera",
        ).mapIndexed { index, label ->
            TvTile(
                packageName = "com.example.tv$index",
                label = label,
                banner = null,
                appIcon = null,
                userInstalled = true,
            )
        },
        showAppStore = true,
        hdmiInputs = listOf(
            TvHdmiInput("hdmi1", "HDMI 1"),
            TvHdmiInput("hdmi2", "HDMI 2"),
        ),
        isDefaultHome = true,
        loading = false,
        editHintSeen = false,
    )
}
