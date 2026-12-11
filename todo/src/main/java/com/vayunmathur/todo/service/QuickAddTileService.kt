package com.vayunmathur.todo.service

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.vayunmathur.library.log.Log
import com.vayunmathur.todo.MainActivity
import com.vayunmathur.todo.platform.IntentRouter

/** Quick Settings tile that opens quick add. */
class QuickAddTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            updateTile()
        }
    }

    // The PendingIntent overload only exists from API 34; older releases need the Intent one.
    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        val intent = Intent(this, MainActivity::class.java)
            .setAction(IntentRouter.ACTION_QUICK_ADD)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, flags))
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        } catch (e: ActivityNotFoundException) {
            Log.error(TAG, "QuickAddTileService launch failed", e)
        } catch (e: SecurityException) {
            Log.error(TAG, "QuickAddTileService launch denied", e)
        }
    }

    private companion object {
        const val TAG = "QuickAddTileService"
    }
}
