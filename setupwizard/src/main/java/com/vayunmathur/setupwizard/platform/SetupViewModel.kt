package com.vayunmathur.setupwizard.platform

import android.app.Activity
import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vayunmathur.setupwizard.Route
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

/** How long the unlocked-bootloader step makes the user wait before it can be dismissed. */
const val OEM_UNLOCK_ACK_SECONDS = 10

/**
 * Whether the SIM's own locale is applied on entry to the welcome step. Constant rather than a
 * setting, matching the upstream wizard - a phone with a Japanese SIM should come up in
 * Japanese without anyone choosing it.
 */
private const val APPLY_SIM_LANGUAGE_ON_ENTRY = true

/** Interval between acknowledgement-countdown ticks. */
private const val ACK_TICK_MS = 1_000L

/** Everything the wizard's screens render from. */
data class SetupUiState(
    /** The device owner, as opposed to a secondary user setting up a profile. */
    val isPrimaryUser: Boolean = true,
    /** The current system language, in its own language. */
    val language: String = "",
    /** The bootloader will boot an image someone else signed. */
    val bootloaderUnlocked: Boolean = false,
    /** The "OEM unlocking" toggle is on, so the bootloader could be unlocked in future. */
    val oemUnlockingEnabled: Boolean = false,
    val locationEnabled: Boolean = false,
    val wifiScanningEnabled: Boolean = false,
    val deviceSecure: Boolean = false,
    /** Seconds left before the bootloader step's "continue" button can be used. */
    val bootloaderAckSeconds: Int = OEM_UNLOCK_ACK_SECONDS,
    /** Whether the final step's OEM-unlocking checkbox starts ticked. */
    val disableOemUnlockingChecked: Boolean = true,
) {
    /**
     * Whether the final step offers to turn OEM unlocking off: only worth asking when the
     * bootloader is locked (so there is something to protect) and only the device owner can
     * answer.
     *
     * Upstream wrote this as `oemUnlocked.value?.not() ?: false && isPrimaryUser`, which Kotlin
     * parses as `?: (false && isPrimaryUser)` because elvis binds looser than `&&`. The
     * user check was therefore dead and the checkbox appeared for secondary users, who cannot
     * change OEM unlock state at all. Fixed rather than reproduced: it is a security control,
     * and one that does nothing when a secondary user ticks it.
     *
     * It is also computed here rather than fixed at class-init as it was upstream, so it
     * tracks [bootloaderUnlocked] instead of whatever that happened to be when the process
     * started.
     */
    val disableOemUnlockingVisible: Boolean
        get() = !bootloaderUnlocked && isPrimaryUser
}

/**
 * Holds the wizard's state for the life of the process.
 *
 * The upstream app spread this across eight process-global `object … : ViewModel()` singletons,
 * each with an `init {}` that touched its actions object purely to force class initialisation.
 * There is one flow and one Activity, so there is one ViewModel: the ordering that the
 * `<clinit>` chain was arranging by hand is just constructor order here.
 */
class SetupViewModel(app: Application) : AndroidViewModel(app) {

    val system = SystemSetup(app)

    var state by mutableStateOf(SetupUiState())
        private set

    private var simLocaleApplied = false
    private var ackTimerStarted = false

    init {
        state = state.copy(
            isPrimaryUser = system.isPrimaryUser,
            disableOemUnlockingChecked = !system.isOsDebuggable,
        )
        refreshLanguage()
        refreshOemUnlockState()
        refreshLocation()
        refreshSecurity()
    }

    // ---- welcome --------------------------------------------------------------------------

    /**
     * Called when the wizard itself is shown, at whichever step the flow starts (or resumes)
     * on. Hides the status bar for the rest of setup.
     *
     * This belongs to the wizard rather than to the welcome step: the persisted back stack
     * can resume at a later step after process death or a reboot (the bootloader step itself
     * asks for a reboot), the welcome step is then never composed, and the framework's
     * setup-disable flags do not survive a reboot - so a lockdown applied only from the
     * welcome step would leave the resumed wizard escapable through the shade.
     */
    fun onEnterWizard() {
        system.setStatusBarHiddenForSetup(true)
    }

    /**
     * Called when the welcome step is shown. Takes the SIM's language if there is one, which
     * is the closest thing to a guess at what the user reads.
     */
    fun onEnterWelcome() {
        onEnterWizard()
        if (!APPLY_SIM_LANGUAGE_ON_ENTRY || simLocaleApplied) return
        val simLocale = system.simLocale() ?: return
        simLocaleApplied = true
        setLanguage(simLocale)
    }

    fun availableLanguages(): List<Locale> = system.availableLocales()

    fun setLanguage(locale: Locale) {
        system.setSystemLocale(locale)
        refreshLanguage()
    }

    private fun refreshLanguage() {
        val locale = system.currentLocale()
        state = state.copy(language = locale.getDisplayName(locale))
    }

    /**
     * Where the welcome step's "next" goes. An unlocked bootloader diverts to the warning; a
     * debuggable OS build skips the diversion, since the whole point of one is to run unsigned
     * images. A secondary user is never asked - the device was provisioned before they existed.
     */
    fun welcomeLeadsToBootloaderWarning(): Boolean {
        if (system.isOsDebuggable &&
            DebugFlags.getBool(getApplication(), "enableUnlockedBootloaderHandling") != true
        ) {
            return false
        }
        if (!state.isPrimaryUser) return false
        return state.bootloaderUnlocked
    }

    // ---- bootloader -----------------------------------------------------------------------

    /**
     * Counts the acknowledgement timer down once per screen. Guarded because the upstream
     * version restarted the countdown on every rebind, so a rotation reset it.
     */
    fun startBootloaderAckTimer() {
        if (ackTimerStarted) return
        ackTimerStarted = true
        viewModelScope.launch {
            while (state.bootloaderAckSeconds > 0) {
                delay(ACK_TICK_MS)
                state = state.copy(bootloaderAckSeconds = state.bootloaderAckSeconds - 1)
            }
        }
    }

    fun rebootToBootloader() = system.rebootToBootloader()

    private fun refreshOemUnlockState() {
        state = state.copy(
            bootloaderUnlocked = system.isDeviceOemUnlocked(),
            oemUnlockingEnabled = system.isOemUnlockAllowedByUser(),
        )
    }

    // ---- location -------------------------------------------------------------------------

    fun setLocationEnabled(enabled: Boolean) {
        system.setLocationEnabled(enabled)
        refreshLocation()
    }

    fun setWifiScanningEnabled(enabled: Boolean) {
        system.setWifiScanningAlwaysAvailable(enabled)
        refreshLocation()
    }

    private fun refreshLocation() {
        state = state.copy(
            locationEnabled = system.isLocationEnabled(),
            wifiScanningEnabled = system.isWifiScanningAlwaysAvailable(),
        )
    }

    // ---- security -------------------------------------------------------------------------

    fun refreshSecurity() {
        state = state.copy(deviceSecure = system.isDeviceSecure())
    }

    // ---- progress ---------------------------------------------------------------------------

    /**
     * The back stack to resume from after process death, validated against this user's
     * flow by [SetupFlow.decodeStack]. The ViewModel and the navigation back stack are
     * both process-lifetime only, so without this a kill mid-setup restarted the wizard
     * at Welcome and re-showed steps the user had already completed; the step state
     * itself (language, location, lock) is system state and is re-read in `init`, so the
     * stack is the only progress that needs persisting.
     */
    fun restoredBackStack(): List<Route> =
        SetupFlow.decodeStack(state.isPrimaryUser, system.loadSetupProgress())

    fun persistBackStack(stack: List<Route>) {
        if (stack.isEmpty()) return
        system.saveSetupProgress(SetupFlow.encodeStack(stack))
    }

    // ---- finish ---------------------------------------------------------------------------

    /**
     * Ends setup: turns on network time, optionally turns OEM unlocking off, records that the
     * device and this user are provisioned, clears the wizard out of recents and disables its
     * package so it stops winning HOME resolution.
     */
    fun finishSetup(activity: Activity, disableOemUnlocking: Boolean) {
        // There is no date-and-time step any more, so this is what makes the clock correct
        // itself as soon as there is a network. Done here rather than at the Wi-Fi step so it
        // still happens on a device that finished setup offline.
        system.enableAutomaticTime()
        system.seedDisplayMirroring()
        if (disableOemUnlocking) system.setOemUnlockAllowedByUser(false)
        system.markSetupComplete(activity)
        // After the completion write, not before: a kill between the two must resume
        // through MainActivity's setup-complete path (which re-runs this), not restart
        // a finished setup at Welcome.
        system.clearSetupProgress()
        // Restore the status bar and disable the wizard before finishing tasks so an
        // early process teardown cannot drop the user onto the launcher with the shade
        // permanently locked down.
        system.setStatusBarHiddenForSetup(false)
        system.disableSelf()
        system.finishAllTasks(activity)
        activity.finish()
    }
}
