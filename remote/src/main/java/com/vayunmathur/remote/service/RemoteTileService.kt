package com.vayunmathur.remote.service

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.vayunmathur.remote.MainActivity
import com.vayunmathur.remote.R
import com.vayunmathur.remote.data.RemotePrefs
import com.vayunmathur.remote.intents.LaunchIntentContract
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Quick Settings tile that opens the last-used Google TV remote in one tap. */
class RemoteTileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartListening() {
        super.onStartListening()
        scope.launch {
            val snap = RemotePrefs(applicationContext).readStartupSnapshot()
            val last = snap.savedTvs.firstOrNull { it.id == snap.lastDeviceId } ?: snap.savedTvs.firstOrNull()
            val tile = qsTile ?: return@launch
            tile.label = getString(R.string.tile_remote_label)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.subtitle = last?.name
            }
            tile.state = if (last != null) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            tile.updateTile()
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        scope.launch {
            val snap = RemotePrefs(applicationContext).readStartupSnapshot()
            val lastId = snap.lastDeviceId ?: snap.savedTvs.firstOrNull()?.id
            val intent =
                Intent(applicationContext, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    if (lastId != null) putExtra(LaunchIntentContract.EXTRA_DEVICE_ID, lastId)
                }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pi =
                    PendingIntent.getActivity(
                        applicationContext,
                        0,
                        intent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    )
                startActivityAndCollapse(pi)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
