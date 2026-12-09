package com.vayunmathur.email.ui

import androidx.compose.runtime.Composable
import com.vayunmathur.email.data.WearEmailStore
import com.vayunmathur.email.sync.WearLinkBridge
import com.vayunmathur.library.wearlink.WearShellActivity

/** Watch Email entry: inbox + message from the locally synced snapshot (offline-safe). */
class WearMainActivity : WearShellActivity<WearRoute, WearEmailStore>(WearRoute.Inbox) {
    override fun createStore(): WearEmailStore {
        val created = WearEmailStore.get(this)
        WearLinkBridge.get(this)
        if (created.messages.value.isEmpty()) {
            WearLinkBridge.publishWatchState(this)
        }
        WearLinkBridge.requestSyncIfStale(this)
        return created
    }

    @Composable
    override fun Screen(
        route: WearRoute,
        navigate: (WearRoute) -> Unit,
    ) {
        when (val current = route) {
            WearRoute.Inbox -> WearInboxListScreen(store = store, onOpenMessage = { navigate(WearRoute.Message(it)) })
            is WearRoute.Message -> WearMessageScreen(store = store, messageId = current.messageId)
        }
    }
}
