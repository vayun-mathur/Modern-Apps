package com.vayunmathur.watch.service

import android.service.notification.NotificationListenerService

/**
 * Notification-listener grant holder for media controls.
 *
 * The service itself does not read notifications: its granted component
 * is what makes [MediaSessionBridge] a valid
 * `MediaSessionManager.getActiveSessions(listener)` caller. The user
 * grants it from the phone UI via the system notification-access
 * settings trampoline; there is no privileged shortcut.
 */
class MediaNotificationListenerService : NotificationListenerService() {
    override fun onListenerConnected() {
        MediaSessionBridge.start(applicationContext)
    }

    override fun onListenerDisconnected() {
        MediaSessionBridge.refresh()
    }

    override fun onDestroy() {
        MediaSessionBridge.refresh()
        super.onDestroy()
    }
}
