package com.vayunmathur.launcher.platform

import android.content.Context
import android.content.pm.LauncherApps
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.provider.Settings
import com.vayunmathur.launcher.domain.InstallingApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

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
class WearPackageMonitor(context: Context) {

    private val appContext = context.applicationContext
    private val launcherApps = appContext.getSystemService(LauncherApps::class.java)

    private val _installing = MutableStateFlow<List<InstallingApp>>(emptyList())
    val installing: StateFlow<List<InstallingApp>> = _installing.asStateFlow()

    private val _changeTick = MutableStateFlow(0)
    /** Increments on every package add/remove/change: the drawer reload key. */
    val changeTick: StateFlow<Int> = _changeTick.asStateFlow()

    private val callback = object : LauncherApps.Callback() {
        override fun onPackageRemoved(packageName: String?, user: UserHandle?) = bump()

        override fun onPackageAdded(packageName: String?, user: UserHandle?) {
            packageName?.let { pkg ->
                _installing.value = _installing.value.filterNot { it.packageName == pkg }
            }
            bump()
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
            if (progress >= 1f) {
                _installing.value = _installing.value.filterNot { it.packageName == packageName }
                return
            }
            val label = runCatching {
                appContext.packageManager.getApplicationInfo(packageName, 0)
                    .loadLabel(appContext.packageManager).toString()
            }.getOrDefault(packageName.substringAfterLast('.'))
            val existing = _installing.value.firstOrNull { it.packageName == packageName }
            _installing.value = if (existing == null) {
                _installing.value + InstallingApp(packageName, label, progress)
            } else {
                _installing.value.map {
                    if (it.packageName == packageName) it.copy(progress = progress) else it
                }
            }
        }
    }

    fun start() {
        runCatching { launcherApps?.registerCallback(callback, Handler(Looper.getMainLooper())) }
    }

    fun stop() {
        runCatching { launcherApps?.unregisterCallback(callback) }
    }

    private fun bump() {
        _changeTick.value += 1
    }

    companion object {
        /** Stock sysui's App-view global, read-only (writing needs a privileged permission). */
        fun stockAppViewGlobal(context: Context): String? = runCatching {
            Settings.Global.getString(context.contentResolver, "wear_launcher_ui_mode")
        }.getOrNull()
    }
}
