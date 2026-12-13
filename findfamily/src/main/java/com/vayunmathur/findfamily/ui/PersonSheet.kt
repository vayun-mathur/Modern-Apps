package com.vayunmathur.findfamily.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.findfamily.R
import com.vayunmathur.findfamily.Route
import com.vayunmathur.findfamily.platform.FindFamilyViewModel
import com.vayunmathur.findfamily.network.Networking
import com.vayunmathur.findfamily.platform.PersonActions
import com.vayunmathur.findfamily.platform.PersonUiState
import com.vayunmathur.findfamily.platform.Platform
import com.vayunmathur.findfamily.platform.UwbSessionManager
import com.vayunmathur.findfamily.data.WatchDeviceLocationStore
import com.vayunmathur.findfamily.platform.RingController
import com.vayunmathur.findfamily.sync.WearFindFamilySync
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack

/**
 * Bottom-panel content for one person (`Route.PersonSheet`, an
 * `OverlayPage` route). The route argument is the selection: the
 * navigation layer delivers this content into the one persistent map
 * host's bottom panel (see `MainSheetContent`), and back returns the
 * panel to the family list. It is not a dialog.
 *
 * Hosts the person detail sheet. Find Nearby lives in the map's
 * transparent top bar and entering history on the history FAB, which
 * opens the separate `Route.PersonHistory` screen.
 */
@Composable
fun PersonSheet(
    backStack: NavBackStack<Route>,
    ffViewModel: FindFamilyViewModel,
    platform: Platform,
    userId: Long,
) {
    // A pushed person starts in present mode with no stale historical pin.
    LaunchedEffect(userId) { ffViewModel.mapState.clearHistoricalPosition() }

    val users by ffViewModel.users.collectAsState()
    val user = users.firstOrNull { it.id == userId }
    val userPositions by ffViewModel.latestLocationByUser.collectAsState()
    val waypoints by ffViewModel.waypoints.collectAsState()
    val globalSharingEnabled by ffViewModel.globalSharingEnabled.collectAsState()
    val crowdFindingEnabled by ffViewModel.crowdFindingEnabled.collectAsState()
    val connectedUsers by ffViewModel.connectedUsers.collectAsState()
    val watchLocationState by WatchDeviceLocationStore.get(LocalContext.current).latest.collectAsState()
    val isRingingState by RingController.ringing.collectAsState()
    val personScope = rememberCoroutineScope()
    val personContext = LocalContext.current

    val requestPickContact = platform.requestPickContact { name, photo ->
        ffViewModel.updateContactNamePhoto(userId, name, photo)
    }
    // Enabling sharing is where location permission belongs (staged from
    // the first frame): turning a person on requests foreground →
    // background → Bluetooth first and only then flips the switch; a
    // denial leaves sharing off and explains. Turning off never asks.
    val messenger = com.vayunmathur.library.ui.rememberMessenger()
    val locationDeniedMessage = stringResource(R.string.first_run_location_denied)
    val notificationsDeniedMessage = stringResource(R.string.notifications_denied)
    val ensureLocationSharing = rememberLocationSharingAction {
        messenger.show(locationDeniedMessage)
    }
    // A no-show watch is the first alert-relevant action: notifications are
    // requested here, at the watch, not at startup.
    val ensureNotifications = rememberNotificationPermissionAction {
        messenger.show(notificationsDeniedMessage)
    }
    val personActions = remember(
        ffViewModel,
        backStack,
        userId,
        requestPickContact,
        ensureLocationSharing,
        ensureNotifications,
    ) {
        object : PersonActions by ffViewModel {
            override fun ringWatch() {
                personScope.launch { WearFindFamilySync.get(personContext).ringWatch() }
            }

            override fun stopRinging() {
                RingController.stop(personContext)
            }

            override fun findWatch() {
                backStack.add(Route.DeviceFindWatch)
            }

            override fun changeConnectedContact() = requestPickContact()

            override fun setUserSharing(user: com.vayunmathur.findfamily.data.User, enabled: Boolean) {
                if (enabled) {
                    ensureLocationSharing { ffViewModel.setUserSharing(user, true) }
                } else {
                    ffViewModel.setUserSharing(user, false)
                }
            }

            override fun setNoShowAlert(
                user: com.vayunmathur.findfamily.data.User,
                waypointId: Long?,
                expectedAt: kotlin.time.Instant,
                graceMinutes: Int,
            ) {
                ensureNotifications {
                    ffViewModel.setNoShowAlert(user, waypointId, expectedAt, graceMinutes)
                }
            }
        }
    }

    Column(
        // Bottom is the panel's single owned inset: navigation-bar
        // clearance + 16.dp design (see sheetBottomPadding). The sheet
        // itself pads nothing inside, so this is the only count.
        Modifier
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = sheetBottomPadding(16.dp)),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
                if (user == null) {
                    // Row deleted (or not yet loaded): nothing to show.
                    Text(stringResource(R.string.person_not_found))
                } else {
                    PersonDetailSheet(
                        PersonUiState(
                            user,
                            userPositions[user.id],
                            waypoints,
                            globalSharingEnabled,
                            crowdFindingEnabled,
                            connectedUsers,
                            watchLocationState,
                            isRingingState,
                        ),
                        personActions,
                        onShowNoShowAlert = { backStack.add(Route.NoShowAlertDialog(userId)) },
                        onShowSecurityCode = { backStack.add(Route.SecurityCodeDialog(userId)) },
                        onDeletePerson = { ffViewModel.deleteUser(user); backStack.pop() },
                    )
                }
    }
}
