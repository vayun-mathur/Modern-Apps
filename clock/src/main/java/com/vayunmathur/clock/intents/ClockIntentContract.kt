package com.vayunmathur.clock.intents

import android.app.AlarmManager
import android.content.Intent
import android.provider.AlarmClock
import com.vayunmathur.library.log.Log

/** Validated inbound request extracted from an exported Clock entry-point [Intent]. */
sealed interface ValidatedClockIntent {
    /** Request to open the Alarms tab (`ACTION_SHOW_ALARMS`). */
    data object ShowAlarms : ValidatedClockIntent

    /** Validated `ACTION_SET_ALARM` payload with bounds-checked time, days, and label. */
    data class SetAlarm(
        val hour: Int?,
        val minutes: Int?,
        val message: String?,
        val days: ArrayList<Int>?,
        val skipUi: Boolean,
    ) : ValidatedClockIntent

    /** Validated `ACTION_SET_TIMER` payload with bounded duration and sanitized label. */
    data class SetTimer(
        val lengthSeconds: Int?,
        val message: String?,
        val skipUi: Boolean,
    ) : ValidatedClockIntent
}

/**
 * Single validated contract for Clock's exported entry points: `MainActivity`
 * (`ACTION_SET_ALARM`, `ACTION_SET_TIMER`, `ACTION_SHOW_ALARMS`), the assistant
 * intents (`SetAlarmIntent`, `SetTimerIntent`), and the boot/system receivers
 * (`BootReceiver`, `WearBootReceiver`).
 */
object ClockIntentContract {
    private const val TAG = "ClockIntentContract"

    const val MIN_HOUR = 0
    const val MAX_HOUR = 23
    const val MIN_MINUTE = 0
    const val MAX_MINUTE = 59
    const val CALENDAR_SUNDAY = 1
    const val CALENDAR_SATURDAY = 7

    /** Maximum timer length supported by the UI keypad and dialog (99h 59m 59s). */
    const val MAX_TIMER_SECONDS = 99 * 3600 + 59 * 60 + 59

    /** Upper bound for alarm/timer labels arriving over exported IPC. */
    const val MAX_LABEL_LENGTH = 200

    const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"

    val REBOOT_ACTIONS: Set<String> =
        setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            ACTION_QUICKBOOT_POWERON,
        )

    val TIME_CHANGE_ACTIONS: Set<String> =
        setOf(
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
        )

    val PACKAGE_OR_EXACT_ALARM_ACTIONS: Set<String> =
        setOf(
            Intent.ACTION_MY_PACKAGE_REPLACED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
        )

    val BOOT_RESTORE_ACTIONS: Set<String> =
        REBOOT_ACTIONS + TIME_CHANGE_ACTIONS + PACKAGE_OR_EXACT_ALARM_ACTIONS

    /** Parse and validate an inbound [Intent] delivered to `MainActivity`. */
    fun parseMainIntent(intent: Intent?): ValidatedClockIntent? {
        intent ?: return null
        return when (intent.action) {
            AlarmClock.ACTION_SET_ALARM -> parseSetAlarm(intent)
            AlarmClock.ACTION_SET_TIMER -> parseSetTimer(intent)
            AlarmClock.ACTION_SHOW_ALARMS -> ValidatedClockIntent.ShowAlarms
            else -> null
        }
    }

    /** Convert validated `Calendar.SUNDAY..SATURDAY` (1..7) values into a Sunday=bit0 mask. */
    fun daysToBitmask(days: Collection<Int>?): Int {
        var mask = 0
        days?.forEach { day ->
            if (day in CALENDAR_SUNDAY..CALENDAR_SATURDAY) {
                mask = mask or (1 shl (day - 1))
            }
        }
        return mask
    }

    /** Strip control characters and clamp an IPC-supplied label to [MAX_LABEL_LENGTH]. */
    fun sanitizeLabel(raw: String?): String? {
        if (raw == null) return null
        val cleaned =
            buildString(raw.length.coerceAtMost(MAX_LABEL_LENGTH)) {
                for (ch in raw) {
                    if (length >= MAX_LABEL_LENGTH) break
                    if (!ch.isISOControl()) append(ch)
                }
            }.trim()
        return cleaned
    }

    private fun parseSetAlarm(intent: Intent): ValidatedClockIntent.SetAlarm {
        val hour =
            safeExtra(intent) {
                getIntExtra(AlarmClock.EXTRA_HOUR, -1)
            }?.takeIf { it in MIN_HOUR..MAX_HOUR }
        val minutes =
            safeExtra(intent) {
                getIntExtra(AlarmClock.EXTRA_MINUTES, -1)
            }?.takeIf { it in MIN_MINUTE..MAX_MINUTE }
        val message = sanitizeLabel(safeExtra(intent) { getStringExtra(AlarmClock.EXTRA_MESSAGE) })
        val rawDays = safeExtra(intent) { getIntegerArrayListExtra(AlarmClock.EXTRA_DAYS) }
        val validDays =
            rawDays
                ?.filter { it in CALENDAR_SUNDAY..CALENDAR_SATURDAY }
                ?.distinct()
                ?.let { ArrayList(it) }
        val skipUi = safeExtra(intent) { getBooleanExtra(AlarmClock.EXTRA_SKIP_UI, false) } ?: false
        return ValidatedClockIntent.SetAlarm(
            hour = hour,
            minutes = minutes,
            message = message,
            days = validDays,
            skipUi = skipUi,
        )
    }

    private fun parseSetTimer(intent: Intent): ValidatedClockIntent.SetTimer {
        val rawLength = safeExtra(intent) { getIntExtra(AlarmClock.EXTRA_LENGTH, -1) } ?: -1
        val lengthSeconds = rawLength.takeIf { it > 0 }?.coerceAtMost(MAX_TIMER_SECONDS)
        val message = sanitizeLabel(safeExtra(intent) { getStringExtra(AlarmClock.EXTRA_MESSAGE) })
        val skipUi = safeExtra(intent) { getBooleanExtra(AlarmClock.EXTRA_SKIP_UI, false) } ?: false
        return ValidatedClockIntent.SetTimer(
            lengthSeconds = lengthSeconds,
            message = message,
            skipUi = skipUi,
        )
    }

    // Exported intents can carry corrupt Parcelables or wrong-typed extras that throw
    // BadParcelableException or ClassCastException when unparcelled.
    @Suppress("TooGenericExceptionCaught")
    private inline fun <T> safeExtra(
        intent: Intent,
        read: Intent.() -> T,
    ): T? =
        try {
            intent.read()
        } catch (e: RuntimeException) {
            Log.status(TAG, "Ignoring malformed intent extra on ${intent.action}: ${e.message}")
            null
        }
}
