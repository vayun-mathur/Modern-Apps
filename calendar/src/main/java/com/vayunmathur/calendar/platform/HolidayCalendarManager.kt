package com.vayunmathur.calendar.platform

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.CalendarContract
import com.vayunmathur.calendar.data.HolidayData
import com.vayunmathur.calendar.data.HolidayLanguage
import com.vayunmathur.library.log.Log
import kotlin.math.absoluteValue

/**
 * Creates/removes a per-country local "holiday" calendar in the system
 * provider on demand. A calendar is only created when the user selects a
 * country (never pre-populated for every country), and removing a country
 * deletes its calendar (which cascades its events).
 *
 * Calendars are tagged via [CalendarContract.Calendars.NAME] = "holiday::<CODE>::<LANG>"
 * (or legacy "holiday::<CODE>" treated as English) so they can be found and mapped back.
 */
/** What flipping a holiday-calendar toggle should do for one country. */
enum class HolidayToggleAction {
    /** The calendar is on: turn it off by removing it. */
    Disable,

    /** The country has exactly one language: turn it on directly, no picker. */
    EnableDirectly,

    /** The country has several languages: open the language picker to turn it on. */
    ShowLanguagePicker,
}

object HolidayCalendarManager {
    private const val ACCOUNT_NAME = "Holidays"
    private const val NAME_PREFIX = "holiday::"
    private const val DAY_MS = 86_400_000L

    private val COLORS = intArrayOf(
        0xFF1565C0.toInt(), 0xFF2E7D32.toInt(), 0xFFC62828.toInt(),
        0xFF6A1B9A.toInt(), 0xFFEF6C00.toInt(), 0xFF00838F.toInt(),
    )

    private fun syncUri(base: Uri): Uri = base.buildUpon()
        .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
        .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, ACCOUNT_NAME)
        .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
        .build()

    /** Country code + language pairs that currently have a holiday calendar. */
    fun addedCalendars(context: Context): Set<Pair<String, String>> {
        val out = mutableSetOf<Pair<String, String>>()
        runCatching {
            context.contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                arrayOf(CalendarContract.Calendars.NAME),
                "${CalendarContract.Calendars.ACCOUNT_TYPE} = ? AND ${CalendarContract.Calendars.NAME} LIKE ?",
                arrayOf(CalendarContract.ACCOUNT_TYPE_LOCAL, "$NAME_PREFIX%"),
                null,
            )?.use { c ->
                val nameIdx = c.getColumnIndexOrThrow(CalendarContract.Calendars.NAME)
                while (c.moveToNext()) {
                    c.getString(nameIdx)?.takeIf { it.startsWith(NAME_PREFIX) }
                        ?.let { full ->
                            val rest = full.removePrefix(NAME_PREFIX)
                            val parts = rest.split("::", limit = 2)
                            val code = parts[0]
                            val lang = if (parts.size > 1) parts[1] else "en"
                            out += code to lang
                        }
                }
            }
        }.onFailure { Log.error("HolidayCal", "addedCalendars failed", it) }
        return out
    }

    /** ISO codes of countries that currently have a holiday calendar (backward compat). */
    fun addedCountryCodes(context: Context): Set<String> =
        addedCalendars(context).map { it.first }.toSet()

    /**
     * Toggle decision for one country: on always disables, off enables directly
     * only when there is exactly one language to enable, otherwise the picker
     * decides the language. An unknown/empty language list falls back to the
     * picker, which resolves the country's languages itself.
     */
    fun toggleAction(isAdded: Boolean, languageCount: Int): HolidayToggleAction = when {
        isAdded -> HolidayToggleAction.Disable
        languageCount == 1 -> HolidayToggleAction.EnableDirectly
        else -> HolidayToggleAction.ShowLanguagePicker
    }

    /** [toggleAction] over a resolved language list. */
    fun toggleAction(isAdded: Boolean, languages: List<HolidayLanguage>): HolidayToggleAction =
        toggleAction(isAdded, languages.size)

    /** The only language of a single-language country, or null when a choice is needed. */
    fun directLanguage(languages: List<HolidayLanguage>): HolidayLanguage? = languages.singleOrNull()

    /**
     * Language pre-selected in the picker: the live calendar's language wins,
     * otherwise the language remembered from before the calendar was toggled
     * off in this screen session. The current data model stores the language
     * only in the calendar name (`holiday::<CODE>::<LANG>`), so the remembered
     * value is session state, not a new persisted field.
     */
    fun pickerSelectedLanguage(addedLanguage: String?, rememberedLanguage: String?): String? =
        addedLanguage ?: rememberedLanguage

    private fun calendarIdFor(context: Context, code: String, lang: String = "en"): Long? {
        return runCatching {
            val newName = NAME_PREFIX + code + "::" + lang
            val type = CalendarContract.Calendars.ACCOUNT_TYPE
            val name = CalendarContract.Calendars.NAME
            // Legacy "holiday::<CODE>" rows represent English only; never let them collide
            // with non-English add/remove calls for the same country.
            val (selection, args) = if (lang == "en") {
                val legacyName = NAME_PREFIX + code
                "$type = ? AND ($name = ? OR $name = ?)" to
                    arrayOf(CalendarContract.ACCOUNT_TYPE_LOCAL, newName, legacyName)
            } else {
                "$type = ? AND $name = ?" to
                    arrayOf(CalendarContract.ACCOUNT_TYPE_LOCAL, newName)
            }
            context.contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.NAME),
                selection,
                args,
                null,
            )?.use { c -> if (c.moveToFirst()) c.getLong(0) else null }
        }.getOrNull()
    }

    private fun calendarName(code: String, lang: String) = NAME_PREFIX + code + "::" + lang

    /** Add a read-only holiday calendar for [code] and bulk-insert its holidays. No-op if it already exists. */
    fun addCountry(
        context: Context,
        code: String,
        displayName: String,
        lang: String = "en",
        languageName: String = "English",
    ) {
        if (calendarIdFor(context, code, lang) != null) return
        val color = COLORS[code.hashCode().absoluteValue % COLORS.size]

        val calValues = ContentValues().apply {
            put(CalendarContract.Calendars.ACCOUNT_NAME, ACCOUNT_NAME)
            put(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            put(CalendarContract.Calendars.OWNER_ACCOUNT, ACCOUNT_NAME)
            put(CalendarContract.Calendars.NAME, calendarName(code, lang))
            val displaySuffix = if (lang == "en") "holidays" else "$languageName holidays"
            put(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, "$displayName $displaySuffix")
            put(CalendarContract.Calendars.CALENDAR_COLOR, color)
            // Read-only: the user shouldn't edit holiday entries.
            put(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL, CalendarContract.Calendars.CAL_ACCESS_READ)
            put(CalendarContract.Calendars.VISIBLE, 1)
            put(CalendarContract.Calendars.SYNC_EVENTS, 1)
            put(CalendarContract.Calendars.CALENDAR_TIME_ZONE, "UTC")
        }

        val calId = runCatching {
            context.contentResolver.insert(syncUri(CalendarContract.Calendars.CONTENT_URI), calValues)
                ?.let { ContentUris.parseId(it) }
        }.onFailure { Log.error("HolidayCal", "create calendar failed", it) }.getOrNull() ?: return

        val rows = HolidayData.holidays(context, code, lang).mapNotNull { h ->
            val date = runCatching { LocalDate.parse(h.d) }.getOrNull() ?: return@mapNotNull null
            val startMs = date.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()
            ContentValues().apply {
                put(CalendarContract.Events.CALENDAR_ID, calId)
                put(CalendarContract.Events.TITLE, h.n)
                put(CalendarContract.Events.DTSTART, startMs)
                put(CalendarContract.Events.DTEND, startMs + DAY_MS)
                put(CalendarContract.Events.ALL_DAY, 1)
                put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
            }
        }.toTypedArray()

        if (rows.isNotEmpty()) {
            // Insert as sync adapter so the provider allows writing into a read-only calendar.
            runCatching {
                context.contentResolver.bulkInsert(syncUri(CalendarContract.Events.CONTENT_URI), rows)
            }.onFailure { Log.error("HolidayCal", "insert events failed", it) }
        }
    }

    /** Remove the holiday calendar for [code] and [lang] (deleting its events). No-op if absent. */
    fun removeCountry(context: Context, code: String, lang: String = "en") {
        val calId = calendarIdFor(context, code, lang) ?: return
        runCatching {
            context.contentResolver.delete(
                syncUri(CalendarContract.Calendars.CONTENT_URI),
                "${CalendarContract.Calendars._ID} = ?",
                arrayOf(calId.toString()),
            )
        }.onFailure { Log.error("HolidayCal", "remove calendar failed", it) }
    }

    /** Remove all language variants for a country code (backward compat helper). */
    fun removeCountry(context: Context, code: String) {
        addedCalendars(context).filter { it.first == code }.forEach { (_, lang) ->
            removeCountry(context, code, lang)
        }
    }
}
