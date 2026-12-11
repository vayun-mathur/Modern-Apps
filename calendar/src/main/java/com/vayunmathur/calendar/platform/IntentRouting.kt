package com.vayunmathur.calendar.platform

import android.content.Context
import android.content.Intent
import com.vayunmathur.calendar.Route
import com.vayunmathur.calendar.data.Instance
import com.vayunmathur.calendar.intents.CalendarIntentContract
import kotlinx.datetime.LocalDate

/** Builds a validated [Route.EditEvent] from an ACTION_INSERT intent's extras. */
internal fun editEventFromIntent(it: Intent): Route.EditEvent =
    CalendarIntentContract.parseInsertEventRoute(it)

internal const val NO_TIME_MILLIS = -1L

/**
 * Lightweight deep-link for a reminder tap when the full Instance JSON was
 * unavailable (pre-unlock alarm). Resolved against the provider once readable.
 */
data class ReminderFallback(val eventId: Long, val instanceStart: Long, val instanceEnd: Long)

/**
 * Parses a watch "Open on phone" entity id (`"<eventId>:<startMillis>"`) into a
 * [ReminderFallback] so [CalendarAppContent] resolves and opens that exact
 * occurrence. Returns null for empty or malformed values.
 */
internal fun parseWearOpenEntityId(entityId: String?): ReminderFallback? =
    CalendarIntentContract.parseWearOpenEntityId(entityId)

/** Extracts a watch open-on-phone deep-link fallback from [intent], if valid. */
internal fun wearOpenFallbackFromIntent(intent: Intent): ReminderFallback? =
    CalendarIntentContract.parseWearOpenFallback(intent)

/**
 * Time/date-jump VIEW intents. The provider often sends these with a null
 * type, so the URI shape is matched too: without this the date-jump never
 * runs and the URI falls into the ICS import path.
 */
internal fun isTimeEpochIntent(it: Intent): Boolean =
    CalendarIntentContract.isTimeEpochIntent(it)

/** Extracts the jump-to date from a time-epoch VIEW intent, or null. */
internal fun resolveDateJumpTarget(activityIntent: Intent?): LocalDate? =
    CalendarIntentContract.parseTimeJumpDate(activityIntent)

internal fun Long.toJumpDate(): LocalDate? =
    CalendarIntentContract.parseEpochToDate(this)

/**
 * Resolves a pre-unlock notification tap ([ReminderFallback]) against the
 * calendar provider. Null when the event is gone or the provider is still
 * unreadable — the caller then leaves the user on home (old behavior).
 */
internal fun resolveReminderFallback(context: Context, fb: ReminderFallback): Instance? {
    return Instance.findForReminder(context, fb.eventId, fb.instanceStart, fb.instanceEnd)
}

/**
 * Resolves which route the app opens on: an ICS import, a pending deep-link, an
 * instance extra (widget or notification tap), a lightweight reminder fallback,
 * or an ACTION_INSERT — else the calendar home (null).
 * Exported activity: malformed extras fall back to no route instead of crashing.
 */
internal fun resolveInitialRoute(
    activityIntent: Intent?,
    uris: List<String>,
    pending: Route?,
    fallback: ReminderFallback? = null,
): Route? {
    return when {
        uris.isNotEmpty() -> Route.Settings.ImportIcs(uris)
        pending != null -> pending
        // Pre-unlock notification tap stashed before composition: resolved
        // against the provider by the LaunchedEffect in CalendarAppContent.
        // Null here is temporary until that resolution lands.
        fallback != null -> null
        activityIntent == null -> null
        else -> routeFromIntent(activityIntent)
    }
}

/** Route carried directly by [activityIntent]: an instance deep-link or an ACTION_INSERT, else null. */
internal fun routeFromIntent(activityIntent: Intent): Route? {
    CalendarIntentContract.parseInstanceExtra(
        activityIntent.getStringExtra(ReminderScheduler.EXTRA_INSTANCE),
    )?.let { return Route.Event(it) }
    if (CalendarIntentContract.isInsertEventIntent(activityIntent)) {
        return editEventFromIntent(activityIntent)
    }
    return null
}
