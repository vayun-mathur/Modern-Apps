@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.vayunmathur.web.platform

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.ensureNotificationChannel
import com.vayunmathur.web.MainActivity
import com.vayunmathur.web.R
import com.vayunmathur.web.data.SitePermission
import com.vayunmathur.web.data.WebRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.uuid.Uuid

private const val TAG = "WebNotificationsBridge"
private const val CHANNEL_WEB_NOTIFICATIONS = "web_notifications"
private const val EXTRA_NOTIF_CLIENT_ID = "com.vayunmathur.web.NOTIF_CLIENT_ID"

/** Storage seam for per-origin Web Notifications permission (backed by Room [SitePermission]). */
internal interface WebNotificationPermissionStore {
    suspend fun getDecision(origin: String): Boolean?
    suspend fun setDecision(origin: String, allowed: Boolean)
}

/** Default Room-backed store reusing [SitePermission.notificationsAllowed] so Site Data shows & revokes it. */
internal class RoomNotificationPermissionStore(context: Context) : WebNotificationPermissionStore {
    private val appContext = context.applicationContext

    override suspend fun getDecision(origin: String): Boolean? =
        runCatching { WebRepository.get(appContext).permissions.byOrigin(origin)?.notificationsAllowed }
            .getOrNull()

    override suspend fun setDecision(origin: String, allowed: Boolean) {
        runCatching {
            val store = WebRepository.get(appContext).permissions
            val existing = store.byOrigin(origin) ?: SitePermission(origin = origin)
            store.upsert(existing.copy(notificationsAllowed = allowed, updatedAt = System.currentTimeMillis()))
        }.onFailure { Log.error(TAG, "Failed to persist notification permission", it) }
    }
}

/** Poster seam for Android notifications (swappable in JVM tests). */
internal interface WebNotificationPoster {
    fun post(
        androidId: Int,
        title: String,
        body: String,
        subText: String,
        silent: Boolean,
        badgeCount: Int?,
        contentIntent: PendingIntent?,
        deleteIntent: PendingIntent?,
    )
    fun cancel(androidId: Int)
}

/** Real Android notification poster on the dedicated `"Web notifications"` channel. */
internal class AndroidWebNotificationPoster(private val context: Context) : WebNotificationPoster {
    private val appContext = context.applicationContext

    @SuppressLint("MissingPermission")
    override fun post(
        androidId: Int,
        title: String,
        body: String,
        subText: String,
        silent: Boolean,
        badgeCount: Int?,
        contentIntent: PendingIntent?,
        deleteIntent: PendingIntent?,
    ) {
        appContext.ensureNotificationChannel(
            id = CHANNEL_WEB_NOTIFICATIONS,
            name = appContext.getString(R.string.web_notifications_channel),
            importance = NotificationManager.IMPORTANCE_DEFAULT,
        )
        val builder = NotificationCompat.Builder(appContext, CHANNEL_WEB_NOTIFICATIONS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setSubText(subText)
            .setAutoCancel(true)
            .setSilent(silent)
        if (badgeCount != null && badgeCount > 0) builder.setNumber(badgeCount)
        if (contentIntent != null) builder.setContentIntent(contentIntent)
        if (deleteIntent != null) builder.setDeleteIntent(deleteIntent)
        runCatching {
            NotificationManagerCompat.from(appContext).notify(androidId, builder.build())
        }.onFailure { Log.status(TAG, "Failed to post web notification", it) }
    }

    override fun cancel(androidId: Int) {
        runCatching { NotificationManagerCompat.from(appContext).cancel(androidId) }
    }
}

/**
 * Per-WebView Web Notifications (`window.Notification`) + App Badging (`navigator.setAppBadge`)
 * manager with per-origin permission persistence, Android 13+ `POST_NOTIFICATIONS` checks,
 * click-to-focus intents, and `onclick`/`onclose` callbacks.
 */
internal class WebNotificationsBridge(
    context: Context,
    private val isPrivate: Boolean,
    private val isPwa: Boolean = false,
    private val permissionStore: WebNotificationPermissionStore = RoomNotificationPermissionStore(context),
    private val poster: WebNotificationPoster = AndroidWebNotificationPoster(context),
    private val onConsentPrompt: (WebApiConsentPrompt?) -> Unit = {},
    private val requestOsNotificationPermission: suspend () -> Boolean = { true },
    private val onNotificationEvent: (clientId: String, event: String) -> Unit = { _, _ -> },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val appContext = context.applicationContext
    private val sessionId = Uuid.random().toString()
    private val clickAction = "${appContext.packageName}.WEB_NOTIF_CLICK.$sessionId"
    private val dismissAction = "${appContext.packageName}.WEB_NOTIF_DISMISS.$sessionId"

    private val idGen = AtomicInteger(50_000)
    private val activeByClientId = ConcurrentHashMap<String, Int>()
    private val activeByOriginTag = ConcurrentHashMap<String, Pair<String, Int>>()
    private val badgesByOrigin = ConcurrentHashMap<String, Int>()
    private var receiverRegistered = false
    private var activeConsent: CompletableDeferred<Boolean>? = null

    private val notifReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            val clientId = intent.getStringExtra(EXTRA_NOTIF_CLIENT_ID) ?: return
            when (intent.action) {
                clickAction -> {
                    activeByClientId.remove(clientId)
                    bringAppToForeground()
                    onNotificationEvent(clientId, "click")
                }
                dismissAction -> {
                    activeByClientId.remove(clientId)
                    onNotificationEvent(clientId, "close")
                }
            }
        }
    }

    fun registerReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(clickAction)
            addAction(dismissAction)
        }
        runCatching {
            ContextCompat.registerReceiver(appContext, notifReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            receiverRegistered = true
        }.onFailure { Log.status(TAG, "Failed to register web notification receiver", it) }
    }

    fun dispose() {
        activeConsent?.complete(false)
        activeConsent = null
        onConsentPrompt(null)
        if (receiverRegistered) {
            receiverRegistered = false
            runCatching { appContext.unregisterReceiver(notifReceiver) }
        }
    }

    suspend fun getPermissionState(origin: String): String {
        if (isPrivate) return "denied"
        val saved = withContext(ioDispatcher) { permissionStore.getDecision(origin) }
        return when (saved) {
            true -> if (hasOsPostNotificationsPermission()) "granted" else "default"
            false -> "denied"
            null -> "default"
        }
    }

    suspend fun requestPermission(origin: String): String {
        if (isPrivate) return "denied"
        val saved = withContext(ioDispatcher) { permissionStore.getDecision(origin) }
        if (saved == false) return "denied"
        if (saved == true) {
            if (hasOsPostNotificationsPermission()) return "granted"
            val osGranted = requestOsNotificationPermission()
            return if (osGranted) "granted" else "denied"
        }

        activeConsent?.complete(false)
        val def = CompletableDeferred<Boolean>()
        activeConsent = def
        onConsentPrompt(
            WebApiConsentPrompt(
                kind = WebApiConsentKind.NOTIFICATIONS,
                origin = origin,
                host = BrowserUtils.hostFromUrl(origin).ifBlank { origin },
                onAllow = { def.complete(true) },
                onDeny = { def.complete(false) },
            ),
        )
        val userAllowed = try {
            def.await()
        } finally {
            if (activeConsent === def) {
                activeConsent = null
                onConsentPrompt(null)
            }
        }
        if (!userAllowed) {
            withContext(ioDispatcher) { permissionStore.setDecision(origin, false) }
            return "denied"
        }
        val osGranted = if (hasOsPostNotificationsPermission()) true else requestOsNotificationPermission()
        withContext(ioDispatcher) { permissionStore.setDecision(origin, osGranted) }
        return if (osGranted) "granted" else "denied"
    }

    suspend fun showNotification(
        origin: String,
        clientId: String,
        title: String,
        body: String,
        tag: String,
        silent: Boolean,
    ) {
        val state = getPermissionState(origin)
        if (state != "granted") {
            throw WebUsbException("NotAllowedError", "Notifications permission not granted")
        }
        val tagKey = if (tag.isNotEmpty()) "$origin|$tag" else null
        val androidId = if (tagKey != null) {
            val prev = activeByOriginTag[tagKey]
            if (prev != null) {
                activeByClientId.remove(prev.first)
                prev.second
            } else {
                idGen.getAndIncrement()
            }
        } else {
            idGen.getAndIncrement()
        }
        activeByClientId[clientId] = androidId
        if (tagKey != null) activeByOriginTag[tagKey] = clientId to androidId

        val clickPi = PendingIntent.getBroadcast(
            appContext,
            androidId * 2,
            Intent(clickAction).setPackage(appContext.packageName).putExtra(EXTRA_NOTIF_CLIENT_ID, clientId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val deletePi = PendingIntent.getBroadcast(
            appContext,
            androidId * 2 + 1,
            Intent(dismissAction).setPackage(appContext.packageName).putExtra(EXTRA_NOTIF_CLIENT_ID, clientId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val host = BrowserUtils.hostFromUrl(origin).ifBlank { origin }
        poster.post(
            androidId = androidId,
            title = title,
            body = body,
            subText = host,
            silent = silent,
            badgeCount = badgesByOrigin[origin],
            contentIntent = clickPi,
            deleteIntent = deletePi,
        )
    }

    fun closeNotification(clientId: String) {
        val androidId = activeByClientId.remove(clientId) ?: return
        activeByOriginTag.entries.removeIf { it.value.first == clientId }
        poster.cancel(androidId)
        onNotificationEvent(clientId, "close")
    }

    /** W3C Badging API: records badge count for [origin] (`null` = flag-only badge `1`). */
    fun setAppBadge(origin: String, count: Int?) {
        if (count != null && count < 0) {
            throw WebUsbException("TypeError", "Badge count must be non-negative")
        }
        val effective = count ?: 1
        if (effective == 0) {
            badgesByOrigin.remove(origin)
        } else {
            badgesByOrigin[origin] = effective
        }
    }

    fun clearAppBadge(origin: String) {
        badgesByOrigin.remove(origin)
    }

    internal fun badgeCountFor(origin: String): Int = badgesByOrigin[origin] ?: 0

    private fun hasOsPostNotificationsPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun bringAppToForeground() {
        val targetClass = if (isPwa) PwaActivity::class.java else MainActivity::class.java
        val launch = Intent(appContext, targetClass).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        }
        runCatching { appContext.startActivity(launch) }
    }
}
