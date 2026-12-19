package com.vayunmathur.library.wearlink.conduit

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WEAR_OPEN_ON_PHONE_PATH_SUFFIX
import com.vayunmathur.library.wearlink.WearLinkRole
import com.vayunmathur.library.wearlink.camera.WearCameraProtocol
import com.vayunmathur.library.wearlink.camera.WearOpKind
import com.vayunmathur.library.wearlink.camera.decodeWearCameraOp

/**
 * Contract for the watch "Open on phone" handoff.
 *
 * The watch side sends a conduit message on `/<appId>/open-on-phone`
 * (camera sends an `OPEN_ON_PHONE` op on `/camera/op` instead). A conduit
 * message alone cannot open a phone app: it is delivered only to a client
 * that is currently registered with the conduit, and a phone app registers
 * only while its process and sync are alive. The conduit host therefore
 * also fires this package-addressed, signature-permission broadcast at the
 * target app whenever such a request arrives for an app with no live
 * registration; each app's manifest `OpenOnPhoneReceiver` answers it by
 * launching its main activity, so no phone process needs to be running
 * first. A request that does reach a live registration is handled by that
 * app's sync listener and is never broadcast as well.
 */
object OpenOnPhoneContract {
    /** Broadcast the phone conduit host sends to the target phone app. */
    const val ACTION = "com.vayunmathur.watch.action.OPEN_ON_PHONE"

    /** Extra carrying the conduit appId being asked to open. */
    const val EXTRA_APP_ID = ConduitProtocol.KEY_APP_ID

    /** Extra carrying the requested entity id (empty when none). */
    const val EXTRA_ENTITY_ID = "wear_open_id"

    /** Signature permission guarding every open-on-phone receiver. */
    const val PERMISSION = ConduitProtocol.PERMISSION

    /**
     * Flags for the wake broadcast: without
     * `FLAG_INCLUDE_STOPPED_PACKAGES` the platform silently drops a
     * package-addressed broadcast to an app that has never been launched
     * since install (or was force-stopped) — exactly the state an
     * open-on-phone tap is meant to recover from.
     */
    fun broadcastFlags(): Int = Intent.FLAG_INCLUDE_STOPPED_PACKAGES

    /** Every conduit appId whose watch experience sends an open request. */
    val OPEN_APP_IDS: List<String> =
        listOf(
            "notes",
            "clock",
            "calendar",
            "weather",
            "music",
            "contacts",
            "findfamily",
            "todo",
            "communicate",
            "launcher",
            "appstore",
            "camera",
            "email",
            "securemail",
            "wallet",
        )

    /** True for the `/<appId>/open-on-phone` conduit message path. */
    fun isOpenOnPhonePath(path: String): Boolean = path.endsWith(WEAR_OPEN_ON_PHONE_PATH_SUFFIX)

    /** True for a camera op message carrying the open-on-phone handoff. */
    fun isCameraOpenOnPhone(
        path: String,
        body: ByteArray,
    ): Boolean =
        path == WearCameraProtocol.OP_PATH &&
            decodeWearCameraOp(body)?.kind == WearOpKind.OPEN_ON_PHONE

    /** True when a peer conduit message asks its app to open on the phone. */
    fun isOpenRequest(
        path: String,
        body: ByteArray,
    ): Boolean = isOpenOnPhonePath(path) || isCameraOpenOnPhone(path, body)

    /**
     * True when the conduit host itself should launch the target phone app.
     *
     * On Android 14+ target apps woken in the background have no BAL exemption
     * (`BAL_BLOCK`), whether stopped or cached; the phone Watch conduit host
     * holds `SYSTEM_ALERT_WINDOW` (`BAL_ALLOW_SAW_PERMISSION`) and launches
     * each app's exported `MainActivity` directly.
     */
    fun shouldLaunchFromHost(
        role: WearLinkRole,
        path: String,
        body: ByteArray,
    ): Boolean = role == WearLinkRole.PHONE && isOpenRequest(path, body)

    /** Default exported launcher activity class name for a merged app package. */
    fun defaultActivityClassName(targetPackage: String): String = "$targetPackage.MainActivity"

    /** Conduit appId a request path is addressed to. */
    fun appIdForPath(path: String): String = ConduitProtocol.routeKey(path)

    /** Entity id carried by a request (only the suffix path carries one). */
    fun entityIdFor(
        path: String,
        body: ByteArray,
    ): String = if (isOpenOnPhonePath(path)) body.decodeToString() else ""

    /**
     * Package the broadcast is addressed to: the package the app registered
     * from when known, else the `com.vayunmathur.<appId>` convention every
     * merged app follows.
     */
    fun targetPackage(
        appId: String,
        registeredPackages: Map<String, String>,
    ): String = registeredPackages[appId] ?: ConduitSync.defaultPackage(appId)

    /** True when [action]/[appId] ask [expectedAppId] to open. Pure: unit-tested. */
    fun shouldHandle(
        action: String?,
        appId: String?,
        expectedAppId: String,
    ): Boolean = action == ACTION && !appId.isNullOrEmpty() && appId == expectedAppId

    /**
     * Pure launch description for one open request. [flags] always carries
     * `FLAG_ACTIVITY_NEW_TASK` (the caller is a receiver/application
     * context, never an activity) plus clear-top/single-top so an app that
     * is already open is brought forward instead of duplicated.
     */
    fun launchSpec(
        activityClassName: String,
        entityId: String,
    ): LaunchSpec =
        LaunchSpec(
            activityClassName = activityClassName,
            flags =
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP,
            entityId = entityId,
        )

    /** Pure description of the activity launch for one open request. */
    data class LaunchSpec(
        val activityClassName: String,
        val flags: Int,
        val entityId: String,
    )
}

/** Fallback callback when the host lacks overlay permission to start an activity directly. */
typealias OpenOnPhoneFallback = (targetPackage: String, entityId: String, launchIntent: Intent) -> Boolean

/** Android launcher behind each app's open-on-phone receiver and sync handler. */
object OpenOnPhoneLauncher {
    /** Outcome of launching a target phone app from the phone Watch conduit host. */
    enum class HostLaunchResult {
        LAUNCHED,
        NOTIFIED,
        RESTRICTED,
        FAILED,
    }

    /** Build the launch intent for [activityClass] from a pure [OpenOnPhoneContract.LaunchSpec]. */
    fun buildIntent(
        context: Context,
        activityClass: Class<*>,
        entityId: String,
    ): Intent {
        val spec = OpenOnPhoneContract.launchSpec(activityClass.name, entityId)
        return Intent(context, activityClass).apply {
            flags = spec.flags
            putExtra(OpenOnPhoneContract.EXTRA_ENTITY_ID, spec.entityId)
        }
    }

    /**
     * Build the cross-package launch intent for [targetPackage]'s exported
     * `MainActivity`, falling back to its launcher activity if needed.
     */
    fun buildPackageIntent(
        context: Context,
        targetPackage: String,
        entityId: String,
    ): Intent {
        val activityClassName = OpenOnPhoneContract.defaultActivityClassName(targetPackage)
        val spec = OpenOnPhoneContract.launchSpec(activityClassName, entityId)
        val explicit =
            Intent().apply {
                component = ComponentName(targetPackage, spec.activityClassName)
                flags = spec.flags
                putExtra(OpenOnPhoneContract.EXTRA_ENTITY_ID, spec.entityId)
            }
        val pm = context.packageManager
        val resolved = runCatching { pm?.resolveActivity(explicit, 0) }.getOrNull()
        if (resolved != null) return explicit
        val fallback = runCatching { pm?.getLaunchIntentForPackage(targetPackage) }.getOrNull()
        return fallback?.apply {
            flags = spec.flags
            putExtra(OpenOnPhoneContract.EXTRA_ENTITY_ID, spec.entityId)
        } ?: explicit
    }

    /** True when this process holds `SYSTEM_ALERT_WINDOW` (`BAL_ALLOW_SAW_PERMISSION`). */
    fun canLaunchFromBackground(context: Context): Boolean =
        runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)

    /**
     * Launch [targetPackage] directly from the phone Watch conduit host.
     *
     * When the host holds `SYSTEM_ALERT_WINDOW`, `startActivity` succeeds under
     * `BAL_ALLOW_SAW_PERMISSION` even when [targetPackage] is stopped or cached.
     * Otherwise [onBackgroundRestricted] posts a tappable notification carrying
     * the same intent so the tap never drops silently under `BAL_BLOCK`.
     */
    fun launchFromHost(
        context: Context,
        targetPackage: String,
        entityId: String,
        onBackgroundRestricted: OpenOnPhoneFallback? = null,
        canLaunchBackground: (Context) -> Boolean = ::canLaunchFromBackground,
    ): HostLaunchResult {
        val activityClassName = OpenOnPhoneContract.defaultActivityClassName(targetPackage)
        val now = android.os.SystemClock.elapsedRealtime()
        if (!claimLaunch(activityClassName, entityId, now)) {
            return HostLaunchResult.LAUNCHED
        }
        val intent = buildPackageIntent(context, targetPackage, entityId)
        if (canLaunchBackground(context)) {
            if (startActivitySafely(context, intent, activityClassName)) {
                return HostLaunchResult.LAUNCHED
            }
            releaseLaunch(activityClassName, entityId, now)
            return HostLaunchResult.FAILED
        }
        if (onBackgroundRestricted?.invoke(targetPackage, entityId, intent) == true) {
            return HostLaunchResult.NOTIFIED
        }
        releaseLaunch(activityClassName, entityId, now)
        return HostLaunchResult.RESTRICTED
    }

    /**
     * Launch [activityClass] as a new task; false when the platform refuses.
     *
     * On Android 14+ creator and sender BAL modes must live on separate
     * [ActivityOptions] bundles (Android 15+ throws `IllegalArgumentException`
     * if the sender mode is present when creating a [PendingIntent]). Duplicate
     * taps/retransmits for the same activity+entity inside [DEDUPE_WINDOW_MS]
     * are suppressed.
     */
    fun launch(
        context: Context,
        activityClass: Class<*>,
        entityId: String,
    ): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        if (!claimLaunch(activityClass.name, entityId, now)) {
            return true
        }
        val intent = buildIntent(context, activityClass, entityId)
        val launched =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val sent =
                    try {
                        val creatorOptions =
                            ActivityOptions
                                .makeBasic()
                                .setPendingIntentCreatorBackgroundActivityStartMode(
                                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
                                )
                        val senderOptions =
                            ActivityOptions
                                .makeBasic()
                                .setPendingIntentBackgroundActivityStartMode(
                                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
                                )
                        val pending =
                            PendingIntent.getActivity(
                                context,
                                entityId.hashCode(),
                                intent,
                                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                                creatorOptions.toBundle(),
                            )
                        pending.send(senderOptions.toBundle())
                        true
                    } catch (expected: PendingIntent.CanceledException) {
                        safeStatus("PendingIntent open-on-phone canceled for ${activityClass.name}", expected)
                        false
                    } catch (expected: SecurityException) {
                        safeStatus("PendingIntent open-on-phone denied for ${activityClass.name}", expected)
                        false
                    } catch (expected: Exception) {
                        safeStatus("PendingIntent open-on-phone failed for ${activityClass.name}", expected)
                        false
                    }
                if (sent) true else startActivitySafely(context, intent, activityClass.name)
            } else {
                startActivitySafely(context, intent, activityClass.name)
            }
        if (!launched) {
            releaseLaunch(activityClass.name, entityId, now)
        }
        return launched
    }

    private fun startActivitySafely(
        context: Context,
        intent: Intent,
        activityClassName: String,
    ): Boolean =
        try {
            context.startActivity(intent)
            true
        } catch (expected: ActivityNotFoundException) {
            safeStatus("Activity not found for open-on-phone $activityClassName", expected)
            false
        } catch (expected: SecurityException) {
            safeStatus("Activity start denied for open-on-phone $activityClassName", expected)
            false
        } catch (expected: Exception) {
            safeStatus("Activity start failed for open-on-phone $activityClassName", expected)
            false
        }

    private fun safeStatus(
        message: String,
        tr: Throwable,
    ) {
        runCatching { Log.status(TAG, message, tr) }
    }

    private const val TAG = "OpenOnPhoneLauncher"

    /** Window in which a repeat launch for the same target is a duplicate. */
    const val DEDUPE_WINDOW_MS: Long = 2_000L

    private var lastLaunchKey: String? = null
    private var lastLaunchMillis: Long = 0L

    /** True (and recorded) when this launch may proceed; false for a duplicate. */
    @Synchronized
    fun claimLaunch(
        activityClassName: String,
        entityId: String,
        nowMillis: Long,
    ): Boolean {
        val key = "$activityClassName#$entityId"
        val duplicate =
            key == lastLaunchKey && nowMillis - lastLaunchMillis in 0..<DEDUPE_WINDOW_MS
        if (duplicate) return false
        lastLaunchKey = key
        lastLaunchMillis = nowMillis
        return true
    }

    /**
     * Undo a prior [claimLaunch] when the launch failed, so a prompt retry is
     * not suppressed by the dedupe window.
     */
    @Synchronized
    fun releaseLaunch(
        activityClassName: String,
        entityId: String,
        claimedAtMillis: Long,
    ) {
        val key = "$activityClassName#$entityId"
        if (lastLaunchKey == key && lastLaunchMillis == claimedAtMillis) {
            lastLaunchKey = null
            lastLaunchMillis = 0L
        }
    }
}
