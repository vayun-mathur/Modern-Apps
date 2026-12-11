package com.vayunmathur.parentalcontrols.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.parentalcontrols.R
import com.vayunmathur.parentalcontrols.intents.ParentalControlsIntentContract
import com.vayunmathur.parentalcontrols.platform.Enforcer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "ParentalControlsLock"

/**
 * Full-screen restriction notices, one per block reason.
 *
 * Reached from the "why is this blocked" entry point and from limit-spent notifications - not
 * auto-shown on window entry, which would interrupt whatever allowed app the child is using.
 * Bedtime, downtime and school-time locks explain and wait out the window; daily and per-app
 * limit locks additionally offer bonus time, granted on-device by the parent's PIN.
 *
 * None of these is exported: they are started explicitly by our own receivers and
 * notifications. The bonus path reuses [PinGateActivity] rather than taking a PIN here, so
 * the secret is entered in exactly one place.
 */
abstract class BaseLockActivity : ComponentActivity() {
    protected abstract val reason: Enforcer.BlockReason

    /** Null for device-wide (daily-limit) locks. */
    protected open val blockedPackage: String? = null

    private var appLabel by mutableStateOf<String?>(null)

    private val bonusGate =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == PinGateActivity.RESULT_VERIFIED) grantBonus()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pkg = blockedPackage
        if (pkg != null) {
            lifecycleScope.launch {
                appLabel = withContext(Dispatchers.IO) { packageLabel(pkg) }
            }
        }
        enableEdgeToEdge()
        // Lock screens show over the keyguard: the child meets the reason, not a home screen.
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        setContent {
            DynamicTheme {
                LockScreen(
                    reason = reason,
                    appLabel = appLabel,
                    actions =
                        LockActions(
                            onAskParent = { launchPinGate() },
                            onClose = { finish() },
                        ),
                )
            }
        }
    }

    private fun launchPinGate() {
        runCatching { bonusGate.launch(Intent(this, PinGateActivity::class.java)) }
            .onFailure {
                Log.error(TAG, "could not open PIN gate for bonus grant", it)
                AppMessages.show(getString(R.string.pin_gate_unavailable))
            }
    }

    private fun packageLabel(blockedPackage: String): String? =
        runCatching {
            val info = packageManager.getApplicationInfo(blockedPackage, 0)
            packageManager.getApplicationLabel(info).toString()
        }.getOrNull()

    @Suppress("TooGenericExceptionCaught")
    private fun grantBonus() {
        val pkg = blockedPackage
        lifecycleScope.launch {
            try {
                // Enforcer.onBonusGranted also clears the package's spent mark so the extended
                // budget immediately reopens the app.
                withContext(Dispatchers.IO) {
                    Enforcer(applicationContext).onBonusGranted(pkg, BONUS_MINUTES)
                }
                finish()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.error(TAG, "could not grant bonus time", e)
                AppMessages.show(getString(R.string.bonus_grant_failed))
            }
        }
    }

    /** Bonus amount, intent extras and factory for lock-screen activities. */
    companion object {
        /** Minutes each on-device bonus grant adds. Matches the smallest fixed limit choice. */
        const val BONUS_MINUTES = 15

        const val EXTRA_PACKAGE = ParentalControlsIntentContract.EXTRA_BLOCKED_PACKAGE

        fun intent(
            context: Context,
            activity: Class<out BaseLockActivity>,
            blockedPackage: String?,
        ): Intent = Intent(context, activity).putExtra(EXTRA_PACKAGE, blockedPackage)
    }
}

/** Shown for bedtime-blocked apps. The window ends on its own schedule; no bonus offered. */
class BedtimeLockActivity : BaseLockActivity() {
    override val reason = Enforcer.BlockReason.Bedtime
    override val blockedPackage: String?
        get() = ParentalControlsIntentContract.parseBlockedPackage(intent)
}

/** Shown for downtime-blocked apps. Allowed-list apps never land here. */
class DowntimeLockActivity : BaseLockActivity() {
    override val reason = Enforcer.BlockReason.Downtime
    override val blockedPackage: String?
        get() = ParentalControlsIntentContract.parseBlockedPackage(intent)
}

/** Shown for school-time-blocked apps. Allowed learning apps never land here. */
class SchoolTimeLockActivity : BaseLockActivity() {
    override val reason = Enforcer.BlockReason.SchoolTime
    override val blockedPackage: String?
        get() = ParentalControlsIntentContract.parseBlockedPackage(intent)
}

/** Shown when the device-wide daily budget is spent. Bonus extends today for everything. */
class DailyLimitLockActivity : BaseLockActivity() {
    override val reason = Enforcer.BlockReason.DailyLimit
    override val blockedPackage: String? = null
}

/** Shown when a single app's daily cap is spent. Bonus extends today for that app. */
class AppLimitLockActivity : BaseLockActivity() {
    override val reason = Enforcer.BlockReason.AppLimit
    override val blockedPackage: String?
        get() = ParentalControlsIntentContract.parseBlockedPackage(intent)
}
