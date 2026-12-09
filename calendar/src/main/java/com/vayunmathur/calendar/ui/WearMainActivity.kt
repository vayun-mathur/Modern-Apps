package com.vayunmathur.calendar.ui

import androidx.compose.runtime.Composable
import com.vayunmathur.calendar.data.WearCalendarStore
import com.vayunmathur.calendar.sync.WearLinkBridge
import com.vayunmathur.library.wearlink.WearShellActivity

/**
 * Watch calendar entry: agenda list and event detail hosted in [WearShellActivity]
 * (OLED black theme background, swipe-to-dismiss + system Back handling across
 * routes), rendered only from the locally stored snapshot so it works standalone
 * (phone absent, cold start).
 */
class WearMainActivity : WearShellActivity<WearRoute, WearCalendarStore>(WearRoute.Agenda) {
    override fun createStore(): WearCalendarStore {
        // No Bluetooth prompt here: the Watch app owns the conduit link
        // and its permission. With the Watch app absent the bridge stays
        // NotInstalled/Unavailable and the local store keeps working.
        val created = WearCalendarStore.get(applicationContext)
        WearLinkBridge.get(applicationContext)
        created.publishWatchState()
        return created
    }

    @Composable
    override fun Screen(
        route: WearRoute,
        navigate: (WearRoute) -> Unit,
    ) {
        when (route) {
            WearRoute.Agenda ->
                WearAgendaScreen(
                    store = store,
                    onOpenEvent = { event ->
                        navigate(WearRoute.Event(event.eventId, event.startMillis))
                    },
                )
            is WearRoute.Event ->
                WearEventScreen(
                    store = store,
                    eventId = route.eventId,
                    startMillis = route.startMillis,
                    onBack = { navigate(WearRoute.Agenda) },
                )
        }
    }
}
