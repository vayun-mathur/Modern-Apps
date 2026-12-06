package com.vayunmathur.launcher.notifications

import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Shared state between the listener service (separate lifecycle) and the VM. */
object NotificationDotState {
    val packages = MutableStateFlow<Set<String>>(emptySet())
    val connected = MutableStateFlow(false)
    fun isGranted(context: Context): Boolean =
        NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
    fun listenerComponent(context: Context): ComponentName =
        ComponentName(context, LauncherNotificationListener::class.java)
}

/**
 * Notification dots (GrapheneOS `pref_icon_badging`). Declared in the
 * :launcher manifest with BIND_NOTIFICATION_LISTENER_SERVICE. Dots appear
 * only after the user grants access in system Settings
 * (ACTION_NOTIFICATION_LISTENER_SETTINGS, opened from Home Settings);
 * without the grant this service never binds and no dot is drawn.
 * Semantics match stock: a dot while the package has any active
 * (non-ongoing-dismissed) notification; clearing the notification clears
 * the dot. This is a dot, not a count badge.
 */
class LauncherNotificationListener : NotificationListenerService() {
    override fun onListenerConnected() {
        NotificationDotState.connected.value = true
        refresh()
    }
    override fun onListenerDisconnected() {
        NotificationDotState.connected.value = false
        NotificationDotState.packages.value = emptySet()
    }
    override fun onNotificationPosted(sbn: StatusBarNotification?) { refresh() }
    override fun onNotificationRemoved(sbn: StatusBarNotification?) { refresh() }
    private fun refresh() {
        NotificationDotState.packages.value = runCatching {
            activeNotifications.orEmpty().map { it.packageName }.toSet()
        }.getOrDefault(emptySet())
    }
}
