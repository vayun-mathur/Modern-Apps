package com.vayunmathur.todo.notifications

import android.app.AlarmManager
import android.app.PendingIntent
import com.vayunmathur.library.log.Log

private const val TAG = "Alarms"

/** Exact when allowed, inexact otherwise — including if access is revoked mid-call. */
internal fun AlarmManager.arm(at: Long, pi: PendingIntent) {
    if (!canScheduleExactAlarms()) {
        setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        return
    }
    try {
        setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    } catch (e: SecurityException) {
        Log.error(TAG, "exact alarm permission revoked mid-call; falling back to inexact", e)
        setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }
}
