package com.vayunmathur.openassistant

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.vayunmathur.library.downloadservice.InitialModelDownloadChecker
import com.vayunmathur.library.downloadservice.ModelUrls
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.IntentLauncher
import com.vayunmathur.library.xr.ui.SpatialAppHost
import com.vayunmathur.openassistant.data.OpenAssistantPrefs
import com.vayunmathur.openassistant.data.OpenAssistantRepository
import com.vayunmathur.openassistant.intents.AssistantEntryContract
import com.vayunmathur.openassistant.platform.AssistantViewModel
import com.vayunmathur.openassistant.platform.FormFactor
import com.vayunmathur.openassistant.service.WakeWordController
import com.vayunmathur.openassistant.sync.WearAssistantSync
import com.vayunmathur.openassistant.ui.WearMainActivity

/**
 * Sole launcher entry of the single merged OpenAssistant APK, hosting the
 * chat on a phone. On a watch (the `android.hardware.type.watch` system
 * feature, see [FormFactor]) it hands off to [WearMainActivity] and
 * finishes before any phone state (the [AssistantViewModel], the model
 * download gate, the phone wear sync) is touched; the watch experience
 * is voice-only and never loads the on-device model.
 */
class MainActivity : MaActivity() {
    override val hideOverlayWindows: Boolean = true

    /** Shared constants and helpers for MainActivity. */
    companion object {
        private const val TAG = "MainActivity"

        @Volatile
        private var _intentLauncher: IntentLauncher? = null

        /** Returns the active [IntentLauncher], or null when [MainActivity] is not open. */
        val intentLauncherOrNull: IntentLauncher?
            get() = _intentLauncher

        /** Nullable [IntentLauncher] kept for callers/tests mirroring the legacy static property. */
        var intentLauncher: IntentLauncher?
            get() = _intentLauncher
            set(value) {
                _intentLauncher = value
            }
    }

    /** True on a watch, where this activity only forwards to [WearMainActivity]. */
    private var routedToWear = false

    /** Launcher registered by this activity instance, cleared in [onDestroy] if still current. */
    private var ownIntentLauncher: IntentLauncher? = null

    /** Set when launched by a wake-word detection; consumed once by [Content]. */
    private var wakeListenRequested by mutableStateOf(false)

    private val assistantViewModel: AssistantViewModel by viewModels {
        viewModelFactory {
            initializer {
                AssistantViewModel(application, OpenAssistantRepository.get(application))
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        routedToWear = FormFactor.isWatch(this)
        super.onCreate(savedInstanceState)
        if (routedToWear) {
            try {
                startActivity(Intent(this, WearMainActivity::class.java))
            } catch (expected: ActivityNotFoundException) {
                Log.error(TAG, "Watch activity unavailable", expected)
                AppMessages.show(getString(R.string.error_open_app_failed))
            }
            finish()
        }
    }

    override fun onCreateBeforeContent() {
        if (routedToWear) return
        NetworkClient.init(this, TrustBundle.FIRST_PARTY)
        val launcher = IntentLauncher(this)
        ownIntentLauncher = launcher
        intentLauncher = launcher
        readAssistScreenContext(intent)
        readWakeListen(intent)
        // Wear OS companion (voice queries answered by this phone's
        // engine over the Watch conduit client): lifecycle-bound to this
        // process — nothing wakes a dead phone app for the watch. No
        // Bluetooth prompt here: the Watch app owns the conduit link
        // and its permission.
        deferAfterFirstFrame {
            WearAssistantSync.get(this).start()
        }
    }

    override fun onDestroy() {
        if (ownIntentLauncher != null && _intentLauncher === ownIntentLauncher) {
            _intentLauncher = null
        }
        ownIntentLauncher = null
        super.onDestroy()
    }

    @Composable
    override fun Content() {
        // On a watch this activity is finishing towards WearMainActivity;
        // compose nothing (and touch no phone state) in the meantime.
        if (routedToWear) return
        val ds = OpenAssistantPrefs.dataStore(this)
        // No OfflineAware banner here: download gating already surfaces
        // offline state via InitialModelDownloadChecker, and web tools
        // report their own clean error strings when the network is down.
        // Wake word: a DSP detection launches us already listening; start the
        // same capture the composer's mic button drives (without permission
        // the chat just opens and the button asks as usual).
        LaunchedEffect(wakeListenRequested) {
            if (wakeListenRequested) {
                wakeListenRequested = false
                if (ContextCompat.checkSelfPermission(
                        this@MainActivity,
                        Manifest.permission.RECORD_AUDIO,
                    ) == PackageManager.PERMISSION_GRANTED
                ) {
                    assistantViewModel.startRecording()
                }
            }
        }
        // XR: spatial panel on headsets, direct render everywhere else.
        SpatialAppHost {
            InitialModelDownloadChecker(ds, ModelUrls.INITIAL) {
                Navigation(assistantViewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (routedToWear) return
        setIntent(intent)
        readAssistScreenContext(intent)
        readWakeListen(intent)
    }

    /**
     * Picks up the flattened screen text captured by the Assist API session
     * ([com.vayunmathur.openassistant.service.OpenAssistantSession]) and hands it to
     * the ViewModel so it seeds the next inference turn as context.
     */
    private fun readAssistScreenContext(intent: Intent?) {
        if (routedToWear) return
        val screenText = AssistantEntryContract.parseAssistScreenContext(intent)
        if (!screenText.isNullOrBlank()) {
            assistantViewModel.setScreenContext(screenText)
        }
    }

    /** Picks up a wake-word launch ([WakeWordController.EXTRA_WAKE_LISTEN]). */
    private fun readWakeListen(intent: Intent?) {
        if (routedToWear) return
        if (intent?.getBooleanExtra(WakeWordController.EXTRA_WAKE_LISTEN, false) == true) {
            wakeListenRequested = true
        }
    }
}
