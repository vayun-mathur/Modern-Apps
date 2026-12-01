package com.vayunmathur.calendar.wear.ui

import androidx.compose.runtime.Composable
import com.vayunmathur.calendar.wear.data.WearCalendarStore
import com.vayunmathur.library.wearlink.WearShellActivity

/**
 * Watch calendar entry: agenda list and event detail, rendered only from the
 * locally stored snapshot so it works standalone (phone absent, cold start).
 */
class WearMainActivity : WearShellActivity<WearRoute, WearCalendarStore>(WearRoute.Agenda) {

    override fun createStore() = WearCalendarStore.get(this).also {
        com.vayunmathur.calendar.wear.sync.WearLinkBridge.get(this)
        it.publishWatchState()
    }

    @Composable
    override fun Screen(route: WearRoute, navigate: (WearRoute) -> Unit) {
        when (val current = route) {
            WearRoute.Agenda -> WearAgendaScreen(
                store = store,
                onOpenEvent = { event ->
                    navigate(WearRoute.Event(event.eventId, event.startMillis))
                },
            )
            is WearRoute.Event -> WearEventScreen(
                store = store,
                eventId = current.eventId,
                startMillis = current.startMillis,
                onBack = { navigate(WearRoute.Agenda) },
            )
        }
    }
}
