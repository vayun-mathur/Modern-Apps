package com.vayunmathur.appstore.domain

import java.util.Locale

/**
 * Sensitivity tier for an Android manifest permission, ordered from most
 * sensitive to least sensitive so the detail page surfaces user-data access
 * first and groups harmless technical plumbing separately.
 */
enum class PermissionTier {
    /** Accesses personal data, hardware sensors, or privileged cross-app/system state. */
    USER_DATA,

    /** Uses network, notifications, background execution, or hardware without directly reading personal data. */
    CAPABILITY,

    /** Known technical plumbing that exposes no local user data. */
    NO_USER_DATA,

    /** Unrecognized app- or library-defined permission; never falsely labeled safe. */
    OTHER,
}

/**
 * Canonical classification of a manifest permission, independent of Android
 * resource IDs so `domain/` stays pure Kotlin and 100% JVM unit-testable.
 *
 * UI layers map each [PermissionKind] to localized title and description string
 * resources via `ui/PermissionLabels.kt`. [defaultTitle] provides deterministic
 * English sorting in pure domain code and tests.
 */
enum class PermissionKind(
    val tier: PermissionTier,
    val defaultTitle: String,
) {
    // ---- USER_DATA ----
    PRECISE_LOCATION(PermissionTier.USER_DATA, "Precise location"),
    APPROXIMATE_LOCATION(PermissionTier.USER_DATA, "Approximate location"),
    BACKGROUND_LOCATION(PermissionTier.USER_DATA, "Background location"),
    MEDIA_LOCATION(PermissionTier.USER_DATA, "Photo & video location"),
    CAMERA(PermissionTier.USER_DATA, "Camera"),
    MICROPHONE(PermissionTier.USER_DATA, "Microphone"),
    READ_CONTACTS(PermissionTier.USER_DATA, "Read contacts"),
    WRITE_CONTACTS(PermissionTier.USER_DATA, "Modify contacts"),
    ACCOUNTS(PermissionTier.USER_DATA, "Device accounts"),
    CALL_LOG(PermissionTier.USER_DATA, "Call history"),
    PHONE_STATE(PermissionTier.USER_DATA, "Phone status & number"),
    PHONE_CALLS(PermissionTier.USER_DATA, "Make & answer calls"),
    SMS(PermissionTier.USER_DATA, "Text messages (SMS/MMS)"),
    CALENDAR(PermissionTier.USER_DATA, "Calendar"),
    ALL_FILES_ACCESS(PermissionTier.USER_DATA, "All files access"),
    STORAGE(PermissionTier.USER_DATA, "Shared storage"),
    PHOTOS_AND_VIDEOS(PermissionTier.USER_DATA, "Photos & videos"),
    AUDIO_FILES(PermissionTier.USER_DATA, "Music & audio files"),
    BODY_SENSORS(PermissionTier.USER_DATA, "Body sensors"),
    ACTIVITY_RECOGNITION(PermissionTier.USER_DATA, "Physical activity"),
    HEALTH_DATA(PermissionTier.USER_DATA, "Health data"),
    NEARBY_SCAN(PermissionTier.USER_DATA, "Scan nearby devices"),
    QUERY_ALL_PACKAGES(PermissionTier.USER_DATA, "See all installed apps"),
    APP_USAGE_HISTORY(PermissionTier.USER_DATA, "App usage history"),
    DRAW_OVER_APPS(PermissionTier.USER_DATA, "Display over other apps"),
    INSTALL_APPS(PermissionTier.USER_DATA, "Install or remove apps"),
    ACCESSIBILITY_SERVICE(PermissionTier.USER_DATA, "Accessibility service"),
    NOTIFICATION_ACCESS(PermissionTier.USER_DATA, "Notification access"),
    DEVICE_ADMIN(PermissionTier.USER_DATA, "Device administrator"),
    MODIFY_SYSTEM_SETTINGS(PermissionTier.USER_DATA, "Modify system settings"),
    READ_SYSTEM_LOGS(PermissionTier.USER_DATA, "System logs"),
    ADVERTISING_ID(PermissionTier.USER_DATA, "Advertising ID"),

    // ---- CAPABILITY ----
    INTERNET(PermissionTier.CAPABILITY, "Internet access"),
    BLUETOOTH(PermissionTier.CAPABILITY, "Bluetooth"),
    NFC(PermissionTier.CAPABILITY, "NFC"),
    NOTIFICATIONS(PermissionTier.CAPABILITY, "Notifications"),
    CHANGE_NETWORK(PermissionTier.CAPABILITY, "Change network state"),
    VPN_SERVICE(PermissionTier.CAPABILITY, "VPN service"),
    FULL_SCREEN_INTENT(PermissionTier.CAPABILITY, "Full-screen alerts"),
    EXACT_ALARMS(PermissionTier.CAPABILITY, "Alarms & exact timers"),
    START_AT_BOOT(PermissionTier.CAPABILITY, "Run at startup"),
    FOREGROUND_SERVICE(PermissionTier.CAPABILITY, "Foreground service"),
    IGNORE_BATTERY_OPTIMIZATION(PermissionTier.CAPABILITY, "Ignore battery optimization"),
    AUDIO_SETTINGS(PermissionTier.CAPABILITY, "Audio settings"),
    SYNC_SETTINGS(PermissionTier.CAPABILITY, "Sync settings"),
    HOME_SHORTCUTS(PermissionTier.CAPABILITY, "Home screen shortcuts"),
    BIOMETRICS(PermissionTier.CAPABILITY, "Biometric unlock"),
    IN_APP_BILLING(PermissionTier.CAPABILITY, "In-app purchases"),

    // ---- NO_USER_DATA ----
    WAKE_LOCK(PermissionTier.NO_USER_DATA, "Keep device awake"),
    VIBRATE(PermissionTier.NO_USER_DATA, "Vibrate"),
    NETWORK_STATUS(PermissionTier.NO_USER_DATA, "Network status"),
    WIFI_STATUS(PermissionTier.NO_USER_DATA, "Wi-Fi status"),
    FLASHLIGHT(PermissionTier.NO_USER_DATA, "Flashlight"),
    WALLPAPER(PermissionTier.NO_USER_DATA, "Wallpaper"),
    TASK_MANAGEMENT(PermissionTier.NO_USER_DATA, "Window & status bar controls"),
    HIGH_RATE_SENSORS(PermissionTier.NO_USER_DATA, "High-rate motion sensors"),
    PLAY_LICENSE_CHECK(PermissionTier.NO_USER_DATA, "License verification"),
    ANDROIDX_INTERNAL_BROADCAST(PermissionTier.NO_USER_DATA, "Internal broadcast isolation"),
    PUSH_CHANNEL(PermissionTier.NO_USER_DATA, "Push notification channel"),
    INSTALL_REFERRER(PermissionTier.NO_USER_DATA, "Install referrer lookup"),

    // ---- OTHER ----
    CUSTOM(PermissionTier.OTHER, ""),
}

/** One classified manifest permission ready for display or grouping. */
data class ClassifiedPermission(
    val rawName: String,
    val shortName: String,
    val displayCode: String,
    val kind: PermissionKind,
    val defaultTitle: String,
) {
    /** Sensitivity tier derived from [kind]. */
    val tier: PermissionTier get() = kind.tier
}

/** One non-empty tier bucket of classified permissions, sorted by readable title. */
data class PermissionGroup(
    val tier: PermissionTier,
    val permissions: List<ClassifiedPermission>,
)

/**
 * Pure classifier, deduplicator, and sorter for Android manifest permissions.
 *
 * Only genuine `android.permission.*` (or bare constant) names match standard
 * Android entries; third-party permissions sharing a harmless suffix such as
 * `com.example.permission.VIBRATE` fall into [PermissionTier.OTHER] so unknown
 * permissions are never mislabeled as accessing no user data.
 */
object PermissionCatalog {
    private const val ANDROID_PERM_PREFIX = "android.permission."
    private const val ANDROID_HEALTH_PREFIX = "android.permission.health."
    private const val BARE_HEALTH_PREFIX = "health."
    private const val DYNAMIC_RECEIVER_SUFFIX = ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"
    private const val DYNAMIC_RECEIVER_BARE = "DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"
    private const val C2D_MESSAGE_SUFFIX = ".permission.C2D_MESSAGE"
    private const val FOREGROUND_SERVICE_NAME = "FOREGROUND_SERVICE"
    private const val FOREGROUND_SERVICE_PREFIX = "FOREGROUND_SERVICE_"

    /** Exact matches for known vendor / Play / GMS permissions (full FQN or bare constant). */
    private val VENDOR_PERMISSIONS: Map<String, PermissionKind> =
        mapOf(
            "com.google.android.gms.permission.AD_ID" to PermissionKind.ADVERTISING_ID,
            "AD_ID" to PermissionKind.ADVERTISING_ID,
            "com.android.vending.BILLING" to PermissionKind.IN_APP_BILLING,
            "BILLING" to PermissionKind.IN_APP_BILLING,
            "com.android.vending.CHECK_LICENSE" to PermissionKind.PLAY_LICENSE_CHECK,
            "CHECK_LICENSE" to PermissionKind.PLAY_LICENSE_CHECK,
            "com.google.android.c2dm.permission.RECEIVE" to PermissionKind.PUSH_CHANNEL,
            "com.google.android.finsky.permission.BIND_GET_INSTALL_REFERRER_SERVICE" to PermissionKind.INSTALL_REFERRER,
        )

    /** Standard `android.permission.<NAME>` lookup keyed by short constant name. */
    private val STANDARD_PERMISSIONS: Map<String, PermissionKind> =
        mapOf(
            // USER_DATA — Location
            "ACCESS_FINE_LOCATION" to PermissionKind.PRECISE_LOCATION,
            "ACCESS_COARSE_LOCATION" to PermissionKind.APPROXIMATE_LOCATION,
            "ACCESS_BACKGROUND_LOCATION" to PermissionKind.BACKGROUND_LOCATION,
            "ACCESS_MEDIA_LOCATION" to PermissionKind.MEDIA_LOCATION,
            // USER_DATA — Camera & Mic
            "CAMERA" to PermissionKind.CAMERA,
            "RECORD_AUDIO" to PermissionKind.MICROPHONE,
            // USER_DATA — Contacts, Accounts, Phone, SMS, Calendar
            "READ_CONTACTS" to PermissionKind.READ_CONTACTS,
            "WRITE_CONTACTS" to PermissionKind.WRITE_CONTACTS,
            "GET_ACCOUNTS" to PermissionKind.ACCOUNTS,
            "READ_CALL_LOG" to PermissionKind.CALL_LOG,
            "WRITE_CALL_LOG" to PermissionKind.CALL_LOG,
            "READ_PHONE_STATE" to PermissionKind.PHONE_STATE,
            "READ_PHONE_NUMBERS" to PermissionKind.PHONE_STATE,
            "CALL_PHONE" to PermissionKind.PHONE_CALLS,
            "ANSWER_PHONE_CALLS" to PermissionKind.PHONE_CALLS,
            "SEND_SMS" to PermissionKind.SMS,
            "READ_SMS" to PermissionKind.SMS,
            "RECEIVE_SMS" to PermissionKind.SMS,
            "RECEIVE_MMS" to PermissionKind.SMS,
            "READ_CALENDAR" to PermissionKind.CALENDAR,
            "WRITE_CALENDAR" to PermissionKind.CALENDAR,
            // USER_DATA — Files & Media
            "MANAGE_EXTERNAL_STORAGE" to PermissionKind.ALL_FILES_ACCESS,
            "READ_EXTERNAL_STORAGE" to PermissionKind.STORAGE,
            "WRITE_EXTERNAL_STORAGE" to PermissionKind.STORAGE,
            "READ_MEDIA_IMAGES" to PermissionKind.PHOTOS_AND_VIDEOS,
            "READ_MEDIA_VIDEO" to PermissionKind.PHOTOS_AND_VIDEOS,
            "READ_MEDIA_VISUAL_USER_SELECTED" to PermissionKind.PHOTOS_AND_VIDEOS,
            "READ_MEDIA_AUDIO" to PermissionKind.AUDIO_FILES,
            // USER_DATA — Health & Activity
            "BODY_SENSORS" to PermissionKind.BODY_SENSORS,
            "BODY_SENSORS_BACKGROUND" to PermissionKind.BODY_SENSORS,
            "ACTIVITY_RECOGNITION" to PermissionKind.ACTIVITY_RECOGNITION,
            // USER_DATA — Nearby / Cross-App / Privileged System
            "BLUETOOTH_SCAN" to PermissionKind.NEARBY_SCAN,
            "NEARBY_WIFI_DEVICES" to PermissionKind.NEARBY_SCAN,
            "QUERY_ALL_PACKAGES" to PermissionKind.QUERY_ALL_PACKAGES,
            "PACKAGE_USAGE_STATS" to PermissionKind.APP_USAGE_HISTORY,
            "SYSTEM_ALERT_WINDOW" to PermissionKind.DRAW_OVER_APPS,
            "REQUEST_INSTALL_PACKAGES" to PermissionKind.INSTALL_APPS,
            "REQUEST_DELETE_PACKAGES" to PermissionKind.INSTALL_APPS,
            "BIND_ACCESSIBILITY_SERVICE" to PermissionKind.ACCESSIBILITY_SERVICE,
            "BIND_NOTIFICATION_LISTENER_SERVICE" to PermissionKind.NOTIFICATION_ACCESS,
            "BIND_DEVICE_ADMIN" to PermissionKind.DEVICE_ADMIN,
            "WRITE_SETTINGS" to PermissionKind.MODIFY_SYSTEM_SETTINGS,
            "READ_LOGS" to PermissionKind.READ_SYSTEM_LOGS,
            // CAPABILITY
            "INTERNET" to PermissionKind.INTERNET,
            "BLUETOOTH" to PermissionKind.BLUETOOTH,
            "BLUETOOTH_ADMIN" to PermissionKind.BLUETOOTH,
            "BLUETOOTH_CONNECT" to PermissionKind.BLUETOOTH,
            "BLUETOOTH_ADVERTISE" to PermissionKind.BLUETOOTH,
            "NFC" to PermissionKind.NFC,
            "POST_NOTIFICATIONS" to PermissionKind.NOTIFICATIONS,
            "CHANGE_WIFI_STATE" to PermissionKind.CHANGE_NETWORK,
            "CHANGE_NETWORK_STATE" to PermissionKind.CHANGE_NETWORK,
            "CHANGE_WIFI_MULTICAST_STATE" to PermissionKind.CHANGE_NETWORK,
            "BIND_VPN_SERVICE" to PermissionKind.VPN_SERVICE,
            "USE_FULL_SCREEN_INTENT" to PermissionKind.FULL_SCREEN_INTENT,
            "SCHEDULE_EXACT_ALARM" to PermissionKind.EXACT_ALARMS,
            "USE_EXACT_ALARM" to PermissionKind.EXACT_ALARMS,
            "SET_ALARM" to PermissionKind.EXACT_ALARMS,
            "RECEIVE_BOOT_COMPLETED" to PermissionKind.START_AT_BOOT,
            "REQUEST_IGNORE_BATTERY_OPTIMIZATIONS" to PermissionKind.IGNORE_BATTERY_OPTIMIZATION,
            "MODIFY_AUDIO_SETTINGS" to PermissionKind.AUDIO_SETTINGS,
            "READ_SYNC_SETTINGS" to PermissionKind.SYNC_SETTINGS,
            "WRITE_SYNC_SETTINGS" to PermissionKind.SYNC_SETTINGS,
            "INSTALL_SHORTCUT" to PermissionKind.HOME_SHORTCUTS,
            "USE_BIOMETRIC" to PermissionKind.BIOMETRICS,
            "USE_FINGERPRINT" to PermissionKind.BIOMETRICS,
            // NO_USER_DATA
            "WAKE_LOCK" to PermissionKind.WAKE_LOCK,
            "VIBRATE" to PermissionKind.VIBRATE,
            "ACCESS_NETWORK_STATE" to PermissionKind.NETWORK_STATUS,
            "ACCESS_WIFI_STATE" to PermissionKind.WIFI_STATUS,
            "FLASHLIGHT" to PermissionKind.FLASHLIGHT,
            "SET_WALLPAPER" to PermissionKind.WALLPAPER,
            "SET_WALLPAPER_HINTS" to PermissionKind.WALLPAPER,
            "REORDER_TASKS" to PermissionKind.TASK_MANAGEMENT,
            "KILL_BACKGROUND_PROCESSES" to PermissionKind.TASK_MANAGEMENT,
            "EXPAND_STATUS_BAR" to PermissionKind.TASK_MANAGEMENT,
            "HIGH_SAMPLING_RATE_SENSORS" to PermissionKind.HIGH_RATE_SENSORS,
        )

    /** Classify one raw manifest permission string. */
    fun classify(rawPermission: String): ClassifiedPermission {
        val raw = rawPermission.trim()
        val shortName = raw.substringAfterLast('.')
        val kind = resolveKind(raw, shortName)
        val displayCode =
            when {
                raw.startsWith(ANDROID_PERM_PREFIX) -> raw.removePrefix(ANDROID_PERM_PREFIX)
                kind == PermissionKind.ANDROIDX_INTERNAL_BROADCAST -> shortName
                else -> raw
            }
        val title =
            if (kind == PermissionKind.CUSTOM) {
                humanizePermissionName(shortName.ifBlank { raw })
            } else {
                kind.defaultTitle
            }
        return ClassifiedPermission(
            rawName = raw,
            shortName = shortName,
            displayCode = displayCode,
            kind = kind,
            defaultTitle = title,
        )
    }

    /**
     * Deduplicate, classify, and sort raw manifest permissions:
     * `USER_DATA` → `CAPABILITY` → `NO_USER_DATA` → `OTHER`, sorted alphabetically
     * by readable title within each tier.
     */
    fun classifyAll(
        rawPermissions: Iterable<String>,
        titleFor: (ClassifiedPermission) -> String = { it.defaultTitle },
    ): List<ClassifiedPermission> {
        val unique =
            rawPermissions
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .map(::classify)
        return unique.sortedWith(
            compareBy<ClassifiedPermission> { it.tier.ordinal }
                .thenBy { titleFor(it).lowercase(Locale.ROOT) }
                .thenBy { it.displayCode.lowercase(Locale.ROOT) }
                .thenBy { it.rawName.lowercase(Locale.ROOT) },
        )
    }

    /** Group classified permissions into non-empty tier buckets in tier order. */
    fun groupByTier(
        rawPermissions: Iterable<String>,
        titleFor: (ClassifiedPermission) -> String = { it.defaultTitle },
    ): List<PermissionGroup> {
        val sorted = classifyAll(rawPermissions, titleFor)
        if (sorted.isEmpty()) return emptyList()
        val byTier = sorted.groupBy { it.tier }
        return PermissionTier.entries.mapNotNull { tier ->
            val entries = byTier[tier]
            if (entries.isNullOrEmpty()) null else PermissionGroup(tier, entries)
        }
    }

    /** Turn a constant like `CUSTOM_SYNC_DATA` into `"Custom sync data"`. */
    internal fun humanizePermissionName(shortName: String): String {
        val words =
            shortName
                .replace('_', ' ')
                .replace('-', ' ')
                .trim()
                .split(Regex("\\s+"))
                .filter { it.isNotEmpty() }
        if (words.isEmpty()) return shortName
        val joined = words.joinToString(" ") { it.lowercase(Locale.ROOT) }
        return joined.replaceFirstChar { ch ->
            if (ch.isLowerCase()) ch.titlecase(Locale.ROOT) else ch.toString()
        }
    }

    private fun resolveKind(
        raw: String,
        shortName: String,
    ): PermissionKind {
        VENDOR_PERMISSIONS[raw]?.let { return it }
        return when {
            raw.endsWith(DYNAMIC_RECEIVER_SUFFIX) || raw == DYNAMIC_RECEIVER_BARE ->
                PermissionKind.ANDROIDX_INTERNAL_BROADCAST
            raw.endsWith(C2D_MESSAGE_SUFFIX) -> PermissionKind.PUSH_CHANNEL
            raw.startsWith(ANDROID_HEALTH_PREFIX) || raw.startsWith(BARE_HEALTH_PREFIX) ->
                PermissionKind.HEALTH_DATA
            !(raw.startsWith(ANDROID_PERM_PREFIX) || '.' !in raw) -> PermissionKind.CUSTOM
            shortName == FOREGROUND_SERVICE_NAME || shortName.startsWith(FOREGROUND_SERVICE_PREFIX) ->
                PermissionKind.FOREGROUND_SERVICE
            else -> STANDARD_PERMISSIONS[shortName] ?: PermissionKind.CUSTOM
        }
    }
}
