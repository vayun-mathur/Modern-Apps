package com.vayunmathur.launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.vayunmathur.library.ui.SettingsPage
import com.vayunmathur.launcher.platform.TvHomeState

/**
 * The TV launcher's own settings screen, built on the shared [SettingsPage]
 * system so its rows match every other app's settings. System TV settings and
 * network settings are actions here, not the destination itself: Back always
 * returns to the TV home.
 */
@Composable
fun TvSettingsScreen(
    state: TvHomeState,
    onBack: () -> Unit,
    onShowLabelsChange: (Boolean) -> Unit,
    onOpenSystemSettings: () -> Unit,
    onOpenNetworkSettings: () -> Unit,
    onRequestHomeRole: () -> Unit,
    onArmReorder: () -> Unit,
    onOpenAddMenu: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B0B0F))
            .padding(
                horizontal = TvHomeDesign.OverscanHorizontal,
                vertical = TvHomeDesign.OverscanVertical,
            ),
    ) {
        SettingsPage(
            title = "Launcher settings",
            onNavigateBack = onBack,
        ) {
            Section("Home") {
                if (!state.isDefaultHome) {
                    Action(
                        "Make default home",
                        "Use this launcher when you press Home",
                        onClick = onRequestHomeRole,
                    )
                }
                Action(
                    "Add an app",
                    "Pick an installed app for the Apps row",
                    onClick = onOpenAddMenu,
                )
                Action(
                    "Reorder apps",
                    "Go home ready to pick apps up and move them",
                    onClick = onArmReorder,
                )
            }
            Section("Appearance") {
                Toggle(
                    "App labels",
                    "Show app names under every banner, not only the focused one",
                    checked = state.showLabels,
                    onCheckedChange = onShowLabelsChange,
                )
            }
            Section("System") {
                Action(
                    "TV settings",
                    "Picture, sound and device settings",
                    onClick = onOpenSystemSettings,
                )
                Action(
                    "Network settings",
                    "Wi-Fi and network options",
                    onClick = onOpenNetworkSettings,
                )
            }
            Section {
                Info(
                    "Getting around",
                    "OK opens an app. Hold OK or press MENU on an app for Move, Replace " +
                        "and Remove. While reordering, arrows move the held app, OK drops " +
                        "it and Back cancels.",
                )
            }
        }
    }
}
