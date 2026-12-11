package com.vayunmathur.euicc.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.vayunmathur.euicc.R
import com.vayunmathur.euicc.Route
import com.vayunmathur.euicc.data.Profile
import com.vayunmathur.euicc.platform.EuiccScreenState
import com.vayunmathur.library.ui.AppBarSize
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconRefresh
import com.vayunmathur.library.ui.IconSim
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.SetupAction
import com.vayunmathur.library.ui.SetupScaffold
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.paneContentMargin
import com.vayunmathur.library.util.NavBackStack

/**
 * The profile list, and the screen Settings opens for "eSIM".
 *
 * Split into an enabled section and an "Available carriers" section the way the platform's
 * own LPA does, because on a phone the distinction is the whole point: exactly one profile
 * carries service at a time, and the rest are parked.
 *
 * With nothing installed the list would be two empty headings and an "Add SIM" row, so an
 * empty eUICC gets a [SetupScaffold] instead - which is what a new device actually shows.
 */
@Composable
fun EuiccHomeScreen(
    state: EuiccScreenState,
    backStack: NavBackStack<Route>,
    onReload: () -> Unit,
    onAddSim: () -> Unit,
) {
    val enabled = state.profiles.filter { it.isEnabled }
    val disabled = state.profiles.filterNot { it.isEnabled }

    if (state.profiles.isEmpty() && !state.loading && state.error == null) {
        SetupScaffold(
            title = stringResource(R.string.no_profiles_title),
            subtitle = stringResource(R.string.no_profiles_body),
            icon = { IconSim() },
            primaryAction = SetupAction(stringResource(R.string.add_profile_title), onAddSim),
            secondaryAction = SetupAction(
                label = stringResource(R.string.device_info_title),
                onClick = {
                    backStack.pushOrReplace(Route.DeviceInfo) {
                        it is Route.ProfileDetail || it is Route.DeviceInfo
                    }
                },
            ),
            isRefreshing = state.loading,
            onRefresh = onReload,
        )
        return
    }

    val horizontalMargin = paneContentMargin()
    AppScaffold(
        title = stringResource(R.string.app_name),
        size = AppBarSize.LargeFlexible,
        isRefreshing = state.loading,
        onRefresh = onReload,
        actions = {
            IconButton(onClick = onAddSim, enabled = !state.loading) { IconAdd() }
            IconButton(onClick = onReload, enabled = !state.loading) { IconRefresh() }
        },
    ) { pad ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(pad)) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = Spacing.sm),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                state.error?.let { error ->
                    item(key = "error") {
                        Text(
                            error,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier
                                .padding(horizontal = horizontalMargin, vertical = Spacing.sm)
                                .semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                }
                if (enabled.isNotEmpty()) {
                    item(key = "enabled") {
                        SettingsSection(title = stringResource(R.string.esim_enabled)) {
                            for (profile in enabled) ProfileRow(profile, backStack)
                        }
                    }
                }
                if (disabled.isNotEmpty()) {
                    item(key = "disabled") {
                        SettingsSection(title = stringResource(R.string.available_carriers)) {
                            for (profile in disabled) ProfileRow(profile, backStack)
                        }
                    }
                }
                item(key = "actions") {
                    SettingsSection {
                        SettingsRow(
                            title = stringResource(R.string.add_profile_title),
                            enabled = !state.loading,
                            onClick = onAddSim,
                            leadingContent = { IconAdd() },
                        )
                        SettingsRow(
                            title = stringResource(R.string.device_info_title),
                            onClick = {
                                backStack.pushOrReplace(Route.DeviceInfo) {
                                    it is Route.ProfileDetail || it is Route.DeviceInfo
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileRow(profile: Profile, backStack: NavBackStack<Route>) {
    val statusDescription = stringResource(
        if (profile.isEnabled) R.string.profile_status_enabled
        else R.string.profile_status_disabled,
    )
    SettingsRow(
        title = profile.displayName,
        modifier = Modifier.semantics { stateDescription = statusDescription },
        supportingText = profile.serviceProvider.ifBlank { profile.iccidDisplay },
        onClick = {
            backStack.pushOrReplace(Route.ProfileDetail(profile.iccid)) {
                it is Route.ProfileDetail || it is Route.DeviceInfo
            }
        },
        leadingContent = { IconSim() },
        titleSharedKey = "euicc-profile-name-${profile.iccid}",
    )
}
