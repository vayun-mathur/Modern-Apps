package com.vayunmathur.euicc.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.vayunmathur.euicc.R
import com.vayunmathur.euicc.Route
import com.vayunmathur.euicc.platform.EuiccScreenState
import com.vayunmathur.library.ui.DetailScaffold
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.sharedText

/**
 * One profile: what it is, and the three things that can be done to it.
 *
 * Enable, disable and erase all go through confirmation dialog routes because each one
 * drops the device's connection - switching carriers is not undoable from a spinner. The
 * wording is the platform LPA's, so the consequence reads the same as it would on stock.
 *
 * The profile is looked up from [state] by ICCID on every recomposition rather than passed
 * in, so it stays current across the reload that follows each mutation. If the lookup
 * fails the profile was erased, and the screen pops itself.
 */
@Composable
fun ProfileDetailScreen(
    iccid: String,
    state: EuiccScreenState,
    backStack: NavBackStack<Route>,
) {
    val profile = state.profiles.firstOrNull { it.iccid == iccid }
    if (profile == null) {
        // Still loading, erased, or the eUICC was re-read and no longer reports it.
        if (state.loading) {
            // Profile is null while loading: refresh follows that same state condition, not a hardcoded true.
            DetailScaffold(title = "", onNavigateBack = { backStack.pop() }, isRefreshing = state.loading) {}
        } else {
            LaunchedEffect(iccid) { backStack.pop() }
        }
        return
    }

    val label = profile.displayName

    DetailScaffold(
        // The row the user tapped on the home list carries this name up into the bar. The slot
        // overload rather than the `backStack` one, which only takes a plain String.
        title = {
            Text(
                label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.sharedText("euicc-profile-name-${profile.iccid}"),
            )
        },
        onNavigateBack = { backStack.pop() },
        isRefreshing = state.loading,
        actions = {
            TextButton(onClick = { backStack.add(Route.RenameProfileDialog(profile.iccid)) }, enabled = !state.loading) {
                Text(stringResource(UiR.string.rename), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
    ) {
        state.error?.let { error ->
            Text(
                error,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier
                    .padding(vertical = Spacing.sm)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        SettingsSection {
            SettingsRow(
                title = stringResource(R.string.profile_status),
                supportingText = stringResource(
                    if (profile.isEnabled) R.string.profile_status_enabled
                    else R.string.profile_status_disabled,
                ),
            )
            if (profile.serviceProvider.isNotBlank()) {
                SettingsRow(
                    title = stringResource(R.string.profile_provider),
                    supportingText = profile.serviceProvider,
                )
            }
            SettingsRow(
                title = stringResource(R.string.profile_iccid),
                supportingText = profile.iccidDisplay,
            )
        }
        SettingsSection {
            if (profile.isEnabled) {
                SettingsRow(
                    title = stringResource(R.string.disable_profile_title),
                    enabled = !state.loading,
                    onClick = { backStack.add(Route.DisableProfileDialog(profile.iccid)) },
                )
            } else {
                SettingsRow(
                    title = stringResource(R.string.enable_profile_title),
                    enabled = !state.loading,
                    onClick = { backStack.add(Route.EnableProfileDialog(profile.iccid)) },
                )
            }
            SettingsRow(
                title = stringResource(R.string.erase_sim_confirm_button),
                enabled = !state.loading,
                onClick = { backStack.add(Route.EraseProfileDialog(profile.iccid)) },
            )
        }
    }
}
