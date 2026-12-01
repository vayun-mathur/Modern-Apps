package com.vayunmathur.findfamily.wear.ui

import androidx.compose.runtime.Composable
import com.vayunmathur.findfamily.wear.data.WearFindFamilyStore
import com.vayunmathur.findfamily.wear.sync.WearLinkBridge
import com.vayunmathur.library.wearlink.WearShellActivity

/**
 * Watch FindFamily entry: people home, per-person detail and the
 * all-people relative map, rendered only from the locally stored
 * snapshot so it works standalone (phone absent, cold start).
 */
class WearMainActivity : WearShellActivity<WearRoute, WearFindFamilyStore>(WearRoute.People) {

    override fun createStore() = WearFindFamilyStore.get(this).also {
        WearLinkBridge.get(this)
        WearLinkBridge.publishWatchState(this)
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
                onBack = { navigate(WearRoute.People) },
            )
            WearRoute.AllMap -> WearAllMapScreen(
                store = store,
                onOpenPerson = { navigate(WearRoute.Person(it)) },
                onBack = { navigate(WearRoute.People) },
            )
        }
    }
}
