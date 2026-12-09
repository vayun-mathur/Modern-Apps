package com.vayunmathur.securemail.ui

import androidx.compose.runtime.Composable
import com.vayunmathur.library.wearlink.WearShellActivity
import com.vayunmathur.securemail.data.WearSecureMailStore
import com.vayunmathur.securemail.sync.WearLinkBridge

/** Watch SecureMail entry: metadata inbox from the locally synced snapshot. No key unlock here. */
class WearMainActivity : WearShellActivity<WearRoute, WearSecureMailStore>(WearRoute.Inbox) {
    override fun createStore(): WearSecureMailStore {
        val created = WearSecureMailStore.get(this)
        WearLinkBridge.get(this)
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
