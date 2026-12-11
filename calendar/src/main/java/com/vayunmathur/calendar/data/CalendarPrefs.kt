package com.vayunmathur.calendar.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.flow.Flow

/**
 * Sole preferences owner for `:calendar`.
 *
 * Wraps both the app's DataStore (UI preferences and the device-protected reminder
 * mirror; [DataStoreUtils] installs a `ReplaceFileCorruptionHandler` returning empty
 * preferences) and the SharedPreferences file tracking scheduled reminder request codes
 * (which catches corruption / type mismatches and falls back to documented defaults).
 */
object CalendarPrefs {
    private const val TAG = "CalendarPrefs"

    private const val KEY_LAYOUT = "default_calendar_layout"
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_DEFAULT_CALENDAR_ID = "last_selected_calendar_id"
    private const val KEY_DEFAULT_REMINDERS_PREFIX = "default_reminders_"

    private const val REMINDER_PREFS = "calendar_reminders"
    private const val KEY_SCHEDULED_REQUEST_CODES = "scheduled_request_codes"

    private fun dataStore(context: Context): DataStoreUtils = DataStoreUtils.getInstance(context.applicationContext)

    /** Device-protected store used only for the locked-boot reminder mirror. */
    fun deviceProtectedStore(context: Context): DataStoreUtils =
        DataStoreUtils.getInstance(context.applicationContext, deviceProtected = true)

    fun getLayoutName(context: Context): String? = dataStore(context).getString(KEY_LAYOUT)

    fun layoutNameFlow(context: Context): Flow<String> = dataStore(context).stringFlow(KEY_LAYOUT)

    suspend fun setLayoutName(
        context: Context,
        name: String,
    ) {
        dataStore(context).setString(KEY_LAYOUT, name)
    }

    fun getThemeModeName(context: Context): String? = dataStore(context).getString(KEY_THEME_MODE)

    fun themeModeNameFlow(context: Context): Flow<String> = dataStore(context).stringFlow(KEY_THEME_MODE)

    suspend fun setThemeModeName(
        context: Context,
        name: String,
    ) {
        dataStore(context).setString(KEY_THEME_MODE, name)
    }

    fun getDefaultCalendarId(context: Context): Long? = dataStore(context).getLong(KEY_DEFAULT_CALENDAR_ID)

    suspend fun setDefaultCalendarId(
        context: Context,
        id: Long,
    ) {
        dataStore(context).setLong(KEY_DEFAULT_CALENDAR_ID, id)
    }

    fun getDefaultReminders(
        context: Context,
        calendarId: Long,
    ): List<Int> =
        dataStore(context)
            .getString("$KEY_DEFAULT_REMINDERS_PREFIX$calendarId")
            ?.split(",")
            ?.mapNotNull { it.trim().toIntOrNull() }
            ?.filter { it >= 0 }
            ?: emptyList()

    suspend fun setDefaultReminders(
        context: Context,
        calendarId: Long,
        minutes: List<Int>,
    ) {
        val normalized = minutes.filter { it >= 0 }.distinct().sorted()
        dataStore(context).setString(
            "$KEY_DEFAULT_REMINDERS_PREFIX$calendarId",
            normalized.joinToString(","),
        )
    }

    /**
     * Loads tracked reminder alarm request codes, recovering from SharedPreferences
     * corruption with an empty set so alarm reconciliation can still proceed.
     */
    fun loadScheduledReminderCodes(context: Context): Set<Int> {
        val prefs = reminderPrefs(context) ?: return emptySet()
        return try {
            prefs
                .getStringSet(KEY_SCHEDULED_REQUEST_CODES, emptySet())
                ?.mapNotNull { it.toIntOrNull() }
                ?.toSet()
                ?: emptySet()
        } catch (expected: Exception) {
            Log.error(TAG, "Corrupted reminder request codes; resetting to default", expected)
            runCatching { prefs.edit { remove(KEY_SCHEDULED_REQUEST_CODES) } }
            emptySet()
        }
    }

    /** Persists the currently armed reminder alarm request codes. */
    fun saveScheduledReminderCodes(
        context: Context,
        codes: Set<Int>,
    ) {
        val prefs = reminderPrefs(context) ?: return
        try {
            prefs.edit {
                putStringSet(KEY_SCHEDULED_REQUEST_CODES, codes.map { it.toString() }.toSet())
            }
        } catch (expected: Exception) {
            Log.error(TAG, "Failed saving reminder request codes", expected)
        }
    }

    private fun reminderPrefs(context: Context): SharedPreferences? =
        try {
            context.getSharedPreferences(REMINDER_PREFS, Context.MODE_PRIVATE)
        } catch (expected: Exception) {
            Log.error(TAG, "Failed opening reminder SharedPreferences", expected)
            null
        }
}
