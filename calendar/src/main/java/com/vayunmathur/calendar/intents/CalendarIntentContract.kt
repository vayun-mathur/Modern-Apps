package com.vayunmathur.calendar.intents

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract
import com.vayunmathur.calendar.Route
import com.vayunmathur.calendar.data.Instance
import com.vayunmathur.calendar.platform.NO_TIME_MILLIS
import com.vayunmathur.calendar.platform.ReminderFallback
import com.vayunmathur.calendar.platform.ReminderScheduler
import com.vayunmathur.library.intents.calendar.EventData
import com.vayunmathur.library.util.IntentHelper
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneContract
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.time.Instant

/**
 * Validated IPC contract for every exported entry point in `:calendar`:
 * `MainActivity` (ACTION_INSERT, time/epoch ACTION_VIEW, instance deep-links,
 * watch open-on-phone fallbacks, and shared `.ics` URIs) and `InsertIntent`.
 */
object CalendarIntentContract {
    internal const val MAX_TITLE_CHARS = 500
    internal const val MAX_LOCATION_CHARS = 500
    internal const val MAX_DESCRIPTION_CHARS = 10_000
    internal const val MAX_INSTANCE_JSON_CHARS = 16_384
    internal const val MAX_WEAR_ENTITY_ID_CHARS = 64
    internal const val MAX_IMPORT_URIS = 20

    /** Earliest/latest epoch millis accepted from external callers (~1900..2200). */
    private const val MIN_VALID_EPOCH_MILLIS = -2_208_988_800_000L
    private const val MAX_VALID_EPOCH_MILLIS = 7_258_118_400_000L

    private val ALLOWED_IMPORT_SCHEMES = setOf("content", "file")

    /** True when [intent] is a calendar time/epoch date-jump VIEW intent. */
    fun isTimeEpochIntent(intent: Intent): Boolean {
        val data = intent.data
        val epoch = data?.lastPathSegment?.toLongOrNull()
        return intent.action == Intent.ACTION_VIEW &&
            data != null &&
            data.scheme == "content" &&
            data.authority == "com.android.calendar" &&
            (intent.type == null || intent.type == "time/epoch") &&
            epoch != null &&
            isValidEpochMillis(epoch)
    }

    /** Extracts a validated jump date from a time/epoch VIEW intent, or null. */
    fun parseTimeJumpDate(
        intent: Intent?,
        zone: TimeZone = TimeZone.currentSystemDefault(),
    ): LocalDate? {
        if (intent == null || !isTimeEpochIntent(intent)) return null
        val epoch = intent.data?.lastPathSegment?.toLongOrNull() ?: return null
        return parseEpochToDate(epoch, zone)
    }

    /** Converts a bounded epoch-millis timestamp to a [LocalDate] in [zone], or null. */
    fun parseEpochToDate(
        epochMillis: Long,
        zone: TimeZone = TimeZone.currentSystemDefault(),
    ): LocalDate? {
        if (!isValidEpochMillis(epochMillis)) return null
        return runCatching {
            Instant.fromEpochMilliseconds(epochMillis).toLocalDateTime(zone).date
        }.getOrNull()
    }

    /** True when [intent] is an ACTION_INSERT targeting calendar events. */
    fun isInsertEventIntent(intent: Intent): Boolean =
        intent.action == Intent.ACTION_INSERT &&
            (intent.type == "vnd.android.cursor.dir/event" || intent.type == null)

    /** Builds a validated, length-capped [Route.EditEvent] from an ACTION_INSERT intent. */
    fun parseInsertEventRoute(intent: Intent): Route.EditEvent {
        val rawBegin =
            intent
                .getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, NO_TIME_MILLIS)
                .takeIf { it != NO_TIME_MILLIS && isValidEpochMillis(it) }
        val rawEnd =
            intent
                .getLongExtra(CalendarContract.EXTRA_EVENT_END_TIME, NO_TIME_MILLIS)
                .takeIf { it != NO_TIME_MILLIS && isValidEpochMillis(it) }
        val validEnd = if (rawBegin != null && rawEnd != null && rawEnd < rawBegin) null else rawEnd
        return Route.EditEvent(
            id = null,
            title = sanitizeText(intent.getStringExtra(CalendarContract.Events.TITLE), MAX_TITLE_CHARS),
            description =
                sanitizeText(
                    intent.getStringExtra(CalendarContract.Events.DESCRIPTION),
                    MAX_DESCRIPTION_CHARS,
                ),
            location =
                sanitizeText(
                    intent.getStringExtra(CalendarContract.Events.EVENT_LOCATION),
                    MAX_LOCATION_CHARS,
                ),
            beginTime = rawBegin,
            endTime = validEnd,
            allDay =
                intent
                    .getBooleanExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, false)
                    .takeIf { intent.hasExtra(CalendarContract.EXTRA_EVENT_ALL_DAY) },
        )
    }

    /** Decodes and validates an [Instance] JSON extra from an exported intent, or null. */
    fun parseInstanceExtra(raw: String?): Instance? {
        if (raw.isNullOrBlank() || raw.length > MAX_INSTANCE_JSON_CHARS) return null
        val decoded = runCatching { Json.decodeFromString<Instance>(raw) }.getOrNull() ?: return null
        if (decoded.eventID <= 0L) return null
        if (!isValidEpochMillis(decoded.begin) || !isValidEpochMillis(decoded.end)) return null
        if (decoded.end < decoded.begin) return null
        val safeTitle = sanitizeText(decoded.eventTitle, MAX_TITLE_CHARS).orEmpty()
        return if (safeTitle == decoded.eventTitle) decoded else decoded.copy(eventTitle = safeTitle)
    }

    /** Extracts a validated [ReminderFallback] from explicit reminder extras, or null. */
    fun parseReminderFallbackExtras(intent: Intent): ReminderFallback? {
        if (!intent.hasExtra(ReminderScheduler.EXTRA_EVENT_ID) ||
            !intent.hasExtra(ReminderScheduler.EXTRA_INSTANCE_START)
        ) {
            return null
        }
        val eventId = intent.getLongExtra(ReminderScheduler.EXTRA_EVENT_ID, -1L)
        val start = intent.getLongExtra(ReminderScheduler.EXTRA_INSTANCE_START, 0L)
        val end = intent.getLongExtra(ReminderScheduler.EXTRA_INSTANCE_END, 0L)
        if (eventId <= 0L || start <= 0L || !isValidEpochMillis(start)) return null
        val validEnd = if (end > 0L && end >= start && isValidEpochMillis(end)) end else 0L
        return ReminderFallback(eventId, start, validEnd)
    }

    /** Parses a watch "Open on phone" entity id (`"<eventId>:<startMillis>"`) with length bounds. */
    fun parseWearOpenEntityId(entityId: String?): ReminderFallback? {
        if (entityId.isNullOrBlank() || entityId.length > MAX_WEAR_ENTITY_ID_CHARS) return null
        val parts = entityId.split(":")
        if (parts.size != 2) return null
        val eventId = parts[0].toLongOrNull() ?: return null
        val startMillis = parts[1].toLongOrNull() ?: return null
        if (eventId <= 0L || startMillis <= 0L || !isValidEpochMillis(startMillis)) return null
        return ReminderFallback(eventId = eventId, instanceStart = startMillis, instanceEnd = 0L)
    }

    /** Extracts a watch open-on-phone fallback from [intent], or null. */
    fun parseWearOpenFallback(intent: Intent): ReminderFallback? =
        parseWearOpenEntityId(intent.getStringExtra(OpenOnPhoneContract.EXTRA_ENTITY_ID))

    /**
     * Filters shared `.ics` URIs from an incoming intent to safe schemes (`content` / `file`),
     * rejects `file://` URIs targeting this app's private data directory, and caps the batch size.
     */
    fun validatedImportUris(
        context: Context,
        intent: Intent,
    ): List<Uri> {
        val raw = IntentHelper.getUrisFromIntent(intent)
        if (raw.isEmpty()) return emptyList()
        val privateRoot = runCatching { context.dataDir.canonicalPath }.getOrNull()
        return raw
            .asSequence()
            .filter { uri -> isAllowedImportUri(uri, privateRoot) }
            .distinct()
            .take(MAX_IMPORT_URIS)
            .toList()
    }

    internal fun isAllowedImportUri(
        uri: Uri,
        privateDataDirCanonicalPath: String?,
    ): Boolean {
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme !in ALLOWED_IMPORT_SCHEMES) return false
        if (scheme == "file") {
            val path = uri.path ?: return false
            if (privateDataDirCanonicalPath != null) {
                val canonical = runCatching { File(path).canonicalPath }.getOrNull() ?: return false
                if (canonical == privateDataDirCanonicalPath ||
                    canonical.startsWith("$privateDataDirCanonicalPath/")
                ) {
                    return false
                }
            }
        }
        return true
    }

    /** Validates and sanitizes an Assistant [EventData] insert payload. */
    fun validateInsertEventData(input: EventData): EventData {
        val cleanTitle = sanitizeText(input.title, MAX_TITLE_CHARS)?.trim().orEmpty()
        require(cleanTitle.isNotEmpty()) { "Event title must not be empty" }
        require(isValidEpochMillis(input.start) && isValidEpochMillis(input.end)) {
            "Event timestamps out of valid range"
        }
        require(input.end >= input.start) { "Event end must not be before start" }
        val cleanLocation = sanitizeText(input.location, MAX_LOCATION_CHARS)?.trim().orEmpty()
        return input.copy(title = cleanTitle, location = cleanLocation)
    }

    internal fun isValidEpochMillis(value: Long): Boolean = value in MIN_VALID_EPOCH_MILLIS..MAX_VALID_EPOCH_MILLIS

    internal fun sanitizeText(
        raw: String?,
        maxLength: Int,
    ): String? {
        if (raw == null) return null
        val cleaned = raw.replace("\u0000", "")
        return if (cleaned.length <= maxLength) cleaned else cleaned.take(maxLength)
    }
}
