package com.vayunmathur.clock

import android.content.Intent
import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.clock.data.ClockPrefs
import com.vayunmathur.clock.data.ClockRepository
import com.vayunmathur.clock.platform.ClockViewModel
import com.vayunmathur.clock.platform.ClockViewModelFactory
import com.vayunmathur.clock.platform.FormFactor
import com.vayunmathur.clock.platform.createNotificationChannels
import com.vayunmathur.clock.ui.FullscreenRevokedBanner
import com.vayunmathur.clock.ui.WearMainActivity
import com.vayunmathur.library.ui.AppPermissionsGate
import com.vayunmathur.library.ui.AppPermissionsSpec
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.ui.PermissionRequirement
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.library.xr.ui.SpatialAppHost

/**
 * Sole launcher entry of the single merged Clock APK. On a watch (the
 * `android.hardware.type.watch` system feature, see [FormFactor]) it hands
 * off to [WearMainActivity] and finishes before any phone state (Room,
 * phone sync, permission gate) is touched; on a phone it owns the
 * [ClockViewModel], creates notification channels, and gates the UI on
 * notification and alarm permissions.
 */
class MainActivity : MaActivity() {
    /** True on a watch, where this activity only forwards to [WearMainActivity]. */
    private var routedToWear = false

    override fun onCreate(savedInstanceState: Bundle?) {
        routedToWear = FormFactor.isWatch(this)
        super.onCreate(savedInstanceState)
        if (routedToWear) {
            ExternalIntents.launch(this, Intent(this, WearMainActivity::class.java))
            finish()
        }
    }

    private val clockViewModel: ClockViewModel by viewModels {
        ClockViewModelFactory(application, ClockRepository.get(application))
    }
    private lateinit var ds: DataStoreUtils
    private var initialRoute: Route? = null

    override fun onCreateBeforeContent() {
        if (routedToWear) return
        createNotificationChannels(this)
        ds = ClockPrefs.get(this).dataStore
        initialRoute = clockViewModel.handleIncomingIntent(intent)
        // Wear OS companion sync over the Watch conduit client (no Play
        // services, no Bluetooth prompt here — prompting is the Watch
        // app's job). Delivery is app-lifecycle-bound: starting here
        // (re)publishes the alarm / world-clock snapshot whenever the
        // conduit reports the watch link connected.
        com.vayunmathur.clock.sync.WearClockSync
            .get(this)
            .start()
    }

    @Composable
    override fun Content() {
        // On a watch this activity is finishing towards WearMainActivity;
        // compose nothing (and touch no phone state) in the meantime.
        if (routedToWear) return
        AppPermissionsGate(
            spec =
                AppPermissionsSpec(
                    title = stringResource(R.string.grant_notifications_permission),
                    requirements =
                        listOf(
                            PermissionRequirement.notifications(),
                            PermissionRequirement.ExactAlarms,
                            PermissionRequirement.FullScreenIntent,
                        ),
                ),
        ) {
            // XR: spatial panel on headsets, direct render everywhere else.
            SpatialAppHost {
                Column {
                    FullscreenRevokedBanner(modifier = Modifier.fillMaxWidth())
                    Navigation(ds, clockViewModel, initialRoute)
                }
            }
        }
    }
}
