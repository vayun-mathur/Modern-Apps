package com.vayunmathur.findfamily.ui

import androidx.compose.runtime.Composable
import com.vayunmathur.findfamily.data.WearFindFamilyStore
import com.vayunmathur.findfamily.platform.UwbSessionManager
import com.vayunmathur.findfamily.sync.WatchLocationPublisher
import com.vayunmathur.findfamily.sync.WatchLocationWorker
import com.vayunmathur.findfamily.sync.WearLinkBridge
import com.vayunmathur.library.wearlink.WearPermissionRequirement
import com.vayunmathur.library.wearlink.WearShellActivity

/**
 * Watch FindFamily entry: people home, per-person detail and the
 * all-people relative map, rendered only from the locally stored
 * snapshot so it works standalone (phone absent, cold start).
 */
class WearMainActivity : WearShellActivity<WearRoute, WearFindFamilyStore>(WearRoute.People) {

    override fun requiredPermissions(): List<WearPermissionRequirement> =
        findFamilyWatchPermissions(uwbAvailable = UwbSessionManager.isAvailable(this))

    override fun onPermissionsGranted() {
        WatchLocationPublisher.publishNow(this, force = true)
        WatchLocationWorker.enqueue(this)
    }

    override fun onResume() {
        super.onResume()
        WatchLocationPublisher.publishNow(this, force = false)
        WearLinkBridge.requestSyncAsync(this)
    }

    override fun createStore() = WearFindFamilyStore.get(this).also {
        WearLinkBridge.get(this)
        WearLinkBridge.publishWatchState(this)
        // Watch companion location: publish on open (cadence-gated) and periodically via WorkManager.
        WatchLocationPublisher.publishNow(this, force = true)
        WatchLocationWorker.enqueue(this)
    }

    @Composable
    override fun Screen(route: WearRoute, navigate: (WearRoute) -> Unit) {
        when (val current = route) {
            WearRoute.People -> WearPeopleScreen(
                store = store,
                onOpenPerson = { navigate(WearRoute.Person(it)) },
                onOpenMap = { navigate(WearRoute.AllMap) },
            )
            is WearRoute.Person -> WearPersonScreen(
                store = store,
                personId = current.personId,
            )
            WearRoute.AllMap -> WearAllMapScreen(
                store = store,
                onOpenPerson = { navigate(WearRoute.Person(it)) },
            )
        }
    }
}

/**
 * Ordered watch permissions for FindFamily: foreground location first (required
 * before Android allows background location), then background location for
 * periodic [WatchLocationWorker] updates, nearby UWB ranging when supported by
 * hardware/SDK, and notifications (API 33+) for ringing Stop alerts.
 */
internal fun findFamilyWatchPermissions(uwbAvailable: Boolean): List<WearPermissionRequirement> =
    buildList {
        add(WearPermissionRequirement.foregroundLocation())
        add(WearPermissionRequirement.backgroundLocation())
        if (uwbAvailable) {
            add(WearPermissionRequirement.ranging())
        }
        add(WearPermissionRequirement.notifications())
    }
