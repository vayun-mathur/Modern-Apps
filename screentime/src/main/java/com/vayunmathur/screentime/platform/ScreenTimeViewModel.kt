package com.vayunmathur.screentime.platform

import android.app.Application
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.screentime.R
import com.vayunmathur.screentime.data.AppTimer
import com.vayunmathur.screentime.data.LaunchableAppsCache
import com.vayunmathur.screentime.data.PausedApps
import com.vayunmathur.screentime.data.ScreenTimeRules
import com.vayunmathur.screentime.data.WindDownSchedule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.Locale

private const val TAG = "ScreenTimeViewModel"

/** One launchable app with its usage over the selected range and its timer, if any. */
data class TimedApp(
    val packageName: String,
    val label: String,
    val usedMillis: Long,
    val timer: AppTimer?,
) {
    /** Whole minutes, truncated; prefer [usedMillis] for display so sub-minute use shows. */
    val usedMinutes: Long get() = usedMillis / MILLIS_PER_MINUTE
}

/** Everything the Screen Time dashboard draws. */
data class ScreenTimeUiState(
    /** Which span the chart and list cover. */
    val period: UsagePeriod = UsagePeriod.Week,
    /** Any date inside the shown week, or the shown day itself. */
    val anchorDate: LocalDate = LocalDate.now(),
    /** The chart bars: 7 (Mon-Sun) for a week, 24 (hours) for a day. */
    val chart: List<UsageBar> = emptyList(),
    /** Total foreground time across the range. */
    val totalMillis: Long = 0,
    /** Daily average (week) or hourly average (day) shown beside the total. */
    val averageMillis: Long = 0,
    val apps: List<TimedApp> = emptyList(),
    val paused: PausedApps = PausedApps(),
    val windDown: WindDownSchedule = WindDownSchedule(),
    /** True while the launchable-app list is still being read; never derived from its content. */
    val loading: Boolean = true,
    /** False when the usage-stats op is denied - the dashboard must prompt, not show "0 min". */
    val hasUsageAccess: Boolean = false,
    /** True once [loadLaunchableApps] has run, even when it found nothing (visibility loss). */
    val installedLoaded: Boolean = false,
    /** True when app limits can actually pause apps (MAOS wellbeing grants); gates the Limits tab. */
    val limitsSupported: Boolean = false,
    /** True when Wind Down can drive the system grayscale (MAOS wellbeing grant). */
    val grayscaleSupported: Boolean = false,
    /** When a manual ("custom") wind-down ends, as epoch millis; null when none is running. */
    val manualWindDownEndEpochMs: Long? = null,
) {
    /** Whole minutes, truncated; prefer [totalMillis] for display. */
    val totalMinutes: Long get() = totalMillis / MILLIS_PER_MINUTE
}

/** Everything the per-app details screen draws. */
data class AppDetailsUiState(
    val packageName: String? = null,
    val label: String? = null,
    val period: UsagePeriod = UsagePeriod.Week,
    val anchorDate: LocalDate = LocalDate.now(),
    val chart: List<UsageBar> = emptyList(),
    val totalMillis: Long = 0,
    val averageMillis: Long = 0,
    val timerMinutes: Int? = null,
    val appPaused: Boolean = false,
    val hasUsageAccess: Boolean = false,
)

/** One app on the Limits tab: today's usage, its daily limit (if any), and its label. */
data class LimitApp(
    val packageName: String,
    val label: String,
    val usedTodayMillis: Long,
    val timerMinutes: Int?,
)

/** Everything the Limits tab draws (MAOS only; empty elsewhere). */
data class LimitsUiState(
    val apps: List<LimitApp> = emptyList(),
    /** Packages the user paused by hand (timer-spent pauses are computed by the platform). */
    val manuallyPaused: Set<String> = emptySet(),
    val loading: Boolean = true,
)

/** One cached pager page: the usage series for a period + anchor (+ package for details). */
data class UsagePageKey(
    val period: UsagePeriod,
    val anchorDate: LocalDate,
    val packageName: String? = null,
)

/** ViewModel backing the screen-time dashboard and app-details state. */
class ScreenTimeViewModel internal constructor(
    app: Application,
    private val savedStateHandle: SavedStateHandle,
    private val launchableAppsLoader: (suspend () -> List<Pair<String, String>>)?,
) : AndroidViewModel(app) {
    constructor(app: Application) : this(app, SavedStateHandle(), null)

    constructor(app: Application, savedStateHandle: SavedStateHandle) : this(app, savedStateHandle, null)

    private val rules = ScreenTimeRules.get(app)
    private val history = UsageHistory(app)
    private val installed = MutableStateFlow<List<Pair<String, String>>>(emptyList())
    private val installedLoaded = MutableStateFlow(false)
    private val usageLoaded = MutableStateFlow(false)
    private val hasUsageAccess = MutableStateFlow(false)
    private val period = MutableStateFlow(restorePeriod(savedStateHandle))
    private val anchorDate = MutableStateFlow(restoreAnchorDate(savedStateHandle))
    private val rangeHistory = MutableStateFlow(UsageHistoryData())

    private val detailPackage = MutableStateFlow<String?>(savedStateHandle.get<String>(KEY_DETAIL_PACKAGE))
    private val detailHistory = MutableStateFlow(UsageHistoryData())

    private val prefs =
        com.vayunmathur.screentime.data
            .ScreenTimePrefs(app)
    private val limitsSupportedFlow = MutableStateFlow(EnforcementSupport.limitsSupported(app))
    private val grayscaleSupportedFlow = MutableStateFlow(EnforcementSupport.grayscaleSupported(app))
    private val manualWindDownEnd =
        MutableStateFlow(prefs.manualWindDownUntil().takeIf { it > System.currentTimeMillis() })
    private val todayUsage = MutableStateFlow<Map<String, Long>>(emptyMap())

    private val pageHistory = MutableStateFlow<Map<UsagePageKey, UsageHistoryData>>(emptyMap())
    private val pageLoadsInFlight = mutableSetOf<UsagePageKey>()

    /** Cached usage series for the date pager, keyed by [UsagePageKey]; pages load on demand. */
    val pageHistories: StateFlow<Map<UsagePageKey, UsageHistoryData>> = pageHistory

    val state: StateFlow<ScreenTimeUiState> =
        combine(
            deferredRules { it.allTimers },
            deferredRules { it.pausedApps },
            deferredRules { it.windDownSchedule },
            installed,
            installedLoaded,
            hasUsageAccess,
            period,
            anchorDate,
            rangeHistory,
            usageLoaded,
            limitsSupportedFlow,
            grayscaleSupportedFlow,
            manualWindDownEnd,
        ) { flows ->
            @Suppress("UNCHECKED_CAST")
            val timerList = flows[0] as List<AppTimer>
            val paused = flows[1] as PausedApps
            val windDown = flows[2] as WindDownSchedule

            @Suppress("UNCHECKED_CAST")
            val apps = flows[3] as List<Pair<String, String>>
            val appsLoaded = flows[4] as Boolean
            val access = flows[5] as Boolean
            val periodValue = flows[6] as UsagePeriod
            val anchor = flows[7] as LocalDate
            val hist = flows[8] as UsageHistoryData
            val usageReady = flows[9] as Boolean
            val limitsSupported = flows[10] as Boolean
            val grayscaleSupported = flows[11] as Boolean
            val manualEnd = flows[12] as Long?
            val byPackage = timerList.associateBy { it.packageName }
            // Keep timed apps even at 0 ms; keep used-but-untimed apps even under a minute.
            val timed =
                apps
                    .mapNotNull { (pkg, label) ->
                        val millis = hist.perApp[pkg] ?: 0L
                        if (millis == 0L && byPackage[pkg] == null) {
                            null
                        } else {
                            TimedApp(pkg, label, millis, byPackage[pkg])
                        }
                    }.sortedByDescending { it.usedMillis }
            ScreenTimeUiState(
                period = periodValue,
                anchorDate = anchor,
                chart = hist.bars,
                totalMillis = hist.totalMillis,
                averageMillis = hist.averageMillis,
                apps = timed,
                paused = paused,
                windDown = windDown,
                loading = !(appsLoaded && usageReady),
                hasUsageAccess = access,
                installedLoaded = appsLoaded,
                limitsSupported = limitsSupported,
                grayscaleSupported = grayscaleSupported,
                manualWindDownEndEpochMs = manualEnd,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), ScreenTimeUiState())

    /** Limits tab: every launchable app with today's usage and its limit, timed apps first. */
    val limitsState: StateFlow<LimitsUiState> =
        combine(
            installed,
            installedLoaded,
            deferredRules { it.allTimers },
            deferredRules { it.pausedApps },
            todayUsage,
        ) { flows ->
            @Suppress("UNCHECKED_CAST")
            val apps = flows[0] as List<Pair<String, String>>
            val appsLoaded = flows[1] as Boolean

            @Suppress("UNCHECKED_CAST")
            val timerList = flows[2] as List<AppTimer>
            val paused = flows[3] as PausedApps

            @Suppress("UNCHECKED_CAST")
            val usage = flows[4] as Map<String, Long>
            val timersByPackage = timerList.associateBy { it.packageName }
            val limits =
                apps
                    .map { (pkg, label) ->
                        LimitApp(
                            packageName = pkg,
                            label = label,
                            usedTodayMillis = usage[pkg] ?: 0L,
                            timerMinutes = timersByPackage[pkg]?.dailyLimitMinutes,
                        )
                    }.sortedWith(
                        compareByDescending<LimitApp> { it.timerMinutes != null }
                            .thenByDescending { it.usedTodayMillis }
                            .thenBy { it.label.lowercase() },
                    )
            LimitsUiState(
                apps = limits,
                manuallyPaused = paused.pausedPackages.toSet(),
                loading = !appsLoaded,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), LimitsUiState())

    private val _hasLoaded = MutableStateFlow(false)

    /**
     * Flips true once initial usage stats, installed launchable apps, and Room
     * timers/paused/wind-down rules have all emitted at least once (even when
     * empty or usage access is denied), so [Route.Loading] never resolves to a
     * premature empty or no-access state.
     */
    val hasLoaded: StateFlow<Boolean> =
        merge(
            _hasLoaded,
            state.filter { !it.loading }.map { true }.onEach { _hasLoaded.value = true },
        ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), false)

    val detailState: StateFlow<AppDetailsUiState> =
        combine(
            detailPackage,
            detailHistory,
            deferredRules { it.allTimers },
            deferredRules { it.pausedApps },
            installed,
            period,
            anchorDate,
            hasUsageAccess,
        ) { flows ->
            val pkg = flows[0] as String?
            val hist = flows[1] as UsageHistoryData

            @Suppress("UNCHECKED_CAST")
            val timerList = flows[2] as List<AppTimer>
            val paused = flows[3] as PausedApps

            @Suppress("UNCHECKED_CAST")
            val apps = flows[4] as List<Pair<String, String>>
            val periodValue = flows[5] as UsagePeriod
            val anchor = flows[6] as LocalDate
            val access = flows[7] as Boolean
            AppDetailsUiState(
                packageName = pkg,
                label = apps.firstOrNull { it.first == pkg }?.second,
                period = periodValue,
                anchorDate = anchor,
                chart = hist.bars,
                totalMillis = hist.totalMillis,
                averageMillis = hist.averageMillis,
                timerMinutes = timerList.firstOrNull { it.packageName == pkg }?.dailyLimitMinutes,
                appPaused = pkg != null && pkg in paused.pausedPackages,
                hasUsageAccess = access,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), AppDetailsUiState())

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val appContext = getApplication<Application>()
            val cached = LaunchableAppsCache.read(appContext)
            val cachedList = cached?.apps?.map { it.packageName to it.label }
            if (cachedList != null) {
                installed.value = cachedList
                installedLoaded.value = true
            }
            val fresh = launchableAppsLoader?.invoke() ?: loadLaunchableApps()
            val localeTag = Locale.getDefault().toLanguageTag()
            val seq = LaunchableAppsCache.currentChangedPackagesSeq(appContext.packageManager)
            if (
                cached == null ||
                fresh != cachedList ||
                cached.localeTag != localeTag ||
                cached.changedPackagesSeq != seq
            ) {
                installed.value = fresh
                installedLoaded.value = true
                LaunchableAppsCache.write(appContext, fresh, localeTag, seq)
            } else if (!installedLoaded.value) {
                installedLoaded.value = true
            }
        }
        refresh()
    }

    @Volatile private var lastReconcileMs: Long = 0L

    /**
     * Dashboard resume: always refresh reads, but reconcile (spent-prune,
     * timer/suspender/wind-down/alarm re-arm) at most once per
     * [RECONCILE_THROTTLE_MS] so a midnight/time change crossed while the
     * dashboard was backgrounded is picked up without re-running the full
     * enforcement pass on every resume.
     */
    fun onDashboardResume(nowMs: Long = System.currentTimeMillis()) {
        refresh()
        if (!shouldReconcile(lastReconcileMs, nowMs, RECONCILE_THROTTLE_MS)) return
        lastReconcileMs = nowMs
        launchIoMutation("resume reconcile failed", notifyUser = false) { reconcile() }
    }

    /** Re-reads permission state and usage history; called on resume and after mutations. */
    fun refresh() {
        viewModelScope.launch(Dispatchers.IO) {
            // Permission state first: the history below is empty exactly when this is DENIED,
            // so set it before reading so a frame never mixes the old flag with the new data.
            hasUsageAccess.value =
                UsageAccess.ensure(getApplication()) == UsageAccess.Status.GRANTED
            val appContext = getApplication<Application>()
            limitsSupportedFlow.value = EnforcementSupport.limitsSupported(appContext)
            grayscaleSupportedFlow.value = EnforcementSupport.grayscaleSupported(appContext)
            manualWindDownEnd.value =
                prefs.manualWindDownUntil().takeIf { it > System.currentTimeMillis() }
            todayUsage.value = AppTimers(appContext).usageTodayByPackage() ?: emptyMap()
            val periodValue = period.value
            val anchor = anchorDate.value
            val fresh = history.aggregate(periodValue, anchor)
            // Drop stale results: a slow query for a previous day must never overwrite
            // the chart for the day now on screen (yesterday's bars under today's label).
            if (period.value == periodValue && anchorDate.value == anchor) {
                rangeHistory.value = fresh
                usageLoaded.value = true
                cachePage(UsagePageKey(periodValue, anchor), fresh)
            }
            detailPackage.value?.let { pkg ->
                val detailFresh = history.forPackage(periodValue, anchor, pkg)
                if (period.value == periodValue && anchorDate.value == anchor && detailPackage.value == pkg) {
                    detailHistory.value = detailFresh
                    cachePage(UsagePageKey(periodValue, anchor, pkg), detailFresh)
                }
            }
        }
    }

    /** Switches the chart between the week and day spans. */
    fun setPeriod(newPeriod: UsagePeriod) {
        if (period.value == newPeriod) return
        val today = LocalDate.now()
        period.value = newPeriod
        anchorDate.value = today
        savedStateHandle[KEY_PERIOD] = newPeriod.name
        savedStateHandle[KEY_ANCHOR_DATE] = today.toString()
        refresh()
    }

    /** Steps the shown week/day backward or forward, never past today. */
    fun stepAnchor(forward: Boolean) {
        val delta = if (period.value == UsagePeriod.Day) 1L else DAYS_PER_WEEK
        setAnchor(if (forward) anchorDate.value.plusDays(delta) else anchorDate.value.minusDays(delta))
    }

    /** Points the chart at [date] (future dates clamp to today), e.g. from the date pager. */
    fun setAnchor(date: LocalDate) {
        val today = LocalDate.now()
        val clamped = if (date.isAfter(today)) today else date
        if (anchorDate.value == clamped) return
        anchorDate.value = clamped
        savedStateHandle[KEY_ANCHOR_DATE] = clamped.toString()
        refresh()
    }

    /** Loads the pager page for [anchor] into [pageHistories] if it is not already cached. */
    fun ensurePageHistory(
        period: UsagePeriod,
        anchor: LocalDate,
        packageName: String? = null,
    ) {
        val key = UsagePageKey(period, anchor, packageName)
        synchronized(pageLoadsInFlight) {
            if (key in pageHistory.value || !pageLoadsInFlight.add(key)) return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val fresh =
                    if (packageName == null) {
                        history.aggregate(period, anchor)
                    } else {
                        history.forPackage(period, anchor, packageName)
                    }
                // Only publish if the page still matches its period: a page queued
                // for the old period must not land in the new period's cache window.
                cachePage(key, fresh)
            } finally {
                synchronized(pageLoadsInFlight) { pageLoadsInFlight.remove(key) }
            }
        }
    }

    private fun cachePage(
        key: UsagePageKey,
        data: UsageHistoryData,
    ) {
        val next = LinkedHashMap(pageHistory.value)
        next.remove(key)
        next[key] = data
        while (next.size > MAX_CACHED_PAGES) {
            next.remove(next.keys.first())
        }
        pageHistory.value = next
    }

    /** Points the details screen at [packageName] and loads its series. */
    fun openDetail(packageName: String?) {
        detailPackage.value = packageName
        savedStateHandle[KEY_DETAIL_PACKAGE] = packageName
        refresh()
    }

    fun setTimer(
        packageName: String,
        minutes: Int?,
    ) {
        launchIoMutation("failed to update timer for $packageName") {
            if (minutes == null) {
                rules.timer(packageName)?.let { rules.delete(it) }
                // Deleting the row is not enough: the platform observer stays armed and
                // the spent mark stays set, so re-adding a timer later the same day can
                // pause the app instantly on stale state. Clean up both off the main
                // thread before reconciling.
                AppTimers(getApplication()).unregister(packageName)
                SpentState(getApplication()).clear(packageName)
            } else {
                rules.upsert(AppTimer(packageName, minutes))
                // A changed limit is a new budget for today: the spent mark was
                // earned against the old limit, so clearing it before reconciling
                // lets registration re-evaluate from current usage - an app raised
                // above its use re-arms for what is left, while one still at or
                // over the new limit is enforced again immediately. Keeping the
                // stale mark would leave a raised timer paused until midnight
                // with no observer armed, unlike delete-then-re-add, which clears.
                SpentState(getApplication()).clear(packageName)
            }
            reconcile()
            refresh()
        }
    }

    fun setAppPaused(
        packageName: String,
        paused: Boolean,
    ) {
        launchIoMutation("failed to update pause state for $packageName") {
            val current = rules.pausedNow()
            val next = current.pausedPackages.toMutableSet()
            if (paused) next.add(packageName) else next.remove(packageName)
            rules.setPaused(current.copy(pausedPackages = next.toList()))
            reconcile()
        }
    }

    fun setWindDown(
        enabled: Boolean? = null,
        startMinute: Int? = null,
        endMinute: Int? = null,
        daysMask: Int? = null,
        grayscale: Boolean? = null,
        doNotDisturb: Boolean? = null,
    ) {
        launchIoMutation("failed to update wind-down schedule") {
            val current = rules.windDownNow()
            rules.setWindDown(
                current.copy(
                    enabled = enabled ?: current.enabled,
                    startMinute = startMinute ?: current.startMinute,
                    endMinute = endMinute ?: current.endMinute,
                    daysMask = daysMask ?: current.daysMask,
                    grayscale = grayscale ?: current.grayscale,
                    doNotDisturb = doNotDisturb ?: current.doNotDisturb,
                ),
            )
            reconcile()
        }
    }

    /**
     * Starts (or, with null, ends) a manual "custom" wind-down for
     * [durationMinutes], applying the schedule's configured effects (system
     * grayscale + DND) until it expires. The end instant lives in prefs so
     * [Coordinator] and the boundary alarm agree across process restarts.
     */
    fun setManualWindDown(durationMinutes: Int?) {
        launchIoMutation("failed to update manual wind-down") {
            val until =
                if (durationMinutes == null) {
                    0L
                } else {
                    System.currentTimeMillis() + durationMinutes * MILLIS_PER_MINUTE
                }
            prefs.setManualWindDownUntil(until)
            manualWindDownEnd.value = until.takeIf { it > System.currentTimeMillis() }
            reconcile()
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun launchIoMutation(
        errorMessage: String,
        notifyUser: Boolean = true,
        block: suspend () -> Unit,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.error(TAG, errorMessage, e)
                if (notifyUser) {
                    AppMessages.show(getApplication<Application>().getString(R.string.screentime_save_failed))
                }
            }
        }
    }

    private suspend fun reconcile() {
        lastReconcileMs = System.currentTimeMillis()
        Coordinator(getApplication()).reconcile()
    }

    private suspend fun loadLaunchableApps(): List<Pair<String, String>> =
        withContext(Dispatchers.IO) {
            val pm = getApplication<Application>().packageManager
            val self = getApplication<Application>().packageName
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, 0)
            }.mapNotNull { it.activityInfo?.applicationInfo }
                .distinctBy { it.packageName }
                .filter { it.packageName != self }
                .map { it.packageName to it.label(pm) }
                .sortedBy { it.second.lowercase() }
        }

    private fun ApplicationInfo.label(pm: PackageManager): String =
        runCatching { pm.getApplicationLabel(this).toString() }.getOrDefault(packageName)

    /**
     * Rules flows without touching the database at ViewModel construction:
     * creating a DAO flow opens the (encrypted) database, so the read is
     * deferred until the combined state is actually collected.
     */
    private fun <T> deferredRules(read: (ScreenTimeRules) -> Flow<T>): Flow<T> =
        flow { emitAll(read(rules)) }.flowOn(Dispatchers.IO)

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
        const val RECONCILE_THROTTLE_MS = 30_000L
        const val DAYS_PER_WEEK = 7L
        const val MAX_CACHED_PAGES = 18

        const val KEY_PERIOD = "period"
        const val KEY_ANCHOR_DATE = "anchor_date"
        const val KEY_DETAIL_PACKAGE = "detail_package"

        fun restorePeriod(handle: SavedStateHandle): UsagePeriod =
            handle
                .get<String>(KEY_PERIOD)
                ?.let { name -> UsagePeriod.entries.firstOrNull { it.name == name } }
                ?: UsagePeriod.Week

        fun restoreAnchorDate(handle: SavedStateHandle): LocalDate {
            val today = LocalDate.now()
            val saved =
                handle
                    .get<String>(KEY_ANCHOR_DATE)
                    ?.let { raw -> runCatching { LocalDate.parse(raw) }.getOrNull() }
                    ?: return today
            return if (saved.isAfter(today)) today else saved
        }
    }
}

private const val MILLIS_PER_MINUTE = 60_000L

/** Whether a throttled reconcile is due; a backwards clock (time change) is always due. */
internal fun shouldReconcile(
    lastMs: Long,
    nowMs: Long,
    throttleMs: Long,
): Boolean = lastMs == 0L || nowMs < lastMs || nowMs - lastMs >= throttleMs
