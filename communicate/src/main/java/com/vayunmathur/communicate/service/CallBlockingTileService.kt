package com.vayunmathur.communicate.service

import android.content.ComponentName
import android.content.Context
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.StringRes
import com.vayunmathur.communicate.R
import com.vayunmathur.communicate.data.CommunicatePrefs
import com.vayunmathur.communicate.domain.CallBlockingMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Quick Settings tile for turning call blocking off and back on.
 *
 * When call blocking is active ([CallBlockingMode.BLOCK_HIDDEN] or
 * [CallBlockingMode.BLOCK_NON_CONTACTS]), the tile renders as [Tile.STATE_ACTIVE]
 * with the active mode as its subtitle; tapping saves that mode as `lastActiveMode`
 * and switches to [CallBlockingMode.OFF]. Tapping while [CallBlockingMode.OFF]
 * restores `lastActiveMode` (defaulting to [CallBlockingMode.BLOCK_NON_CONTACTS]).
 * Individually blocked numbers stay blocked regardless of the tile state.
 */
class CallBlockingTileService : TileService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onTileAdded() {
        super.onTileAdded()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        scope.launch {
            val nextMode = CommunicatePrefs.get(this@CallBlockingTileService).toggleCallBlockingMode()
            applyMode(nextMode)
        }
    }

    private fun refreshTile() {
        scope.launch {
            val mode = CommunicatePrefs.get(this@CallBlockingTileService).callBlockingModeAwait()
            applyMode(mode)
        }
    }

    private fun applyMode(mode: CallBlockingMode) {
        val tile = qsTile ?: return
        tile.state = if (mode.isActive) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.call_blocking_title)
        tile.subtitle = getString(labelRes(mode))
        tile.updateTile()
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }

    /** Helpers for refreshing and labelling the call-blocking Quick Settings tile. */
    companion object {
        /**
         * Ask the system to re-bind the tile so in-app mode changes update the Quick Settings
         * shade immediately without waiting for the shade to reopen.
         */
        fun requestRefresh(context: Context) {
            val app = context.applicationContext
            runCatching {
                TileService.requestListeningState(
                    app,
                    ComponentName(app, CallBlockingTileService::class.java),
                )
            }
        }

        /** Display label string resource for [mode], shared by Settings and the Quick Settings tile. */
        @StringRes
        fun labelRes(mode: CallBlockingMode): Int = when (mode) {
            CallBlockingMode.OFF -> R.string.call_blocking_off
            CallBlockingMode.BLOCK_HIDDEN -> R.string.block_hidden_numbers
            CallBlockingMode.BLOCK_NON_CONTACTS -> R.string.call_blocking_non_contacts
        }
    }
}
