package com.vayunmathur.launcher.platform

import android.content.Context
import android.content.pm.LauncherApps
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.provider.Settings
import com.vayunmathur.launcher.domain.InstallingApp
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Live package state for the watch drawer, within third-party limits.
 *
 * Stock sysui enumerates installing (promise) apps through the same public
 * [LauncherApps.Callback.onPackageLoadingProgressChanged] hook available to
 * any launcher: the package manager reports load progress for packages being
 * installed before any launcher activity exists for them. Package add/remove
 * events arrive on the same callback, so the drawer refreshes without a
 * manifest broadcast receiver. What remains unreachable is enumerated in
 * `analysis/wear-launcher-divergences.md` (installer-session promises owned
 * by other installers before the package manager reports progress).
 */
class WearPackageMonitor internal constructor(
    context: Context,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val labelResolver: (String) -> String = { packageName ->
        resolveAppLabel(context.applicationContext, packageName)
    },
) {
    constructor(context: Context) : this(context, Dispatchers.IO)

    private val appContext = context.applicationContext
    private val launcherApps = appContext.getSystemService(LauncherApps::class.java)
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)

    private val _installing = MutableStateFlow<List<InstallingApp>>(emptyList())
    val installing: StateFlow<List<InstallingApp>> = _installing.asStateFlow()

    private val _changeTick = MutableStateFlow(0)

    /** Increments on every package add/remove/change: the drawer reload key. */
    val changeTick: StateFlow<Int> = _changeTick.asStateFlow()

    internal val callback = object : LauncherApps.Callback() {
        override fun onPackageRemoved(packageName: String?, user: UserHandle?) {
            handlePackageRemoved(packageName)
        }

        override fun onPackageAdded(packageName: String?, user: UserHandle?) {
            handlePackageAdded(packageName)
        }

        override fun onPackageChanged(packageName: String?, user: UserHandle?) = bump()

        override fun onPackagesAvailable(
            packageNames: Array<out String>?,
            user: UserHandle?,
            packageBroadcast: Boolean,
        ) = bump()

        override fun onPackagesUnavailable(
            packageNames: Array<out String>?,
            user: UserHandle?,
            packageBroadcast: Boolean,
        ) = bump()

        override fun onPackageLoadingProgressChanged(packageName: String, user: UserHandle, progress: Float) {
            handleLoadingProgressChanged(packageName, progress)
        }
    }

    internal fun handlePackageRemoved(packageName: String?) {
        packageName?.let { pkg ->
            _installing.update { list -> list.filterNot { it.packageName == pkg } }
        }
        bump()
    }

    internal fun handlePackageAdded(packageName: String?) {
        packageName?.let { pkg ->
            _installing.update { list -> list.filterNot { it.packageName == pkg } }
        }
        bump()
    }

    internal fun handleLoadingProgressChanged(packageName: String, progress: Float) {
        if (progress >= 1f) {
            _installing.update { list -> list.filterNot { it.packageName == packageName } }
            return
        }
        val existing = _installing.value.firstOrNull { it.packageName == packageName }
        if (existing != null) {
            _installing.update { list ->
                list.map { if (it.packageName == packageName) it.copy(progress = progress) else it }
            }
            return
        }
        val fallbackLabel = packageName.substringAfterLast('.')
        _installing.update { list ->
            if (list.any { it.packageName == packageName }) {
                list.map { if (it.packageName == packageName) it.copy(progress = progress) else it }
            } else {
                list + InstallingApp(packageName, fallbackLabel, progress)
            }
        }
        scope.launch {
            val resolved = labelResolver(packageName)
            if (resolved != fallbackLabel) {
                _installing.update { list ->
                    list.map { if (it.packageName == packageName) it.copy(label = resolved) else it }
                }
            }
        }
    }

    fun start() {
        runCatching { launcherApps?.registerCallback(callback, Handler(Looper.getMainLooper())) }
    }

    fun stop() {
        scope.coroutineContext.cancelChildren()
        runCatching { launcherApps?.unregisterCallback(callback) }
    }

    private fun bump() {
        _changeTick.value += 1
    }

    /** System-setting and label-lookup helpers for [WearPackageMonitor]. */
    companion object {
        /** Stock sysui's App-view global, read-only (writing needs a privileged permission). */
        fun stockAppViewGlobal(context: Context): String? = runCatching {
            Settings.Global.getString(context.contentResolver, "wear_launcher_ui_mode")
        }.getOrNull()

        private fun resolveAppLabel(context: Context, packageName: String): String = runCatching {
            context.packageManager.getApplicationInfo(packageName, 0)
                .loadLabel(context.packageManager).toString()
        }.getOrDefault(packageName.substringAfterLast('.'))
    }
}
