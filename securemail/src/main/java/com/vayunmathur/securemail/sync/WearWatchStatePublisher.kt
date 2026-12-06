package com.vayunmathur.securemail.sync

import android.content.Context
import com.vayunmathur.library.wearlink.securemail.WearSecureMailProtocol
import com.vayunmathur.library.wearlink.securemail.WearSecureMailWatchState
import com.vayunmathur.securemail.data.WearSecureMailStore
import kotlinx.serialization.encodeToString

/** Watch -> phone received-state publisher. */
object WearWatchStatePublisher {
    suspend fun publish(context: Context) {
        val store = WearSecureMailStore.get(context)
        val state =
            WearSecureMailWatchState(
                store.appliedGeneratedAtMillis,
                store.messages.value.size,
                store.pendingOps.value.size,
            )
        WearLinkBridge
            .get(
                context,
            ).putData(
                WearSecureMailProtocol.WATCH_STATE_PATH,
                WearSecureMailProtocol.json.encodeToString(state).encodeToByteArray(),
            )
    }

    suspend fun requestSnapshot(context: Context) {
        WearLinkBridge.requestSync(context)
    }
}
