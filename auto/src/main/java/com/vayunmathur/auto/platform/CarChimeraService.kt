package com.vayunmathur.auto.platform

import android.app.Service
import android.content.Intent
import android.os.IBinder
import com.vayunmathur.auto.intents.AutoEntryIntents
import com.vayunmathur.auto.service.ProjectionService
import com.vayunmathur.library.log.Log

/**
 * Chimera entry point (`car.service.START`): funnels validated start requests
 * into [ProjectionService] and stops itself. Guarded in the manifest by
 * `START_PROJECTION_CHAIN`.
 */
class CarChimeraService : Service() {
    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        if (AutoEntryIntents.isValidChimeraStart(intent)) {
            Log.status(TAG, "chimera START; funneling into the projection service")
            ProjectionService.start(this)
        } else {
            Log.debug(TAG, "chimera start without START action; ignoring")
        }
        stopSelf(startId)
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? {
        // Explicit no-op-with-comment: GMS-compat clients bind for START,
        // not for a GAL interface -- there is no binder to hand out, and a
        // head-unit bind expecting one must be safely rejected, never crash.
        Log.status(TAG, "chimera bind rejected (START-action service, no binder)")
        return null
    }

    /** Start actions and constants for [CarChimeraService]. */
    companion object {
        /** GMS-compat start action, mirroring `car.service.START`. */
        const val ACTION_START = "car.service.START"

        private const val TAG = "MaAuto.Chimera"
    }
}
