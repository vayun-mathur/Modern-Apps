package com.vayunmathur.wallet.ui

import androidx.compose.runtime.Composable
import com.vayunmathur.library.wearlink.WearShellActivity
import com.vayunmathur.wallet.data.WearWalletStore
import com.vayunmathur.wallet.sync.WearLinkBridge

/**
 * Watch wallet entry: pass list and pass detail with barcode, rendered
 * only from the locally stored snapshot so it works standalone
 * (phone absent, cold start).
 */
class WearMainActivity : WearShellActivity<WearRoute, WearWalletStore>(WearRoute.PassList) {
    override fun createStore(): WearWalletStore = WearWalletStore.get(this).also { WearLinkBridge.get(this) }

    @Composable
    override fun Screen(
        route: WearRoute,
        navigate: (WearRoute) -> Unit,
    ) {
        when (val current = route) {
            WearRoute.PassList ->
                WearPassListScreen(
                    store = store,
                    onOpenPass = { navigate(WearRoute.PassDetail(it)) },
                )
            is WearRoute.PassDetail ->
                WearPassDetailScreen(
                    store = store,
                    passId = current.passId,
                )
        }
    }
}
