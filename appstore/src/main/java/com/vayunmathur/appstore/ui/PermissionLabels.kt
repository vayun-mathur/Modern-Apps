package com.vayunmathur.appstore.ui

import androidx.annotation.StringRes
import com.vayunmathur.appstore.R
import com.vayunmathur.appstore.domain.PermissionKind
import com.vayunmathur.appstore.domain.PermissionTier

/** Resource IDs for a classified permission's localized title and description. */
internal data class PermissionLabelRes(
    @param:StringRes val titleRes: Int?,
    @param:StringRes val descriptionRes: Int,
)

/** Localized sensitivity pill label for a [PermissionTier]. */
@StringRes
internal fun PermissionTier.labelRes(): Int =
    when (this) {
        PermissionTier.USER_DATA -> R.string.perm_tier_user_data
        PermissionTier.CAPABILITY -> R.string.perm_tier_capability
        PermissionTier.NO_USER_DATA -> R.string.perm_tier_no_user_data
        PermissionTier.OTHER -> R.string.perm_tier_other
    }

/** Localized title (null for [PermissionKind.CUSTOM], which uses its humanized name) and description. */
internal fun PermissionKind.labelRes(): PermissionLabelRes =
    when (this) {
        PermissionKind.PRECISE_LOCATION ->
            PermissionLabelRes(R.string.perm_precise_location_title, R.string.perm_precise_location_desc)
        PermissionKind.APPROXIMATE_LOCATION ->
            PermissionLabelRes(R.string.perm_approximate_location_title, R.string.perm_approximate_location_desc)
        PermissionKind.BACKGROUND_LOCATION ->
            PermissionLabelRes(R.string.perm_background_location_title, R.string.perm_background_location_desc)
        PermissionKind.MEDIA_LOCATION ->
            PermissionLabelRes(R.string.perm_media_location_title, R.string.perm_media_location_desc)
        PermissionKind.CAMERA ->
            PermissionLabelRes(R.string.perm_camera_title, R.string.perm_camera_desc)
        PermissionKind.MICROPHONE ->
            PermissionLabelRes(R.string.perm_microphone_title, R.string.perm_microphone_desc)
        PermissionKind.READ_CONTACTS ->
            PermissionLabelRes(R.string.perm_read_contacts_title, R.string.perm_read_contacts_desc)
        PermissionKind.WRITE_CONTACTS ->
            PermissionLabelRes(R.string.perm_write_contacts_title, R.string.perm_write_contacts_desc)
        PermissionKind.ACCOUNTS ->
            PermissionLabelRes(R.string.perm_accounts_title, R.string.perm_accounts_desc)
        PermissionKind.CALL_LOG ->
            PermissionLabelRes(R.string.perm_call_log_title, R.string.perm_call_log_desc)
        PermissionKind.PHONE_STATE ->
            PermissionLabelRes(R.string.perm_phone_state_title, R.string.perm_phone_state_desc)
        PermissionKind.PHONE_CALLS ->
            PermissionLabelRes(R.string.perm_phone_calls_title, R.string.perm_phone_calls_desc)
        PermissionKind.SMS ->
            PermissionLabelRes(R.string.perm_sms_title, R.string.perm_sms_desc)
        PermissionKind.CALENDAR ->
            PermissionLabelRes(R.string.perm_calendar_title, R.string.perm_calendar_desc)
        PermissionKind.ALL_FILES_ACCESS ->
            PermissionLabelRes(R.string.perm_all_files_title, R.string.perm_all_files_desc)
        PermissionKind.STORAGE ->
            PermissionLabelRes(R.string.perm_storage_title, R.string.perm_storage_desc)
        PermissionKind.PHOTOS_AND_VIDEOS ->
            PermissionLabelRes(R.string.perm_photos_videos_title, R.string.perm_photos_videos_desc)
        PermissionKind.AUDIO_FILES ->
            PermissionLabelRes(R.string.perm_audio_files_title, R.string.perm_audio_files_desc)
        PermissionKind.BODY_SENSORS ->
            PermissionLabelRes(R.string.perm_body_sensors_title, R.string.perm_body_sensors_desc)
        PermissionKind.ACTIVITY_RECOGNITION ->
            PermissionLabelRes(R.string.perm_activity_recognition_title, R.string.perm_activity_recognition_desc)
        PermissionKind.HEALTH_DATA ->
            PermissionLabelRes(R.string.perm_health_data_title, R.string.perm_health_data_desc)
        PermissionKind.NEARBY_SCAN ->
            PermissionLabelRes(R.string.perm_nearby_scan_title, R.string.perm_nearby_scan_desc)
        PermissionKind.QUERY_ALL_PACKAGES ->
            PermissionLabelRes(R.string.perm_query_all_packages_title, R.string.perm_query_all_packages_desc)
        PermissionKind.APP_USAGE_HISTORY ->
            PermissionLabelRes(R.string.perm_app_usage_title, R.string.perm_app_usage_desc)
        PermissionKind.DRAW_OVER_APPS ->
            PermissionLabelRes(R.string.perm_draw_over_apps_title, R.string.perm_draw_over_apps_desc)
        PermissionKind.INSTALL_APPS ->
            PermissionLabelRes(R.string.perm_install_apps_title, R.string.perm_install_apps_desc)
        PermissionKind.ACCESSIBILITY_SERVICE ->
            PermissionLabelRes(R.string.perm_accessibility_title, R.string.perm_accessibility_desc)
        PermissionKind.NOTIFICATION_ACCESS ->
            PermissionLabelRes(R.string.perm_notification_access_title, R.string.perm_notification_access_desc)
        PermissionKind.DEVICE_ADMIN ->
            PermissionLabelRes(R.string.perm_device_admin_title, R.string.perm_device_admin_desc)
        PermissionKind.MODIFY_SYSTEM_SETTINGS ->
            PermissionLabelRes(R.string.perm_modify_settings_title, R.string.perm_modify_settings_desc)
        PermissionKind.READ_SYSTEM_LOGS ->
            PermissionLabelRes(R.string.perm_read_logs_title, R.string.perm_read_logs_desc)
        PermissionKind.ADVERTISING_ID ->
            PermissionLabelRes(R.string.perm_ad_id_title, R.string.perm_ad_id_desc)
        PermissionKind.INTERNET ->
            PermissionLabelRes(R.string.perm_internet_title, R.string.perm_internet_desc)
        PermissionKind.BLUETOOTH ->
            PermissionLabelRes(R.string.perm_bluetooth_title, R.string.perm_bluetooth_desc)
        PermissionKind.NFC ->
            PermissionLabelRes(R.string.perm_nfc_title, R.string.perm_nfc_desc)
        PermissionKind.NOTIFICATIONS ->
            PermissionLabelRes(R.string.perm_notifications_title, R.string.perm_notifications_desc)
        PermissionKind.CHANGE_NETWORK ->
            PermissionLabelRes(R.string.perm_change_network_title, R.string.perm_change_network_desc)
        PermissionKind.VPN_SERVICE ->
            PermissionLabelRes(R.string.perm_vpn_title, R.string.perm_vpn_desc)
        PermissionKind.FULL_SCREEN_INTENT ->
            PermissionLabelRes(R.string.perm_full_screen_intent_title, R.string.perm_full_screen_intent_desc)
        PermissionKind.EXACT_ALARMS ->
            PermissionLabelRes(R.string.perm_exact_alarms_title, R.string.perm_exact_alarms_desc)
        PermissionKind.START_AT_BOOT ->
            PermissionLabelRes(R.string.perm_start_at_boot_title, R.string.perm_start_at_boot_desc)
        PermissionKind.FOREGROUND_SERVICE ->
            PermissionLabelRes(R.string.perm_foreground_service_title, R.string.perm_foreground_service_desc)
        PermissionKind.IGNORE_BATTERY_OPTIMIZATION ->
            PermissionLabelRes(R.string.perm_ignore_battery_title, R.string.perm_ignore_battery_desc)
        PermissionKind.AUDIO_SETTINGS ->
            PermissionLabelRes(R.string.perm_audio_settings_title, R.string.perm_audio_settings_desc)
        PermissionKind.SYNC_SETTINGS ->
            PermissionLabelRes(R.string.perm_sync_settings_title, R.string.perm_sync_settings_desc)
        PermissionKind.HOME_SHORTCUTS ->
            PermissionLabelRes(R.string.perm_home_shortcuts_title, R.string.perm_home_shortcuts_desc)
        PermissionKind.BIOMETRICS ->
            PermissionLabelRes(R.string.perm_biometrics_title, R.string.perm_biometrics_desc)
        PermissionKind.IN_APP_BILLING ->
            PermissionLabelRes(R.string.perm_billing_title, R.string.perm_billing_desc)
        PermissionKind.WAKE_LOCK ->
            PermissionLabelRes(R.string.perm_wake_lock_title, R.string.perm_wake_lock_desc)
        PermissionKind.VIBRATE ->
            PermissionLabelRes(R.string.perm_vibrate_title, R.string.perm_vibrate_desc)
        PermissionKind.NETWORK_STATUS ->
            PermissionLabelRes(R.string.perm_network_status_title, R.string.perm_network_status_desc)
        PermissionKind.WIFI_STATUS ->
            PermissionLabelRes(R.string.perm_wifi_status_title, R.string.perm_wifi_status_desc)
        PermissionKind.FLASHLIGHT ->
            PermissionLabelRes(R.string.perm_flashlight_title, R.string.perm_flashlight_desc)
        PermissionKind.WALLPAPER ->
            PermissionLabelRes(R.string.perm_wallpaper_title, R.string.perm_wallpaper_desc)
        PermissionKind.TASK_MANAGEMENT ->
            PermissionLabelRes(R.string.perm_task_management_title, R.string.perm_task_management_desc)
        PermissionKind.HIGH_RATE_SENSORS ->
            PermissionLabelRes(R.string.perm_high_rate_sensors_title, R.string.perm_high_rate_sensors_desc)
        PermissionKind.PLAY_LICENSE_CHECK ->
            PermissionLabelRes(R.string.perm_license_check_title, R.string.perm_license_check_desc)
        PermissionKind.ANDROIDX_INTERNAL_BROADCAST ->
            PermissionLabelRes(R.string.perm_androidx_broadcast_title, R.string.perm_androidx_broadcast_desc)
        PermissionKind.PUSH_CHANNEL ->
            PermissionLabelRes(R.string.perm_push_channel_title, R.string.perm_push_channel_desc)
        PermissionKind.INSTALL_REFERRER ->
            PermissionLabelRes(R.string.perm_install_referrer_title, R.string.perm_install_referrer_desc)
        PermissionKind.CUSTOM ->
            PermissionLabelRes(null, R.string.perm_custom_desc)
    }
