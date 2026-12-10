package com.vayunmathur.travel.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconFlight
import com.vayunmathur.library.ui.IconHotel
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.util.BottomNavBar
import com.vayunmathur.library.util.BottomNavBarItem
import com.vayunmathur.travel.R

/**
 * Startup loading screen for `Route.Loading`: keeps the home top app bar,
 * settings action, and bottom navigation bar (Flights selected) visible with
 * the scaffold's pull-to-refresh indicator while initial Room data loads,
 * leaving the body clean with no empty-state text or skeleton placeholders.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TravelLoadingScreen(
    onOpenSettings: (() -> Unit)? = null,
) {
    AppScaffold(
        title = stringResource(R.string.app_name),
        actions = {
            if (onOpenSettings != null) {
                IconButton(onClick = onOpenSettings) { IconSettings() }
            } else {
                IconButton(onClick = {}, enabled = false) { IconSettings() }
            }
        },
        bottomBar = {
            BottomNavBar {
                BottomNavBarItem(
                    selected = true,
                    onClick = {},
                    enabled = false,
                    icon = { IconFlight() },
                    label = stringResource(R.string.flights),
                )
                BottomNavBarItem(
                    selected = false,
                    onClick = {},
                    enabled = false,
                    icon = { IconHotel() },
                    label = stringResource(R.string.stays),
                )
            }
        },
        isRefreshing = true,
        refreshEnabled = false,
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding))
    }
}
