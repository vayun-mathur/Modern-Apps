package com.vayunmathur.parentalcontrols.platform

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vayunmathur.library.log.Log
import com.vayunmathur.parentalcontrols.data.AppRule
import com.vayunmathur.parentalcontrols.data.BedtimeSchedule
import com.vayunmathur.parentalcontrols.data.DowntimeSchedule
import com.vayunmathur.parentalcontrols.data.LaunchableAppsCache
import com.vayunmathur.parentalcontrols.data.SchoolTimeSchedule
import com.vayunmathur.parentalcontrols.data.SupervisionRules
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "SupervisionViewModel"

/** One launchable app the parent can put a rule on. */
data class SupervisableApp(
    val packageName: String,
    val label: String,
    val rule: AppRule?,
) {
    val isSupervised: Boolean get() = rule != null
}

/** Everything the supervision screens draw. */
data class SupervisionUiState(
    val controlsEnabled: Boolean = true,
    val schedule: BedtimeSchedule = BedtimeSchedule(),
    val downtime: DowntimeSchedule = DowntimeSchedule(),
    val schoolTime: SchoolTimeSchedule = SchoolTimeSchedule(),
    val dailyLimitMinutes: Int? = null,
    val apps: List<SupervisableApp> = emptyList(),
    val loading: Boolean = true,
    /**
     * Whether the platform will actually enforce any of this (supervision role held and
     * supervision enabled). False on a build without the MAOS supervision plumbing — the
     * dashboard must say so instead of presenting controls that do nothing.
     */
    val enforcementAvailable: Boolean = false,
)

/** ViewModel combining supervision rules and installed apps into screen state. */
class SupervisionViewModel internal constructor(
    app: Application,
    private val launchableAppsLoader: (suspend () -> List<Pair<String, String>>)?,
) : AndroidViewModel(app) {
    constructor(app: Application) : this(app, null)

    private val rules = SupervisionRules.get(app)
    private val installed = MutableStateFlow<List<Pair<String, String>>?>(null)
    private val controlsEnabled = MutableStateFlow(SupervisionMaster.isEnabled(app))
    private val _state = MutableStateFlow(SupervisionUiState())
    private val _hasLoaded = MutableStateFlow(false)

    val state: StateFlow<SupervisionUiState> = _state.asStateFlow()

    /**
     * Flips true once initial Room supervision rules and the launchable-app list
     * (hydrated from [LaunchableAppsCache] on repeat launches or queried live on
     * first launch) have both emitted, even when no rules or apps are present.
     */
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val appContext = getApplication<Application>()
            val cached = LaunchableAppsCache.read(appContext)
            if (cached != null) {
                installed.value = cached
            }
            val fresh = launchableAppsLoader?.invoke() ?: loadLaunchableApps(appContext)
            if (cached == null || fresh != cached) {
                installed.value = fresh
                LaunchableAppsCache.write(appContext, fresh)
            }
        }
        viewModelScope.launch {
            combine(
                rules.schedule,
                rules.downtimeSchedule,
                rules.schoolTimeSchedule,
                rules.dailyLimitMinutes,
                rules.allRules,
                installed,
                controlsEnabled,
            ) { flows ->
                @Suppress("UNCHECKED_CAST")
                val schedule = flows[0] as BedtimeSchedule
                val downtime = flows[1] as DowntimeSchedule
                val schoolTime = flows[2] as SchoolTimeSchedule
                val dailyLimit = flows[3] as Int?

                @Suppress("UNCHECKED_CAST")
                val ruleList = flows[4] as List<AppRule>

                @Suppress("UNCHECKED_CAST")
                val apps = flows[5] as List<Pair<String, String>>?
                val enabled = flows[6] as Boolean
                val byPackage = ruleList.associateBy { it.packageName }
                // Probed on every emission off the main thread rather than cached: completing
                // the platform setup flow in another activity must be reflected on return.
                val enforcing =
                    withContext(Dispatchers.IO) {
                        SupervisionAvailability.isAvailable(getApplication())
                    }
                SupervisionUiState(
                    controlsEnabled = enabled,
                    schedule = schedule,
                    downtime = downtime,
                    schoolTime = schoolTime,
                    dailyLimitMinutes = dailyLimit,
                    apps = apps.orEmpty().map { (pkg, label) -> SupervisableApp(pkg, label, byPackage[pkg]) },
                    loading = apps == null,
                    enforcementAvailable = enforcing,
                )
            }.collect { next ->
                _state.value = next
                if (!next.loading && !_hasLoaded.value) {
                    _hasLoaded.value = true
                }
            }
        }
    }

    internal fun setHasLoadedForTest(loaded: Boolean) {
        _hasLoaded.value = loaded
    }

    /** Flips the device-wide master switch and reconciles the whole device to match. */
    fun setControlsEnabled(enabled: Boolean) {
        SupervisionMaster.setEnabled(getApplication(), enabled)
        controlsEnabled.value = enabled
        viewModelScope.launch { reconcile() }
    }

    fun setScheduleEnabled(enabled: Boolean) = edit { it.copy(enabled = enabled) }

    fun setStart(
        hour: Int,
        minute: Int,
    ) = edit { it.copy(startMinute = hour * 60 + minute) }

    fun setEnd(
        hour: Int,
        minute: Int,
    ) = edit { it.copy(endMinute = hour * 60 + minute) }

    fun toggleDay(dayIndex: Int) =
        edit {
            it.copy(daysMask = it.daysMask xor (1 shl dayIndex))
        }

    fun setBedtimeBlocked(
        packageName: String,
        blocked: Boolean,
    ) = editRule(packageName) {
        it.copy(blockedAtBedtime = blocked)
    }

    fun setDailyLimit(
        packageName: String,
        minutes: Int?,
    ) = editRule(packageName) {
        it.copy(dailyLimitMinutes = minutes)
    }

    fun setAllowedInDowntime(
        packageName: String,
        allowed: Boolean,
    ) = editRule(packageName) {
        it.copy(allowedInDowntime = allowed)
    }

    fun setDowntimeEnabled(enabled: Boolean) = editDowntime { it.copy(enabled = enabled) }

    fun setDowntimeStart(
        hour: Int,
        minute: Int,
    ) = editDowntime { it.copy(startMinute = hour * 60 + minute) }

    fun setDowntimeEnd(
        hour: Int,
        minute: Int,
    ) = editDowntime { it.copy(endMinute = hour * 60 + minute) }

    fun toggleDowntimeDay(dayIndex: Int) =
        editDowntime {
            it.copy(daysMask = it.daysMask xor (1 shl dayIndex))
        }

    fun setSchoolTimeEnabled(enabled: Boolean) = editSchoolTime { it.copy(enabled = enabled) }

    fun setSchoolTimeStart(
        hour: Int,
        minute: Int,
    ) = editSchoolTime { it.copy(startMinute = hour * 60 + minute) }

    fun setSchoolTimeEnd(
        hour: Int,
        minute: Int,
    ) = editSchoolTime { it.copy(endMinute = hour * 60 + minute) }

    fun toggleSchoolTimeDay(dayIndex: Int) =
        editSchoolTime {
            it.copy(daysMask = it.daysMask xor (1 shl dayIndex))
        }

    fun setDeviceDailyLimit(minutes: Int?) {
        viewModelScope.launch {
            rules.setDailyLimit(minutes)
            reconcile()
        }
    }

    private fun edit(transform: (BedtimeSchedule) -> BedtimeSchedule) {
        viewModelScope.launch {
            rules.setSchedule(transform(rules.scheduleNow()))
            reconcile()
        }
    }

    private fun editDowntime(transform: (DowntimeSchedule) -> DowntimeSchedule) {
        viewModelScope.launch {
            rules.setDowntime(transform(rules.downtimeNow()))
            reconcile()
        }
    }

    private fun editSchoolTime(transform: (SchoolTimeSchedule) -> SchoolTimeSchedule) {
        viewModelScope.launch {
            rules.setSchoolTime(transform(rules.schoolTimeNow()))
            reconcile()
        }
    }

    /**
     * Applies [transform] to the app's rule, creating one if absent and deleting it once it
     * carries no restriction. A row that restricts nothing is indistinguishable from no row, and
     * keeping it would make the app look supervised in the list when it is not.
     */
    private fun editRule(
        packageName: String,
        transform: (AppRule) -> AppRule,
    ) {
        viewModelScope.launch {
            // Exempt packages (home, dialer, Settings, ourselves) are never governed, even
            // if a stale caller asks: resolved off the main thread before any rule write.
            val exempt =
                withContext(Dispatchers.IO) {
                    ExemptPackages.isExempt(getApplication(), packageName)
                }
            if (exempt) return@launch
            val existing = rules.rule(packageName) ?: AppRule(packageName)
            val next = transform(existing)
            if (next.dailyLimitMinutes == null && !next.blockedAtBedtime && !next.allowedInDowntime) {
                rules.delete(next)
            } else {
                rules.upsert(next)
            }
            reconcile()
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun reconcile() =
        withContext(Dispatchers.IO) {
            try {
                Enforcer(getApplication()).reconcile()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.error(TAG, "reconcile failed after rule edit", e)
            }
        }
}

/**
 * Launchable apps the parent may put a rule on, excluding the exempt packages.
 *
 * Supervising the supervision app would let a limit lock the parent out of the controls, so
 * it is not offered; neither are the home/launcher, the dialer or Settings (see
 * [ExemptPackages]) — blocking any of them would strand the child or the parent, so the
 * supervisor flows never offer them.
 */
private suspend fun loadLaunchableApps(context: Context): List<Pair<String, String>> =
    withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val exempt = ExemptPackages.resolve(context)
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        // ResolveInfoFlags.of is API 33+; on 31-32 the int-flags overload is the same query.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }.mapNotNull { it.activityInfo?.applicationInfo }
            .distinctBy { it.packageName }
            .filter { it.packageName !in exempt }
            .map { it.packageName to it.displayLabel(pm) }
            .sortedBy { it.second.lowercase() }
    }

private fun ApplicationInfo.displayLabel(pm: PackageManager): String =
    runCatching { pm.getApplicationLabel(this).toString() }.getOrDefault(packageName)
