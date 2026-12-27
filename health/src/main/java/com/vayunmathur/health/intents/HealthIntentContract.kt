package com.vayunmathur.health.intents

import android.content.Intent
import com.vayunmathur.health.platform.DoseActionReceiver
import com.vayunmathur.health.platform.DoseScheduler
import com.vayunmathur.library.intents.health.LogMealContract

/**
 * Validated intent and storage-identifier contracts for `:health` entry points.
 *
 * Every exported activity and alarm/boot receiver validates its incoming action
 * and extras through these helpers before acting on them.
 */
object HealthIntentContract {
    /** Health Connect rationale action launched from Health Connect settings. */
    const val ACTION_SHOW_PERMISSIONS_RATIONALE =
        "androidx.health.ACTION_SHOW_PERMISSIONS_RATIONALE"

    /** Android 14+ Health Connect permission-usage action. */
    const val ACTION_VIEW_PERMISSION_USAGE =
        "android.intent.action.VIEW_PERMISSION_USAGE"

    private const val MAX_ID_LENGTH = 128

    /** Validated payload carried by dose reminder and action intents. */
    data class DosePayload(
        val scheduleId: String,
        val medicationId: String,
    )

    /** Validated dose notification/screen action and target medication. */
    data class DoseActionPayload(
        val action: String,
        val scheduleId: String,
        val medicationId: String,
    )

    /** Whether [action] is one of the two manifest-declared Health Connect rationale actions. */
    fun isValidPermissionsRationaleAction(action: String?): Boolean =
        action == ACTION_SHOW_PERMISSIONS_RATIONALE || action == ACTION_VIEW_PERMISSION_USAGE

    /** Whether [action] is an expected boot/upgrade/clock broadcast action. */
    fun isAllowedBootAction(action: String?): Boolean =
        action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == Intent.ACTION_TIMEZONE_CHANGED ||
            action == Intent.ACTION_TIME_CHANGED

    /** Parses and validates schedule + medication identifiers from a dose alarm intent. */
    fun parseDoseIntent(intent: Intent?): DosePayload? {
        if (intent == null) return null
        val scheduleId =
            sanitizeId(intent.getStringExtra(DoseScheduler.EXTRA_SCHEDULE_ID))
                ?: return null
        val medicationId =
            sanitizeId(intent.getStringExtra(DoseScheduler.EXTRA_MEDICATION_ID))
                ?: return null
        return DosePayload(scheduleId = scheduleId, medicationId = medicationId)
    }

    /** Parses and validates a Taken or Snooze action intent. */
    fun parseDoseAction(intent: Intent?): DoseActionPayload? {
        if (intent == null) return null
        val action = intent.action
        if (action != DoseActionReceiver.ACTION_TAKEN &&
            action != DoseActionReceiver.ACTION_SNOOZE
        ) {
            return null
        }
        val payload = parseDoseIntent(intent) ?: return null
        return DoseActionPayload(
            action = action,
            scheduleId = payload.scheduleId,
            medicationId = payload.medicationId,
        )
    }

    /** Parses and validates a cross-app `ACTION_LOG_MEAL` intent from `:recipes` or other apps. */
    fun parseLogMealIntent(intent: Intent?): LogMealContract.Payload? =
        LogMealContract.parseIntent(intent)

    /** Returns a trimmed, bounded identifier or `null` if blank or carrying control chars. */
    fun sanitizeId(raw: String?): String? {
        val trimmed = raw?.trim() ?: return null
        if (trimmed.isEmpty() || trimmed.length > MAX_ID_LENGTH) return null
        if (trimmed.any { it.isISOControl() }) return null
        return trimmed
    }

    /**
     * Validates a stored attachment or lab PDF filename against path traversal.
     * Rejects blank names, directory separators, relative segments, and control characters.
     */
    fun sanitizeStorageFileName(fileName: String): String? {
        if (fileName.isBlank() || fileName == "." || fileName == "..") return null
        if (fileName.contains('/') || fileName.contains('\\') || fileName.contains('\u0000')) {
            return null
        }
        if (fileName.any { it.isISOControl() }) return null
        return fileName
    }
}
