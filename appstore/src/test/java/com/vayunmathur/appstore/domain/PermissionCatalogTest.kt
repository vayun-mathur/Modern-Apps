package com.vayunmathur.appstore.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pure JVM tests for [PermissionCatalog]: tier classification, pattern matching,
 * deduplication, ordering, and honest handling of unknown/third-party permissions.
 */
class PermissionCatalogTest {
    @Test
    fun `sensitive user-data permissions classify into USER_DATA`() {
        val expected =
            mapOf(
                "android.permission.ACCESS_FINE_LOCATION" to PermissionKind.PRECISE_LOCATION,
                "android.permission.ACCESS_COARSE_LOCATION" to PermissionKind.APPROXIMATE_LOCATION,
                "android.permission.ACCESS_BACKGROUND_LOCATION" to PermissionKind.BACKGROUND_LOCATION,
                "android.permission.ACCESS_MEDIA_LOCATION" to PermissionKind.MEDIA_LOCATION,
                "android.permission.CAMERA" to PermissionKind.CAMERA,
                "android.permission.RECORD_AUDIO" to PermissionKind.MICROPHONE,
                "android.permission.READ_CONTACTS" to PermissionKind.READ_CONTACTS,
                "android.permission.WRITE_CONTACTS" to PermissionKind.WRITE_CONTACTS,
                "android.permission.GET_ACCOUNTS" to PermissionKind.ACCOUNTS,
                "android.permission.READ_CALL_LOG" to PermissionKind.CALL_LOG,
                "android.permission.WRITE_CALL_LOG" to PermissionKind.CALL_LOG,
                "android.permission.READ_PHONE_STATE" to PermissionKind.PHONE_STATE,
                "android.permission.READ_PHONE_NUMBERS" to PermissionKind.PHONE_STATE,
                "android.permission.CALL_PHONE" to PermissionKind.PHONE_CALLS,
                "android.permission.ANSWER_PHONE_CALLS" to PermissionKind.PHONE_CALLS,
                "android.permission.SEND_SMS" to PermissionKind.SMS,
                "android.permission.READ_SMS" to PermissionKind.SMS,
                "android.permission.RECEIVE_SMS" to PermissionKind.SMS,
                "android.permission.RECEIVE_MMS" to PermissionKind.SMS,
                "android.permission.READ_CALENDAR" to PermissionKind.CALENDAR,
                "android.permission.WRITE_CALENDAR" to PermissionKind.CALENDAR,
                "android.permission.MANAGE_EXTERNAL_STORAGE" to PermissionKind.ALL_FILES_ACCESS,
                "android.permission.READ_EXTERNAL_STORAGE" to PermissionKind.STORAGE,
                "android.permission.WRITE_EXTERNAL_STORAGE" to PermissionKind.STORAGE,
                "android.permission.READ_MEDIA_IMAGES" to PermissionKind.PHOTOS_AND_VIDEOS,
                "android.permission.READ_MEDIA_VIDEO" to PermissionKind.PHOTOS_AND_VIDEOS,
                "android.permission.READ_MEDIA_VISUAL_USER_SELECTED" to PermissionKind.PHOTOS_AND_VIDEOS,
                "android.permission.READ_MEDIA_AUDIO" to PermissionKind.AUDIO_FILES,
                "android.permission.BODY_SENSORS" to PermissionKind.BODY_SENSORS,
                "android.permission.BODY_SENSORS_BACKGROUND" to PermissionKind.BODY_SENSORS,
                "android.permission.ACTIVITY_RECOGNITION" to PermissionKind.ACTIVITY_RECOGNITION,
                "android.permission.health.READ_STEPS" to PermissionKind.HEALTH_DATA,
                "health.READ_HEART_RATE" to PermissionKind.HEALTH_DATA,
                "android.permission.BLUETOOTH_SCAN" to PermissionKind.NEARBY_SCAN,
                "android.permission.NEARBY_WIFI_DEVICES" to PermissionKind.NEARBY_SCAN,
                "android.permission.QUERY_ALL_PACKAGES" to PermissionKind.QUERY_ALL_PACKAGES,
                "android.permission.PACKAGE_USAGE_STATS" to PermissionKind.APP_USAGE_HISTORY,
                "android.permission.SYSTEM_ALERT_WINDOW" to PermissionKind.DRAW_OVER_APPS,
                "android.permission.REQUEST_INSTALL_PACKAGES" to PermissionKind.INSTALL_APPS,
                "android.permission.REQUEST_DELETE_PACKAGES" to PermissionKind.INSTALL_APPS,
                "android.permission.BIND_ACCESSIBILITY_SERVICE" to PermissionKind.ACCESSIBILITY_SERVICE,
                "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE" to PermissionKind.NOTIFICATION_ACCESS,
                "android.permission.BIND_DEVICE_ADMIN" to PermissionKind.DEVICE_ADMIN,
                "android.permission.WRITE_SETTINGS" to PermissionKind.MODIFY_SYSTEM_SETTINGS,
                "android.permission.READ_LOGS" to PermissionKind.READ_SYSTEM_LOGS,
                "com.google.android.gms.permission.AD_ID" to PermissionKind.ADVERTISING_ID,
            )
        for ((raw, kind) in expected) {
            val classified = PermissionCatalog.classify(raw)
            assertEquals(kind, classified.kind, "wrong kind for $raw")
            assertEquals(PermissionTier.USER_DATA, classified.tier, "wrong tier for $raw")
        }
    }

    @Test
    fun `device and network permissions classify into CAPABILITY including foreground service variants`() {
        val expected =
            mapOf(
                "android.permission.INTERNET" to PermissionKind.INTERNET,
                "android.permission.BLUETOOTH" to PermissionKind.BLUETOOTH,
                "android.permission.BLUETOOTH_ADMIN" to PermissionKind.BLUETOOTH,
                "android.permission.BLUETOOTH_CONNECT" to PermissionKind.BLUETOOTH,
                "android.permission.BLUETOOTH_ADVERTISE" to PermissionKind.BLUETOOTH,
                "android.permission.NFC" to PermissionKind.NFC,
                "android.permission.POST_NOTIFICATIONS" to PermissionKind.NOTIFICATIONS,
                "android.permission.CHANGE_WIFI_STATE" to PermissionKind.CHANGE_NETWORK,
                "android.permission.CHANGE_NETWORK_STATE" to PermissionKind.CHANGE_NETWORK,
                "android.permission.CHANGE_WIFI_MULTICAST_STATE" to PermissionKind.CHANGE_NETWORK,
                "android.permission.BIND_VPN_SERVICE" to PermissionKind.VPN_SERVICE,
                "android.permission.USE_FULL_SCREEN_INTENT" to PermissionKind.FULL_SCREEN_INTENT,
                "android.permission.SCHEDULE_EXACT_ALARM" to PermissionKind.EXACT_ALARMS,
                "android.permission.USE_EXACT_ALARM" to PermissionKind.EXACT_ALARMS,
                "android.permission.SET_ALARM" to PermissionKind.EXACT_ALARMS,
                "android.permission.RECEIVE_BOOT_COMPLETED" to PermissionKind.START_AT_BOOT,
                "android.permission.FOREGROUND_SERVICE" to PermissionKind.FOREGROUND_SERVICE,
                "android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK" to PermissionKind.FOREGROUND_SERVICE,
                "android.permission.FOREGROUND_SERVICE_DATA_SYNC" to PermissionKind.FOREGROUND_SERVICE,
                "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS" to PermissionKind.IGNORE_BATTERY_OPTIMIZATION,
                "android.permission.MODIFY_AUDIO_SETTINGS" to PermissionKind.AUDIO_SETTINGS,
                "android.permission.READ_SYNC_SETTINGS" to PermissionKind.SYNC_SETTINGS,
                "android.permission.WRITE_SYNC_SETTINGS" to PermissionKind.SYNC_SETTINGS,
                "android.permission.INSTALL_SHORTCUT" to PermissionKind.HOME_SHORTCUTS,
                "android.permission.USE_BIOMETRIC" to PermissionKind.BIOMETRICS,
                "android.permission.USE_FINGERPRINT" to PermissionKind.BIOMETRICS,
                "com.android.vending.BILLING" to PermissionKind.IN_APP_BILLING,
            )
        for ((raw, kind) in expected) {
            val classified = PermissionCatalog.classify(raw)
            assertEquals(kind, classified.kind, "wrong kind for $raw")
            assertEquals(PermissionTier.CAPABILITY, classified.tier, "wrong tier for $raw")
        }
    }

    @Test
    fun `known technical plumbing permissions classify into NO_USER_DATA`() {
        val expected =
            mapOf(
                "android.permission.WAKE_LOCK" to PermissionKind.WAKE_LOCK,
                "android.permission.VIBRATE" to PermissionKind.VIBRATE,
                "android.permission.ACCESS_NETWORK_STATE" to PermissionKind.NETWORK_STATUS,
                "android.permission.ACCESS_WIFI_STATE" to PermissionKind.WIFI_STATUS,
                "android.permission.FLASHLIGHT" to PermissionKind.FLASHLIGHT,
                "android.permission.SET_WALLPAPER" to PermissionKind.WALLPAPER,
                "android.permission.SET_WALLPAPER_HINTS" to PermissionKind.WALLPAPER,
                "android.permission.REORDER_TASKS" to PermissionKind.TASK_MANAGEMENT,
                "android.permission.KILL_BACKGROUND_PROCESSES" to PermissionKind.TASK_MANAGEMENT,
                "android.permission.EXPAND_STATUS_BAR" to PermissionKind.TASK_MANAGEMENT,
                "android.permission.HIGH_SAMPLING_RATE_SENSORS" to PermissionKind.HIGH_RATE_SENSORS,
                "com.android.vending.CHECK_LICENSE" to PermissionKind.PLAY_LICENSE_CHECK,
                "com.vayunmathur.notes.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION" to
                    PermissionKind.ANDROIDX_INTERNAL_BROADCAST,
                "com.google.android.c2dm.permission.RECEIVE" to PermissionKind.PUSH_CHANNEL,
                "org.example.app.permission.C2D_MESSAGE" to PermissionKind.PUSH_CHANNEL,
                "com.google.android.finsky.permission.BIND_GET_INSTALL_REFERRER_SERVICE" to
                    PermissionKind.INSTALL_REFERRER,
            )
        for ((raw, kind) in expected) {
            val classified = PermissionCatalog.classify(raw)
            assertEquals(kind, classified.kind, "wrong kind for $raw")
            assertEquals(PermissionTier.NO_USER_DATA, classified.tier, "wrong tier for $raw")
        }
    }

    @Test
    fun `unknown and lookalike third-party permissions never claim NO_USER_DATA`() {
        val unknown =
            listOf(
                "com.acme.wallet.permission.PRIVATE_VAULT",
                "com.evil.app.permission.VIBRATE",
                "com.evil.app.permission.WAKE_LOCK",
                "com.evil.app.permission.FOREGROUND_SERVICE_CUSTOM",
                "org.vendor.SOMETHING_UNRECOGNIZED",
            )
        for (raw in unknown) {
            val classified = PermissionCatalog.classify(raw)
            assertEquals(PermissionKind.CUSTOM, classified.kind, "expected CUSTOM for $raw")
            assertEquals(PermissionTier.OTHER, classified.tier, "expected OTHER for $raw")
            assertEquals(raw, classified.displayCode)
        }
    }

    @Test
    fun `display codes drop android prefix and package prefix for AndroidX dynamic receiver`() {
        assertEquals(
            "ACCESS_FINE_LOCATION",
            PermissionCatalog.classify("android.permission.ACCESS_FINE_LOCATION").displayCode,
        )
        assertEquals(
            "health.READ_STEPS",
            PermissionCatalog.classify("android.permission.health.READ_STEPS").displayCode,
        )
        assertEquals(
            "DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
            PermissionCatalog.classify("com.example.foo.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION").displayCode,
        )
        assertEquals(
            "com.android.vending.BILLING",
            PermissionCatalog.classify("com.android.vending.BILLING").displayCode,
        )
    }

    @Test
    fun `classifyAll deduplicates trims drops blanks and sorts by tier then title`() {
        val input =
            listOf(
                "",
                "   ",
                "com.example.app.permission.ZEBRA_SYNC",
                "android.permission.WAKE_LOCK",
                "android.permission.INTERNET",
                "android.permission.RECORD_AUDIO",
                " android.permission.CAMERA ",
                "android.permission.CAMERA",
                "android.permission.ACCESS_NETWORK_STATE",
                "android.permission.POST_NOTIFICATIONS",
                "com.example.app.permission.ALPHA_SYNC",
            )

        val groups = PermissionCatalog.groupByTier(input)
        assertEquals(
            listOf(
                PermissionTier.USER_DATA,
                PermissionTier.CAPABILITY,
                PermissionTier.NO_USER_DATA,
                PermissionTier.OTHER,
            ),
            groups.map { it.tier },
        )
        assertEquals(
            listOf("Camera", "Microphone"),
            groups[0].permissions.map { it.defaultTitle },
        )
        assertEquals(
            listOf("Internet access", "Notifications"),
            groups[1].permissions.map { it.defaultTitle },
        )
        assertEquals(
            listOf("Keep device awake", "Network status"),
            groups[2].permissions.map { it.defaultTitle },
        )
        assertEquals(
            listOf("Alpha sync", "Zebra sync"),
            groups[3].permissions.map { it.defaultTitle },
        )
    }

    @Test
    fun `groupByTier omits empty tiers and returns empty list for empty input`() {
        assertTrue(PermissionCatalog.groupByTier(emptyList()).isEmpty())
        assertTrue(PermissionCatalog.groupByTier(listOf("", "  ")).isEmpty())

        val groups = PermissionCatalog.groupByTier(listOf("android.permission.VIBRATE"))
        assertEquals(listOf(PermissionTier.NO_USER_DATA), groups.map { it.tier })
    }

    @Test
    fun `humanizePermissionName formats snake and kebab constants cleanly`() {
        assertEquals("Custom sync data", PermissionCatalog.humanizePermissionName("CUSTOM_SYNC_DATA"))
        assertEquals("Read widget", PermissionCatalog.humanizePermissionName("read-widget"))
    }
}
