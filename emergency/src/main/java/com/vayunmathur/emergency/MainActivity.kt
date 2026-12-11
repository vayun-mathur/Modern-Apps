package com.vayunmathur.emergency

import android.app.KeyguardManager
import android.content.Intent
import android.os.UserManager
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vayunmathur.emergency.intents.EmergencyIntents
import com.vayunmathur.emergency.platform.EmergencyViewModel
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.xr.ui.SpatialAppHost

/**
 * The single info host, reached from Settings and the lock screen.
 *
 * Every former activity entry point is an alias onto this host (see the manifest):
 * the emergency-assistance action lands on [Route.ViewInfo] and the edit actions on
 * [Route.EditInfo], and [routeFor] turns the arriving intent into the start destination
 * through [EmergencyIntents.resolveMainRoute]. When the device is locked (keyguard active
 * or direct-boot pre-unlock), the host strictly enforces read-only [Route.ViewInfo] so
 * edit actions can never open over the lock screen.
 *
 * The SOS countdown stays in SosActivity so its singleInstance, turnScreenOn, noHistory
 * and excludeFromRecents semantics never leak into this host.
 */
class MainActivity : MaActivity() {
    private val viewModel: EmergencyViewModel by viewModels()

    private var initialRoute: Route = Route.ViewInfo
    private var pendingRoute by mutableStateOf<Route?>(null)
    private var deviceLocked by mutableStateOf(false)

    override fun onCreateBeforeContent() {
        val locked = isDeviceLocked()
        deviceLocked = locked
        initialRoute = routeFor(intent, locked)
    }

    @Composable
    override fun Content() {
        // XR: spatial panel on headsets, direct render everywhere else.
        SpatialAppHost {
            Navigation(
                viewModel = viewModel,
                initialRoute = initialRoute,
                externalRoute = pendingRoute,
                onExternalRouteConsumed = { pendingRoute = null },
                deviceLocked = deviceLocked,
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val locked = isDeviceLocked()
        deviceLocked = locked
        pendingRoute = routeFor(intent, locked)
    }

    override fun onStart() {
        super.onStart()
        syncLockState()
    }

    override fun onResume() {
        super.onResume()
        syncLockState()
        viewModel.refresh()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) syncLockState()
    }

    private fun syncLockState() {
        val locked = isDeviceLocked()
        deviceLocked = locked
        if (locked) {
            pendingRoute = Route.ViewInfo
        }
    }

    private fun isDeviceLocked(): Boolean {
        val keyguardLocked =
            try {
                getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
            } catch (e: SecurityException) {
                Log.status(TAG, "unable to query keyguard lock state; treating as locked", e)
                true
            } catch (e: IllegalStateException) {
                Log.status(TAG, "unable to query keyguard lock state; treating as locked", e)
                true
            }
        val userLocked =
            try {
                getSystemService(UserManager::class.java)?.isUserUnlocked == false
            } catch (e: SecurityException) {
                Log.status(TAG, "unable to query user unlock state; treating as locked", e)
                true
            } catch (e: IllegalStateException) {
                Log.status(TAG, "unable to query user unlock state; treating as locked", e)
                true
            }
        return keyguardLocked || userLocked
    }

    /** System intent actions that open emergency or medical info editing. */
    companion object {
        private const val TAG = "EmergencyMainActivity"
        const val ACTION_EDIT_EMERGENCY_INFO = EmergencyIntents.ACTION_EDIT_EMERGENCY_INFO
        const val ACTION_EDIT_MEDICAL_INFO = EmergencyIntents.ACTION_EDIT_MEDICAL_INFO
        const val ACTION_EMERGENCY_ASSISTANCE = EmergencyIntents.ACTION_EMERGENCY_ASSISTANCE

        /** The route an entry intent names; strictly [Route.ViewInfo] while locked. */
        fun routeFor(
            intent: Intent?,
            isDeviceLocked: Boolean = false,
        ): Route = EmergencyIntents.resolveMainRoute(intent, isDeviceLocked)
    }
}
