package com.vayunmathur.findfamily
import com.vayunmathur.findfamily.ui.MissingFeaturesDialog

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.vayunmathur.findfamily.domain.AddInvite
import com.vayunmathur.findfamily.platform.FindFamilyViewModel
import com.vayunmathur.findfamily.platform.Platform
import com.vayunmathur.findfamily.ui.FindFamilyLoadingSheet
import com.vayunmathur.findfamily.ui.FirstRunSheet
import com.vayunmathur.findfamily.ui.MainPage
import com.vayunmathur.findfamily.ui.PersonSheet
import com.vayunmathur.findfamily.ui.WatchSheet
import com.vayunmathur.findfamily.ui.WaypointSheet
import com.vayunmathur.findfamily.ui.PersonHistoryPage
import com.vayunmathur.findfamily.ui.UwbRangingScreen
import com.vayunmathur.findfamily.ui.DeviceFindScreen
import com.vayunmathur.findfamily.ui.dialogs.AddLinkDialog
import com.vayunmathur.findfamily.ui.dialogs.AddPersonDialog
import com.vayunmathur.findfamily.ui.dialogs.AddTrackerDialog
import com.vayunmathur.findfamily.ui.dialogs.NoShowAlertDialog
import com.vayunmathur.findfamily.platform.PersonActions
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.findfamily.ui.rememberNotificationPermissionAction
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.ui.dialog.DatePickerDialog
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.OverlayPage
import com.vayunmathur.library.util.rememberOverlayLoadingNavBackStack
import kotlin.time.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

@Composable
fun Navigation(
    platform: Platform,
    ffViewModel: FindFamilyViewModel,
    showMissingFeatures: Boolean,
    deepLinkUwbPeerId: Long? = null,
    onDeepLinkUwbConsumed: () -> Unit = {},
    deepLinkAddInvite: AddInvite? = null,
    onDeepLinkAddConsumed: () -> Unit = {},
    noShowTarget: Pair<Long, Long?>? = null,
    onNoShowTargetConsumed: () -> Unit = {},
    showFirstRun: Boolean = false,
    onFirstRunFinished: () -> Unit = {},
    showPermissionUpgrade: Boolean = false,
) {
    val hasLoaded by ffViewModel.hasLoaded.collectAsStateWithLifecycle()
    val backStack = rememberOverlayLoadingNavBackStack<Route>(
        host = Route.MainPage,
        loading = Route.Loading,
        ready = hasLoaded,
    )

    // Staged first-run sheet, first-run users only. Wait until initial Room
    // data has loaded so FirstRunSheet never pops over Route.Loading before
    // family state is known; once loaded, dismissing ("Later") does not
    // re-push it in the same launch.
    LaunchedEffect(hasLoaded, showFirstRun) {
        if (hasLoaded && showFirstRun && backStack.backStack.lastOrNull() !is Route.FirstRunSheet) {
            backStack.add(Route.FirstRunSheet)
        }
    }

    LaunchedEffect(showPermissionUpgrade) {
        if (showPermissionUpgrade && backStack.backStack.lastOrNull() !is Route.PermissionUpgradeDialog) {
            backStack.add(Route.PermissionUpgradeDialog)
        }
    }

    LaunchedEffect(showMissingFeatures) {
        if (showMissingFeatures) {
            backStack.add(Route.MissingFeaturesDialog)
        }
    }

    LaunchedEffect(deepLinkUwbPeerId) {
        if (deepLinkUwbPeerId != null) {
            backStack.add(Route.UwbRangingPage(deepLinkUwbPeerId))
            onDeepLinkUwbConsumed()
        }
    }

    // A tapped invite prefills the Add Person dialog; the user still explicitly
    // accepts, so the connection/crypto flow is unchanged.
    LaunchedEffect(deepLinkAddInvite) {
        if (deepLinkAddInvite != null) {
            backStack.add(Route.AddPersonDialog(deepLinkAddInvite.id, deepLinkAddInvite.fingerprint))
            onDeepLinkAddConsumed()
        }
    }

    // A tapped no-show notification opens the watched person's sheet over
    // the map once initial Room data has loaded so it never stacks over
    // Route.Loading or opens before the watched user is available.
    LaunchedEffect(hasLoaded, noShowTarget) {
        if (hasLoaded && noShowTarget != null) {
            backStack.pushOrReplace(Route.PersonSheet(noShowTarget.first)) {
                it is Route.Loading || it is Route.PersonSheet || it is Route.WatchSheet || it is Route.WaypointSheet
            }
            onNoShowTargetConsumed()
        }
    }

    MainNavigation(backStack) {
        entry<Route.MainPage> {
            MainPage(platform, backStack, ffViewModel)
        }
        // Startup loading overlay: keeps MainPage (and its live map) mounted
        // while rendering the loading indicator inside the bottom sheet until
        // Room emits the first users snapshot.
        entry<Route.Loading>(metadata = OverlayPage()) {
            FindFamilyLoadingSheet()
        }
        // Person/waypoint routes are overlay panels on the one persistent
        // MainPage host: OverlayPage keeps MainPage composed underneath in
        // the same scene and delivers this entry's panel content into its
        // bottom sheet (side panel on expanded width), so the sheet state
        // is created once and the map never re-enters. Back pops the
        // overlay and the panel returns to the family list.
        entry<Route.PersonSheet>(metadata = OverlayPage()) {
            PersonSheet(backStack, ffViewModel, platform, it.userId)
        }
        entry<Route.WatchSheet>(metadata = OverlayPage()) {
            WatchSheet(backStack, ffViewModel)
        }
        entry<Route.WaypointSheet>(metadata = OverlayPage()) {
            WaypointSheet(backStack, ffViewModel, it.waypointId)
        }
        // History is a separate full screen with its own map, not a mode of
        // the map page: it pushes like any other screen and back pops to the
        // live map underneath.
        entry<Route.PersonHistory> {
            PersonHistoryPage(backStack, ffViewModel, it.userId)
        }
        entry<Route.UserPageHistoryDatePicker>(metadata = DialogPage()) {
            DatePickerDialog(
                backStack,
                "HistoryDatePicker",
                it.initialDate,
                maxDate = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
            )
        }
        entry<Route.AddPersonDialog>(metadata = DialogPage()) {
            AddPersonDialog(backStack, ffViewModel, platform, it.id, it.fingerprint)
        }
        entry<Route.AddLinkDialog>(metadata = DialogPage()) {
            AddLinkDialog(backStack, ffViewModel)
        }
        entry<Route.AddTrackerDialog>(metadata = DialogPage()) {
            AddTrackerDialog(backStack)
        }
        entry<Route.MissingFeaturesDialog>(metadata = DialogPage()) {
            MissingFeaturesDialog(backStack)
        }
        // First run is a staged panel over the map, not a modal dialog:
        // same overlay kind, delivered into the host's sheet.
        entry<Route.FirstRunSheet>(metadata = OverlayPage()) {
            FirstRunSheet(backStack, ffViewModel, onFinished = onFirstRunFinished)
        }
        entry<Route.UwbRangingPage> {
            UwbRangingScreen(backStack, ffViewModel, it.userId)
        }
        entry<Route.DeviceFindWatch> {
            DeviceFindScreen(backStack)
        }
        entry<Route.SecurityCodeDialog>(metadata = DialogPage()) {
            val users by ffViewModel.users.collectAsState()
            users.firstOrNull { u -> u.id == it.userId }?.let { user ->
                com.vayunmathur.findfamily.ui.dialogs.SecurityCodeDialog(user) { backStack.pop() }
            }
        }
        entry<Route.NoShowAlertDialog>(metadata = DialogPage()) {
            val users by ffViewModel.users.collectAsState()
            val waypoints by ffViewModel.waypoints.collectAsState()
            val user = users.firstOrNull { u -> u.id == it.userId }
            val messenger = rememberMessenger()
            val notificationsDeniedMessage = stringResource(R.string.notifications_denied)
            val ensureNotifications = rememberNotificationPermissionAction {
                messenger.show(notificationsDeniedMessage)
            }
            val actions = remember(ffViewModel, ensureNotifications) {
                object : PersonActions by ffViewModel {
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
            if (user != null) {
                NoShowAlertDialog(
                    user = user,
                    waypoints = waypoints,
                    actions = actions,
                    onDismiss = { backStack.pop() },
                )
            }
        }
        entry<Route.PermissionUpgradeDialog>(metadata = DialogPage()) {
            // "Allow precise location" must actually request it: popping alone
            // made the confirm button a dead promise. Requesting fine+coarse
            // together is what surfaces the Android 12+ Precise toggle.
            val requestPrecise = com.vayunmathur.library.ui.rememberMultiplePermissionRequest(
                arrayOf(
                    android.Manifest.permission.ACCESS_FINE_LOCATION,
                    android.Manifest.permission.ACCESS_COARSE_LOCATION,
                )
            ) { ffViewModel.refreshPermissions() }
            ConfirmDialog(
                title = stringResource(R.string.permission_upgrade_dialog_title),
                message = stringResource(R.string.permission_upgrade_dialog_message),
                confirmLabel = stringResource(R.string.permission_upgrade_dialog_confirm),
                dismissLabel = stringResource(R.string.permission_upgrade_dialog_dismiss),
                onConfirm = { backStack.pop(); requestPrecise() },
                onDismiss = { backStack.pop() },
            )
        }
    }
}
