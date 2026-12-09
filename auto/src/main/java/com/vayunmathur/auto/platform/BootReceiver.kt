package com.vayunmathur.auto.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.auto.service.ProjectionService
import com.vayunmathur.library.log.Log

/**
 * Re-starts projection after a reboot (or an app update replacing the
 * package) so the phone listens again without being opened.
 *
 * The session is bound to the cable or the wireless link, not to an
 * activity, so boot/update persistence means the listener -- not a UI --
 * comes back. Refreshes the role read while at it: an OTA could have
 * changed the holder without the app running.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        // BOOT_COMPLETED restarts the listener; MY_PACKAGE_REPLACED does the
        // same after an update (the process died with the old APK and nothing
        // re-arms it otherwise). Both republish the role: either event could
        // have changed the holder.
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }
        TransportState.publishRole(MaosRoleStatus.isProjectionRoleHeld(context))
        // Android 14+ restricts starting connectedDevice FGS from BOOT_COMPLETED
        // without an active CDM association or exemption: fail closed rather than
        // crashing the process on every reboot.
        runCatching { ProjectionService.start(context) }
            .onFailure { Log.status(TAG, "could not start ProjectionService on ${intent.action}", it) }
    }

    private companion object {
        const val TAG = "MaAuto.Boot"
    }
}
