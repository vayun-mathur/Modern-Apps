package com.vayunmathur.findfamily.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.findfamily.Route
import com.vayunmathur.findfamily.data.TemporaryLink
import com.vayunmathur.findfamily.data.Waypoint
import com.vayunmathur.findfamily.network.Networking
import com.vayunmathur.findfamily.platform.FamilyListActions
import com.vayunmathur.findfamily.platform.FindFamilyViewModel
import com.vayunmathur.findfamily.platform.MainPageActions
import com.vayunmathur.findfamily.platform.Platform
import com.vayunmathur.findfamily.platform.RingController
import com.vayunmathur.findfamily.sync.WearFindFamilySync
import com.vayunmathur.findfamily.ui.dialogs.encodeBase26
import com.vayunmathur.library.util.NavBackStack
import kotlinx.coroutines.launch

@Composable
internal fun rememberMainPageActions(
    ffViewModel: FindFamilyViewModel,
    backStack: NavBackStack<Route>,
    platform: Platform,
    onShowGpsWarning: (Boolean) -> Unit,
): Pair<FamilyListActions, MainPageActions> {
    // The sheets/layout are stateless so the store-listing previews can render them (the
    // map behind them cannot be rendered off-device). The ViewModel supplies the actions
    // it already implements; the ones needing the nav stack or the clipboard go here.
    // Selection actions push the sheet destinations: the back stack is the
    // single place selection lives.
    val ringContext = LocalContext.current
    val ringScope = rememberCoroutineScope()
    val familyActions = remember(ffViewModel, backStack, platform) {
        object : FamilyListActions by ffViewModel {
            override fun selectUser(userId: Long) {
                ffViewModel.mapState.clearHistoricalPosition()
                backStack.pushOrReplace(Route.PersonSheet(userId)) {
                    it is Route.Loading || it is Route.PersonSheet || it is Route.WaypointSheet
                }
            }

            override fun beginEditWaypoint(waypoint: Waypoint) {
                ffViewModel.beginEditWaypoint(waypoint)
                backStack.pushOrReplace(Route.WaypointSheet(waypoint.id)) {
                    it is Route.Loading || it is Route.PersonSheet || it is Route.WaypointSheet
                }
            }

            override fun acceptRequest(userId: Long) {
                backStack.add(Route.AddPersonDialog(userId))
            }

            override fun ringWatch() {
                ringScope.launch { WearFindFamilySync.get(ringContext).ringWatch() }
            }

            override fun stopRinging() {
                RingController.stop(ringContext)
            }

            override fun findWatch() {
                backStack.add(com.vayunmathur.findfamily.Route.DeviceFindWatch)
            }

            override fun copyLink(link: TemporaryLink) {
                // The fragment carries the link's secret and never hits the server. New links
                // send just the 32-byte ML-KEM seed (`#s=`) with a Base26 id, which fits in an
                // SMS; links minted before that still carry their full private bundle.
                val seed = link.pqcSeed
                platform.copy(
                    if (seed != null) "${Networking.SHARE_BASE}/${link.id.encodeBase26()}#s=$seed"
                    else "${Networking.SHARE_BASE}/${link.id}#pqc_key=${link.pqcKey}"
                )
            }
        }
    }

    val mainActions = object : MainPageActions {
        override fun onGpsWarningClick() { onShowGpsWarning(true) }
        override fun onNavigateBack() { backStack.pop() }
        override fun findNearby() {
            val userId = (backStack.backStack.lastOrNull() as? Route.PersonSheet)?.userId ?: return
            backStack.add(Route.UwbRangingPage(userId))
        }
        override fun showHistory() {
            val userId = (backStack.backStack.lastOrNull() as? Route.PersonSheet)?.userId ?: return
            backStack.add(Route.PersonHistory(userId))
        }
        override fun addPerson() { backStack.add(Route.AddPersonDialog()) }
        override fun beginCreateWaypoint() {
            ffViewModel.mapState.beginCreateWaypoint()
            backStack.pushOrReplace(Route.WaypointSheet(0L)) {
                it is Route.Loading || it is Route.PersonSheet || it is Route.WaypointSheet
            }
        }
        override fun addLink() { backStack.add(Route.AddLinkDialog) }
        override fun addTracker() { backStack.add(Route.AddTrackerDialog) }
    }
    return Pair(familyActions, mainActions)
}
