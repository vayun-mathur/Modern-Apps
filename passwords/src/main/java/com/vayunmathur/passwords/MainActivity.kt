package com.vayunmathur.passwords

import android.view.WindowManager
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.lifecycle.lifecycleScope
import com.vayunmathur.library.biometric.unlockDatabaseWithBiometrics
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import com.vayunmathur.library.ui.MaFragmentActivity
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.OfflineAware
import com.vayunmathur.library.xr.ui.SpatialAppHost
import com.vayunmathur.passwords.data.PasswordRepository
import com.vayunmathur.passwords.data.VaultSession
import com.vayunmathur.passwords.platform.PasswordsViewModel
import com.vayunmathur.passwords.platform.PasswordsViewModelFactory
import com.vayunmathur.passwords.sync.KdbxSyncScheduler
import com.vayunmathur.passwords.sync.KdbxSyncSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Main Activity: a ma fragment activity implementation for main activity. */
class MainActivity : MaFragmentActivity() {
    private val passwordsViewModel: PasswordsViewModel by viewModels {
        PasswordsViewModelFactory(application, PasswordRepository.get(application))
    }

    private var contentShown: Boolean = false

    // Composition waits for the biometric gate: the vault must be unlocked before anything renders.
    override val autoSetContent: Boolean = false
    override val hideOverlayWindows: Boolean = true
    override val hideRecentsScreenshot: Boolean = true

    override fun onCreateBeforeContent() {
        // Prevent Recents thumbnails and unauthorized screen capture of vault secrets.
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        // Reduced CA hardening: FIRST_PARTY covers api.maproj.org / data.maproj.org (ISRG+GTS)
        NetworkClient.init(this, TrustBundle.FIRST_PARTY)

        unlockDatabaseWithBiometrics(
            activity = this,
            onSuccess = { passphrase ->
                VaultSession.unlockFromPassphrase(passphrase)
                val repository = PasswordRepository.get(application)
                lifecycleScope.launch(Dispatchers.IO) {
                    runCatching { repository.migrateLegacyPlaintextIfNeeded() }
                        .onFailure { Log.error(TAG, "Legacy vault migration failed", it) }
                    if (KdbxSyncSettings.enabled(this@MainActivity)) {
                        // Re-registering keeps the periodic work alive across app updates.
                        KdbxSyncScheduler.schedulePeriodic(this@MainActivity)
                        KdbxSyncScheduler.syncNow(this@MainActivity)
                    }
                }
                contentShown = true
                showContent()
            },
            onFailure = { message ->
                message?.let { AppMessages.show(it) }
                finish()
            },
        )
    }

    override fun onResume() {
        super.onResume()
        if (contentShown && !VaultSession.isUnlocked) {
            recreate()
        }
    }

    @Composable
    override fun Content() {
        // XR: spatial panel on headsets, direct render everywhere else.
        SpatialAppHost {
            OfflineAware {
                Navigation(passwordsViewModel)
            }
        }
    }

    /** Shared constants for MainActivity. */
    companion object {
        private const val TAG = "PasswordsMainActivity"
    }
}
