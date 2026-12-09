package com.vayunmathur.appstore.platform

import android.Manifest
import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.vayunmathur.appstore.R
import com.vayunmathur.appstore.data.WearStore
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.appstore.InstallResult
import com.vayunmathur.library.wearlink.appstore.WatchAppEvent

/**
 * Receives the PackageInstaller verdict for watch installs.
 *
 * STATUS_PENDING_USER_ACTION is the honest centre of this feature: the OS is
 * asking the wearer, and this receiver's job is only to put that prompt in
 * front of them (and, later, to report what they and the OS decided).
 */
class InstallResultReceiver : BroadcastReceiver() {

    /** Holds broadcast constants for install-result callbacks. */
    companion object {
        const val ACTION_INSTALL_RESULT = "com.vayunmathur.appstore.wear.INSTALL_RESULT"
        const val EXTRA_PACKAGE = "package"
        private const val TAG = "InstallResultReceiver"
        private const val UNKNOWN_STATUS = -1
        internal const val CONFIRM_NOTIFICATION_TAG = "wear-confirm"
    }

    override fun onReceive(context: Context, intent: Intent) {
        // Watch experience only: watch install sessions exist only there.
        if (!FormFactor.isWatch(context)) return
        handleIntent(context, intent, WearStore.get(context))
    }

    internal fun handleIntent(
        context: Context,
        intent: Intent,
        store: WearStore,
        isForeground: () -> Boolean = { WearInstallPrompt.isAppForeground(context) },
        onReport: (InstallResult) -> Unit = { result -> report(context, result) },
    ) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, UNKNOWN_STATUS)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
        val packageName = intent.getStringExtra(EXTRA_PACKAGE)
            ?: intent.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME)
            ?: return

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val userAction = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                } ?: return
                val appName = store.catalog.value.apps
                    .firstOrNull { it.packageName == packageName }?.name
                    ?: packageName.substringAfterLast('.')
                WearInstallPrompt.launchOrNotify(
                    context = context,
                    intent = userAction,
                    packageName = packageName,
                    title = context.getString(R.string.wear_install_confirm_title, appName),
                    body = context.getString(R.string.wear_install_confirm_body),
                    notificationTag = CONFIRM_NOTIFICATION_TAG,
                    isForeground = isForeground,
                )
            }

            PackageInstaller.STATUS_SUCCESS -> {
                WearInstallPrompt.cancelConfirm(context, packageName)
                store.clearDownloadedApk(packageName)
                store.applyEvent(packageName, WatchAppEvent.InstallFinished(installed = true))
                store.publishWatchState()
                onReport(InstallResult(packageName, store.installedVersion(packageName), true))
            }

            else -> {
                // Includes STATUS_FAILURE_ABORTED (wearer backed out): a real
                // outcome the phone should show, not a silent disappearance.
                WearInstallPrompt.cancelConfirm(context, packageName)
                store.applyEvent(packageName, WatchAppEvent.InstallFinished(installed = false))
                store.publishWatchState()
                onReport(
                    InstallResult(
                        packageName,
                        0L,
                        installed = false,
                        message.ifBlank { "install failed (status $status)" },
                    ),
                )
            }
        }
    }

    private fun report(context: Context, result: InstallResult) {
        com.vayunmathur.appstore.sync.WearLinkBridge.reportResult(context, result)
    }
}

/**
 * Surfaces watch install prompts safely under Android 14+ background-activity-launch
 * (BAL) rules: launches directly when foregrounded, and posts a high-priority
 * tap-to-open notification when backgrounded or when `startActivity` fails.
 */
internal object WearInstallPrompt {
    private const val TAG = "WearInstallPrompt"
    internal const val CHANNEL_ID = "appstore-wear-installs"

    fun isAppForeground(context: Context): Boolean {
        val manager = context.getSystemService(ActivityManager::class.java) ?: return false
        return manager.runningAppProcesses.orEmpty().any {
            it.uid == Process.myUid() &&
                it.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
        }
    }

    fun launchOrNotify(
        context: Context,
        intent: Intent,
        packageName: String,
        title: String,
        body: String,
        notificationTag: String,
        isForeground: () -> Boolean = { isAppForeground(context) },
    ): Boolean {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (isForeground()) {
            val started = runCatching {
                context.startActivity(intent)
                true
            }.onFailure {
                Log.status(TAG, "direct launch failed for $packageName: ${it.message}")
            }.getOrDefault(false)
            if (started) return true
        }
        postNotification(context, intent, packageName, title, body, notificationTag)
        return false
    }

    fun cancelConfirm(context: Context, packageName: String) {
        runCatching {
            NotificationManagerCompat.from(context)
                .cancel(notificationId(InstallResultReceiver.CONFIRM_NOTIFICATION_TAG, packageName))
        }
    }

    private fun postNotification(
        context: Context,
        intent: Intent,
        packageName: String,
        title: String,
        body: String,
        notificationTag: String,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ActivityCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            Log.status(TAG, "POST_NOTIFICATIONS not granted for $packageName")
            return
        }
        createChannel(context)
        val id = notificationId(notificationTag, packageName)
        val pending = PendingIntent.getActivity(
            context,
            id,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        runCatching {
            NotificationManagerCompat.from(context).notify(id, notification)
        }.onFailure {
            Log.status(TAG, "post watch install notification failed: ${it.message}")
        }
    }

    private fun createChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.wear_install_channel_name),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = context.getString(R.string.wear_install_channel_description)
            },
        )
    }

    internal fun notificationId(tag: String, packageName: String): Int =
        "$tag:$packageName".hashCode()
}
