package com.vayunmathur.findfamily.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.core.content.ContextCompat
import com.vayunmathur.findfamily.data.WearFindFamilyStore
import com.vayunmathur.findfamily.sync.WatchLocationPublisher
import com.vayunmathur.findfamily.sync.WatchLocationWorker
import com.vayunmathur.findfamily.sync.WearLinkBridge
import com.vayunmathur.library.wearlink.WearShellActivity

/**
 * Watch FindFamily entry: people home, per-person detail and the
 * all-people relative map, rendered only from the locally stored
 * snapshot so it works standalone (phone absent, cold start).
 */
class WearMainActivity : WearShellActivity<WearRoute, WearFindFamilyStore>(WearRoute.People) {

    private val backgroundLocationLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            WatchLocationPublisher.publishNow(this, force = true)
            WatchLocationWorker.enqueue(this)
        }
    }

    private val permissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        val locationGranted = results[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            results[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (locationGranted) {
            WatchLocationPublisher.publishNow(this, force = true)
            WatchLocationWorker.enqueue(this)
            if (needsWatchBackgroundLocation(this)) {
                backgroundLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            val missing = missingWatchPermissions(this)
            if (missing.isNotEmpty()) {
                permissionsLauncher.launch(missing.toTypedArray())
            } else if (needsWatchBackgroundLocation(this)) {
                backgroundLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        WatchLocationPublisher.publishNow(this, force = false)
        WearLinkBridge.requestSyncAsync(this)
    }

    override fun createStore() = WearFindFamilyStore.get(this).also {
        WearLinkBridge.get(this)
        WearLinkBridge.publishWatchState(this)
        // Watch companion location: publish on open (cadence-gated) and periodically via WorkManager.
        WatchLocationPublisher.publishNow(this, force = true)
        WatchLocationWorker.enqueue(this)
    }

    @Composable
    override fun Screen(route: WearRoute, navigate: (WearRoute) -> Unit) {
        when (val current = route) {
            WearRoute.People -> WearPeopleScreen(
                store = store,
                onOpenPerson = { navigate(WearRoute.Person(it)) },
                onOpenMap = { navigate(WearRoute.AllMap) },
            )
            is WearRoute.Person -> WearPersonScreen(
                store = store,
                personId = current.personId,
            )
            WearRoute.AllMap -> WearAllMapScreen(
                store = store,
                onOpenPerson = { navigate(WearRoute.Person(it)) },
            )
        }
    }
}

/** Permissions the watch companion needs for watch location reporting and ring Stop notifications. */
internal fun missingWatchPermissions(context: Context): List<String> = buildList {
    val hasFine = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.ACCESS_FINE_LOCATION,
    ) == PackageManager.PERMISSION_GRANTED
    val hasCoarse = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.ACCESS_COARSE_LOCATION,
    ) == PackageManager.PERMISSION_GRANTED
    if (!hasFine && !hasCoarse) {
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) != PackageManager.PERMISSION_GRANTED
    ) {
        add(Manifest.permission.POST_NOTIFICATIONS)
    }
}

/**
 * True when foreground location is already granted on the watch but background
 * location is not yet granted. Android 11+ ignores requests that bundle
 * `ACCESS_BACKGROUND_LOCATION` with foreground location, so this must be
 * requested in its own second step.
 */
internal fun needsWatchBackgroundLocation(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
    val hasForeground =
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_COARSE_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED
    if (!hasForeground) return false
    return ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.ACCESS_BACKGROUND_LOCATION,
    ) != PackageManager.PERMISSION_GRANTED
}
