package com.vayunmathur.findfamily

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import com.vayunmathur.findfamily.data.FindFamilyRepository
import com.vayunmathur.findfamily.domain.AddInvite
import com.vayunmathur.findfamily.domain.FirstRun
import com.vayunmathur.findfamily.intents.MainActivityIntentContract
import com.vayunmathur.findfamily.platform.FindFamilyViewModel
import com.vayunmathur.findfamily.platform.FindFamilyViewModelFactory
import com.vayunmathur.findfamily.platform.FormFactor
import com.vayunmathur.findfamily.platform.Platform
import com.vayunmathur.findfamily.sync.WearFindFamilySync
import com.vayunmathur.findfamily.ui.WearMainActivity
import com.vayunmathur.findfamily.ui.findFamilyPermissionsSpec
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import com.vayunmathur.library.ui.AppPermissionsGate
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.util.OfflineAware
import com.vayunmathur.library.xr.ui.SpatialAppHost

/**
 * Sole launcher entry of the single merged FindFamily APK. On a watch (the
 * `android.hardware.type.watch` system feature, see [FormFactor]) it hands
 * off to [WearMainActivity] and finishes before any phone state (Room,
 * phone wear sync, first-party network client, permission gate) is
 * touched; on a phone it initialises the first-party network client,
 * parses invite and no-show intents, and hosts the permission-gated
 * navigation graph.
 */
class MainActivity : MaActivity() {
    /** Intent-extra keys for launching [MainActivity]. */
    companion object {
        private const val TAG = "MainActivity"

        /** Extra key for launching directly into [Route.UwbRangingPage] via notification tap. */
        const val EXTRA_UWB_PEER_ID = "com.vayunmathur.findfamily.EXTRA_UWB_PEER_ID"
    }

    /** True on a watch, where this activity only forwards to [WearMainActivity]. */
    private var routedToWear = false

    override fun onCreate(savedInstanceState: Bundle?) {
        routedToWear = FormFactor.isWatch(this)
        super.onCreate(savedInstanceState)
        if (routedToWear) {
            try {
                startActivity(Intent(this, WearMainActivity::class.java))
            } catch (e: ActivityNotFoundException) {
                Log.error(TAG, "WearMainActivity not found", e)
            } catch (e: SecurityException) {
                Log.error(TAG, "WearMainActivity launch denied", e)
            }
            finish()
        }
    }

    private val ffViewModel: FindFamilyViewModel by viewModels {
        FindFamilyViewModelFactory(application, FindFamilyRepository.get(application))
    }

    /**
     * Pending `findfamily://add/<base26>` invite (already decoded), set on cold
     * start and via [onNewIntent] for warm starts. Read from Compose so a tap routes
     * to the prefilled Add Person dialog; cleared once consumed.
     */
    private val deepLinkAddInvite = mutableStateOf<AddInvite?>(null)

    /** Pending no-show notification target (watched person, expected place), set on
     * cold start and via [onNewIntent] for warm starts; cleared once routed. */
    private val noShowTarget = mutableStateOf<Pair<Long, Long?>?>(null)

    /** Pending UWB Find Nearby notification peer id, set on cold start and via [onNewIntent]; cleared once routed. */
    private val deepLinkUwbPeerId = mutableStateOf<Long?>(null)

    override fun onCreateBeforeContent() {
        if (routedToWear) return
        // No Bluetooth prompt here: the Watch app owns the conduit link
        // and its permission. Wear companion sync runs over
        // WearLinkClientNode and lives and dies with this process (the
        // conduit has no system wakeup); with the Watch app absent it
        // reports NotInstalled/Unavailable, and the sync republishes on
        // reconnect and on data changes.
        WearFindFamilySync.get(this).start()
        deepLinkAddInvite.value = MainActivityIntentContract.parseAddDeepLink(intent)
        noShowTarget.value = MainActivityIntentContract.parseNoShowTarget(intent)
        deepLinkUwbPeerId.value = MainActivityIntentContract.parseUwbPeerId(intent)
        // FIRST_PARTY: api.maproj.org + data.maproj.org (Cloudflare ISRG+GTS).
        NetworkClient.init(this, TrustBundle.FIRST_PARTY)
    }

    @Composable
    override fun Content() {
        // On a watch this activity is finishing towards WearMainActivity;
        // compose nothing (and touch no phone state) in the meantime.
        if (routedToWear) return
        val platform = Platform(this)
        val hasForeground by ffViewModel.hasForeground.collectAsState()
        val hasCoarse by ffViewModel.hasCoarse.collectAsState()
        val hasBackground by ffViewModel.hasBackground.collectAsState()
        val hasBluetooth by ffViewModel.hasBluetooth.collectAsState()
        val hasFamily by ffViewModel.hasFamilyMember.collectAsState()
        val firstRunCompleted by ffViewModel.firstRunCompleted.collectAsState()
        // Approximate-only needs the upgrade prompt even though the gate
        // itself only blocks on the missing set.
        val coarseOnly = hasCoarse && !hasForeground

        // Staged first-run (census M): a brand-new user (no family, flow not
        // finished, not already granted) is NOT dropped into the all-at-once
        // permission wall. They go straight into the app with the staged
        // sheet over it — pair family first with no permission, location
        // only when enabling sharing, notifications at the first alert.
        // Returning users (family present, or the flow finished) and the
        // already-granted fast path keep the original gate exactly: the
        // gate passes granted users in one frame and walls the rest as before.
        val allGateGranted = hasForeground && hasBackground && hasBluetooth
        val isFirstRun = FirstRun.isFirstRun(hasFamily, firstRunCompleted, allGateGranted)

        val gatedContent: @Composable (Boolean) -> Unit = { showFirstRun ->
            Navigation(
                platform,
                ffViewModel,
                ffViewModel.missingFeatures,
                deepLinkUwbPeerId = deepLinkUwbPeerId.value,
                onDeepLinkUwbConsumed = { deepLinkUwbPeerId.value = null },
                deepLinkAddInvite = deepLinkAddInvite.value,
                onDeepLinkAddConsumed = { deepLinkAddInvite.value = null },
                noShowTarget = noShowTarget.value,
                onNoShowTargetConsumed = { noShowTarget.value = null },
                showFirstRun = showFirstRun,
                onFirstRunFinished = { ffViewModel.completeFirstRun() },
                showPermissionUpgrade = coarseOnly,
            )
        }

        // XR: spatial panel on headsets, direct render everywhere else.
        // The whole phone root (OfflineAware + permission gate + the
        // Navigation host with its persistent map host) is wrapped once
        // here, so the map and overlay sheet render inside the panel on
        // XR and exactly as before on flat devices.
        SpatialAppHost {
            OfflineAware {
                if (isFirstRun) {
                    gatedContent(true)
                } else {
                    AppPermissionsGate(spec = findFamilyPermissionsSpec()) {
                        gatedContent(false)
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (!routedToWear) {
            WearFindFamilySync.get(this).requestWatchLocationAsync()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (routedToWear) return
        // singleTop: warm-start links arrive here. Keep getIntent() in sync and
        // surface the invite so Compose routes to the prefilled dialog.
        setIntent(intent)
        MainActivityIntentContract.parseAddDeepLink(intent)?.let { deepLinkAddInvite.value = it }
        MainActivityIntentContract.parseNoShowTarget(intent)?.let { noShowTarget.value = it }
        MainActivityIntentContract.parseUwbPeerId(intent)?.let { deepLinkUwbPeerId.value = it }
    }
}
