package com.vayunmathur.calendar.ui

import android.app.UiAutomation
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.CalendarContract
import android.view.accessibility.AccessibilityWindowInfo
import androidx.core.net.toUri
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import com.vayunmathur.calendar.data.Calendar
import com.vayunmathur.calendar.data.CalendarPrefs
import com.vayunmathur.calendar.platform.CalendarViewModel
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.util.DateNameStyle
import com.vayunmathur.library.util.localizedMonthNames
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.atTime
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.IOException

/**
 * Shared deterministic harness for `:calendar` E2E tests.
 *
 * Uses UiAutomator polling (Espresso Compose idle-sync fails on current Android releases),
 * fixed deterministic dates (`FIXED_DATE`), and `SystemClock.uptimeMillis()` for wait deadlines.
 */
internal class CalendarTestHarness {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val device: UiDevice = UiDevice.getInstance(instrumentation)
    val targetContext: Context = instrumentation.targetContext
    val packageName: String = targetContext.packageName

    fun clearAccessibilityCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.clearCache()
        }
    }

    fun waitFor(
        selector: BySelector,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(selector)?.let { return it }
            SystemClock.sleep(POLL_MS)
        }
        clearAccessibilityCache()
        return device.findObject(selector)
    }

    fun grantAllRequestedPermissions() {
        if (permissionsGranted) return
        val uiAutomation: UiAutomation = instrumentation.uiAutomation
        val pm = targetContext.packageManager
        val info =
            try {
                pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $packageName not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            if (targetContext.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) {
                continue
            }
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (ignored: SecurityException) {
                // Not a headlessly grantable permission.
            } catch (ignored: IOException) {
                // Shell pipe failed; gate assertion reports ungranted state.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: SecurityException) {
                // Appop missing on this release.
            } catch (ignored: IOException) {
                // Shell pipe failed; gate assertion reports ungranted state.
            }
        }
        permissionsGranted = true
    }

    /**
     * Clears local calendars/events and resets layout + theme prefs so every test starts
     * from a clean, deterministic state without cross-test leakage.
     */
    fun resetState(
        defaultLayout: CalendarViewModel.CalendarLayout = CalendarViewModel.CalendarLayout.FullWeek,
        defaultTheme: CalendarViewModel.ThemeMode = CalendarViewModel.ThemeMode.System,
    ) {
        grantAllRequestedPermissions()
        deleteAllLocalCalendars()
        runBlocking {
            CalendarPrefs.setLayoutName(targetContext, defaultLayout.name)
            CalendarPrefs.setThemeModeName(targetContext, defaultTheme.name)
        }
    }

    fun deleteAllLocalCalendars() {
        val resolver = targetContext.contentResolver
        val localCalendars = mutableListOf<Pair<Long, String>>()
        resolver
            .query(
                CalendarContract.Calendars.CONTENT_URI,
                arrayOf(
                    CalendarContract.Calendars._ID,
                    CalendarContract.Calendars.ACCOUNT_NAME,
                ),
                "${CalendarContract.Calendars.ACCOUNT_TYPE} = ?",
                arrayOf(CalendarContract.ACCOUNT_TYPE_LOCAL),
                null,
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(CalendarContract.Calendars._ID)
                val accountIdx = cursor.getColumnIndexOrThrow(CalendarContract.Calendars.ACCOUNT_NAME)
                while (cursor.moveToNext()) {
                    localCalendars += cursor.getLong(idIdx) to (cursor.getString(accountIdx) ?: "")
                }
            }
        for ((calId, accountName) in localCalendars) {
            val uri = syncCalendarUri(accountName)
            resolver.delete(
                uri,
                "${CalendarContract.Calendars._ID} = ?",
                arrayOf(calId.toString()),
            )
            runBlocking {
                CalendarPrefs.setDefaultReminders(targetContext, calId, emptyList())
            }
        }
    }

    fun seedLocalCalendar(
        displayName: String = DEFAULT_CALENDAR_NAME,
        color: Int = Calendar.DEFAULT_CALENDAR_COLOR,
        visible: Boolean = true,
        accessLevel: Int = CalendarContract.Calendars.CAL_ACCESS_OWNER,
        accountName: String = Calendar.LOCAL_ACCOUNT_NAME,
    ): Long {
        val values =
            ContentValues().apply {
                put(CalendarContract.Calendars.ACCOUNT_NAME, accountName)
                put(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
                put(CalendarContract.Calendars.OWNER_ACCOUNT, accountName)
                put(CalendarContract.Calendars.NAME, displayName)
                put(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, displayName)
                put(CalendarContract.Calendars.CALENDAR_COLOR, color)
                put(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL, accessLevel)
                put(CalendarContract.Calendars.VISIBLE, if (visible) 1 else 0)
                put(CalendarContract.Calendars.SYNC_EVENTS, 1)
                put(CalendarContract.Calendars.CALENDAR_TIME_ZONE, TimeZone.currentSystemDefault().id)
            }
        val uri = targetContext.contentResolver.insert(syncCalendarUri(accountName), values)
        assertNotNull("test calendar '$displayName' must be creatable", uri)
        return uri!!.lastPathSegment!!.toLong()
    }

    fun seedTimedEvent(
        calendarId: Long,
        title: String,
        date: LocalDate = FIXED_DATE,
        startHour: Int = 2,
        startMinute: Int = 0,
        endHour: Int = 3,
        endMinute: Int = 0,
        description: String = "",
        location: String = "",
        rrule: String? = null,
        reminders: List<Int> = emptyList(),
    ): Long {
        val zone = TimeZone.currentSystemDefault()
        val startMs = date.atTime(startHour, startMinute).toInstant(zone).toEpochMilliseconds()
        val endMs = date.atTime(endHour, endMinute).toInstant(zone).toEpochMilliseconds()
        val values =
            ContentValues().apply {
                put(CalendarContract.Events.CALENDAR_ID, calendarId)
                put(CalendarContract.Events.TITLE, title)
                put(CalendarContract.Events.DESCRIPTION, description)
                put(CalendarContract.Events.EVENT_LOCATION, location)
                put(CalendarContract.Events.DTSTART, startMs)
                put(CalendarContract.Events.EVENT_TIMEZONE, zone.id)
                put(CalendarContract.Events.ALL_DAY, 0)
                put(CalendarContract.Events.HAS_ALARM, if (reminders.isEmpty()) 0 else 1)
                if (rrule != null) {
                    put(CalendarContract.Events.RRULE, rrule)
                    put(CalendarContract.Events.DURATION, "PT${((endMs - startMs) / 60_000L).coerceAtLeast(1L)}M")
                } else {
                    put(CalendarContract.Events.DTEND, endMs)
                }
            }
        val uri = targetContext.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
        assertNotNull("event '$title' insert must succeed", uri)
        val eventId = uri!!.lastPathSegment!!.toLong()
        for (minutes in reminders) {
            val reminderValues =
                ContentValues().apply {
                    put(CalendarContract.Reminders.EVENT_ID, eventId)
                    put(CalendarContract.Reminders.MINUTES, minutes)
                    put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
                }
            assertNotNull(
                "reminder write must succeed",
                targetContext.contentResolver.insert(CalendarContract.Reminders.CONTENT_URI, reminderValues),
            )
        }
        return eventId
    }

    fun seedAllDayEvent(
        calendarId: Long,
        title: String,
        startDate: LocalDate = FIXED_DATE,
        spanDays: Int = 1,
        description: String = "",
        location: String = "",
        rrule: String? = null,
    ): Long {
        val startMs = startDate.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()
        val endMs = startDate.plus(DatePeriod(days = spanDays)).atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()
        val values =
            ContentValues().apply {
                put(CalendarContract.Events.CALENDAR_ID, calendarId)
                put(CalendarContract.Events.TITLE, title)
                put(CalendarContract.Events.DESCRIPTION, description)
                put(CalendarContract.Events.EVENT_LOCATION, location)
                put(CalendarContract.Events.DTSTART, startMs)
                put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
                put(CalendarContract.Events.ALL_DAY, 1)
                if (rrule != null) {
                    put(CalendarContract.Events.RRULE, rrule)
                    put(CalendarContract.Events.DURATION, "P${spanDays}D")
                } else {
                    put(CalendarContract.Events.DTEND, endMs)
                }
            }
        val uri = targetContext.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
        assertNotNull("all-day event '$title' insert must succeed", uri)
        return uri!!.lastPathSegment!!.toLong()
    }

    fun providerHasEvent(title: String): Boolean {
        targetContext.contentResolver
            .query(
                CalendarContract.Events.CONTENT_URI,
                arrayOf(CalendarContract.Events._ID),
                "${CalendarContract.Events.TITLE} = ? AND (${CalendarContract.Events.DELETED} IS NULL OR ${CalendarContract.Events.DELETED} = 0)",
                arrayOf(title),
                null,
            ).use { cursor ->
                return cursor?.moveToFirst() == true
            }
    }

    fun providerEventAllDay(title: String): Int? {
        targetContext.contentResolver
            .query(
                CalendarContract.Events.CONTENT_URI,
                arrayOf(CalendarContract.Events.ALL_DAY),
                "${CalendarContract.Events.TITLE} = ? AND (${CalendarContract.Events.DELETED} IS NULL OR ${CalendarContract.Events.DELETED} = 0)",
                arrayOf(title),
                null,
            ).use { cursor ->
                return if (cursor?.moveToFirst() == true) cursor.getInt(0) else null
            }
    }

    fun providerEventTimezone(title: String): String? {
        targetContext.contentResolver
            .query(
                CalendarContract.Events.CONTENT_URI,
                arrayOf(CalendarContract.Events.EVENT_TIMEZONE),
                "${CalendarContract.Events.TITLE} = ? AND (${CalendarContract.Events.DELETED} IS NULL OR ${CalendarContract.Events.DELETED} = 0)",
                arrayOf(title),
                null,
            ).use { cursor ->
                return if (cursor?.moveToFirst() == true) cursor.getString(0) else null
            }
    }

    fun providerEventCalendarId(title: String): Long? {
        targetContext.contentResolver
            .query(
                CalendarContract.Events.CONTENT_URI,
                arrayOf(CalendarContract.Events.CALENDAR_ID),
                "${CalendarContract.Events.TITLE} = ? AND (${CalendarContract.Events.DELETED} IS NULL OR ${CalendarContract.Events.DELETED} = 0)",
                arrayOf(title),
                null,
            ).use { cursor ->
                return if (cursor?.moveToFirst() == true) cursor.getLong(0) else null
            }
    }

    fun providerCalendarColor(displayName: String): Int? {
        targetContext.contentResolver
            .query(
                CalendarContract.Calendars.CONTENT_URI,
                arrayOf(CalendarContract.Calendars.CALENDAR_COLOR),
                "${CalendarContract.Calendars.CALENDAR_DISPLAY_NAME} = ?",
                arrayOf(displayName),
                null,
            ).use { cursor ->
                return if (cursor?.moveToFirst() == true) cursor.getInt(0) else null
            }
    }

    fun providerCalendarId(displayName: String): Long? {
        targetContext.contentResolver
            .query(
                CalendarContract.Calendars.CONTENT_URI,
                arrayOf(CalendarContract.Calendars._ID),
                "${CalendarContract.Calendars.CALENDAR_DISPLAY_NAME} = ?",
                arrayOf(displayName),
                null,
            ).use { cursor ->
                return if (cursor?.moveToFirst() == true) cursor.getLong(0) else null
            }
    }

    fun launchHome() {
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertPastPermissionGateAndHomeReady()
    }

    fun launchAtDate(date: LocalDate = FIXED_DATE) {
        val epochMs = date.atTime(12, 0).toInstant(TimeZone.currentSystemDefault()).toEpochMilliseconds()
        val intent =
            Intent(Intent.ACTION_VIEW, "content://com.android.calendar/time/$epochMs".toUri()).apply {
                setPackage(packageName)
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        targetContext.startActivity(intent)
        assertPastPermissionGateAndHomeReady()
        val expectedHeader = monthYearHeader(date)
        assertTrue(
            "home top bar never jumped to '$expectedHeader'",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.text(expectedHeader)) != null ||
                    device.findObject(By.desc("Go to date, $expectedHeader")) != null
            },
        )
    }

    fun assertPastPermissionGateAndHomeReady() {
        var sawGate = false
        var sawAdd = false
        pollUntil(CONTENT_TIMEOUT_MS) {
            if (device.findObject(By.desc(ADD_DESCRIPTION)) != null) {
                sawAdd = true
                true
            } else if (device.findObject(By.text(PERMISSION_GATE_TITLE)) != null) {
                sawGate = true
                true
            } else {
                false
            }
        }
        assertNull(
            "permission gate is showing; grants did not clear it",
            if (sawGate) PERMISSION_GATE_TITLE else device.findObject(By.text(PERMISSION_GATE_TITLE)),
        )
        assertTrue(
            "calendar add FAB never appeared; the app may have crashed on launch",
            sawAdd,
        )
        assertNotNull(
            "calendar view switcher never appeared",
            waitFor(By.descContains(CALENDAR_VIEW_PREFIX), CONTENT_TIMEOUT_MS),
        )
        // Wait for Route.Loading -> Route.Calendar body to compose (day numbers, weekday headers, or today desc).
        assertTrue(
            "calendar body never finished loading past Route.Loading",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.descContains(", today")) != null ||
                    device.findObject(By.text("15")) != null ||
                    device.findObject(By.text("1")) != null ||
                    device.findObject(By.textContains(", ")) != null
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    fun switchLayout(
        prettyName: String,
        shortLabel: String,
    ) {
        val switcher = waitFor(By.descContains(CALENDAR_VIEW_PREFIX), CONTENT_TIMEOUT_MS)
        assertNotNull("calendar view switcher not found", switcher)
        switcher!!.click()
        val option = waitFor(By.text(prettyName), CONTENT_TIMEOUT_MS)
        assertNotNull("layout menu option '$prettyName' never appeared", option)
        option!!.click()
        assertTrue(
            "calendar view did not switch to '$prettyName' ($shortLabel)",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.desc("$CALENDAR_VIEW_PREFIX$prettyName")) != null &&
                    device.findObject(By.text(shortLabel)) != null
            },
        )
    }

    fun openSettings() {
        val settings = waitFor(By.desc(SETTINGS_DESCRIPTION), CONTENT_TIMEOUT_MS)
        assertNotNull("settings action never appeared", settings)
        settings!!.click()
        assertNotNull(
            "settings screen never opened",
            waitFor(By.text(SETTINGS_TITLE), CONTENT_TIMEOUT_MS),
        )
    }

    fun openAddEvent() {
        val add = waitFor(By.desc(ADD_DESCRIPTION), CONTENT_TIMEOUT_MS)
        assertNotNull("add FAB never appeared", add)
        add!!.click()
        assertNotNull(
            "event editor never opened",
            waitFor(By.text(TITLE_LABEL), CONTENT_TIMEOUT_MS),
        )
    }

    fun clickSave() {
        val save = findActionButton(SAVE_DESCRIPTION)
        assertNotNull("save action never appeared", save)
        save!!.click()
    }

    fun clickEdit() {
        val edit = findActionButton(EDIT_DESCRIPTION)
        assertNotNull("edit action never appeared", edit)
        edit!!.click()
    }

    fun clickDelete() {
        val delete = findActionButton(DELETE_DESCRIPTION)
        assertNotNull("delete action never appeared", delete)
        delete!!.click()
    }

    fun clickBack() {
        val back = findActionButton(BACK_DESCRIPTION)
        if (back != null) {
            back.click()
        } else {
            device.pressBack()
        }
    }

    fun findActionButton(desc: String): UiObject2? =
        waitFor(
            By.pkg(packageName).clickable(true).hasDescendant(By.desc(desc)),
            SHORT_TIMEOUT_MS,
        ) ?: waitFor(By.pkg(packageName).desc(desc), SHORT_TIMEOUT_MS)

    fun findEvent(
        title: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        var found: UiObject2? = null
        pollUntil(timeoutMs) {
            found = device.findObject(By.text(title))
                ?: device.findObject(By.textContains(title))
                ?: device.findObject(By.descContains(title))
            found != null
        }
        return found
    }

    fun dismissImeIfOpen(waitForOpenMs: Long = 0L) {
        if (waitForOpenMs > 0L) {
            pollUntil(waitForOpenMs) {
                instrumentation.uiAutomation.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            }
        }
        val imeOpen =
            instrumentation.uiAutomation.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        if (!imeOpen) return
        device.pressBack()
        pollUntil(1_500L) {
            instrumentation.uiAutomation.windows.none { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        }
    }

    fun setLabeledField(
        label: String,
        value: String,
    ) {
        assertNotNull(
            "field label '$label' never appeared",
            scrollUntilVisible(By.text(label)),
        )
        val field = findEditTextForLabel(label)
        assertNotNull("EditText for '$label' never appeared", field)
        field!!.click()
        field.setText(value)
        dismissImeIfOpen(waitForOpenMs = 800L)
    }

    fun findEditTextForLabel(label: String): UiObject2? {
        device.findObject(By.clazz(EDIT_TEXT_CLASS).hasDescendant(By.text(label)))?.let { return it }
        val labelObj = device.findObject(By.text(label))
        if (labelObj != null) {
            var parent = labelObj.parent
            repeat(3) {
                if (parent == null) return@repeat
                if (parent.className == EDIT_TEXT_CLASS) return parent
                parent.findObject(By.clazz(EDIT_TEXT_CLASS))?.let { return it }
                parent = parent.parent
            }
        }
        val fields = device.findObjects(By.clazz(EDIT_TEXT_CLASS))
        if (fields.isEmpty()) return null
        return if (label == LOCATION_LABEL) fields.last() else fields.first()
    }

    fun findEditTextInDialog(dialogTitle: String): UiObject2? {
        val titleNode = waitFor(By.text(dialogTitle), CONTENT_TIMEOUT_MS) ?: return null
        var parent = titleNode.parent
        repeat(6) {
            val current = parent ?: return@repeat
            current.findObject(By.clazz(EDIT_TEXT_CLASS))?.let { return it }
            parent = current.parent
        }
        return device.findObject(By.clazz(EDIT_TEXT_CLASS))
    }

    fun toggleAllDaySwitch() {
        val labelObj =
            waitFor(By.text(ALL_DAY_LABEL), SHORT_TIMEOUT_MS)
                ?: run {
                    scrollUp()
                    scrollUntilVisible(By.text(ALL_DAY_LABEL))
                }
        assertNotNull("All-day label never appeared", labelObj)
        var switchObj: UiObject2? = null
        var parent = labelObj!!.parent
        repeat(3) {
            if (switchObj != null) return@repeat
            val current = parent ?: return@repeat
            switchObj = current.findObject(By.checkable(true))
            parent = current.parent
        }
        val target = switchObj ?: device.findObject(By.checkable(true))
        assertNotNull("All-day switch never appeared", target)
        target!!.click()
    }

    fun scrollDown() {
        val x = device.displayWidth / 2
        val startY = device.displayHeight * 45 / 100
        val endY = device.displayHeight * 15 / 100
        device.swipe(x, startY, x, endY, SCROLL_STEPS)
        SystemClock.sleep(300L)
    }

    fun scrollUp() {
        val x = device.displayWidth / 2
        val startY = device.displayHeight * 18 / 100
        val endY = device.displayHeight * 48 / 100
        device.swipe(x, startY, x, endY, SCROLL_STEPS)
        SystemClock.sleep(300L)
    }

    fun scrollUntilVisible(
        selector: BySelector,
        maxSwipes: Int = 6,
    ): UiObject2? {
        waitFor(selector, SHORT_TIMEOUT_MS)?.let { return it }
        repeat(maxSwipes) {
            scrollDown()
            waitFor(selector, 1_000L)?.let { return it }
        }
        clearAccessibilityCache()
        return device.findObject(selector)
    }

    fun pollUntil(
        timeoutMs: Long,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            if (condition()) return true
            SystemClock.sleep(POLL_MS)
        }
        clearAccessibilityCache()
        return condition()
    }

    fun waitAny(
        timeoutMs: Long,
        vararg texts: String,
    ): String? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            for (text in texts) {
                if (device.findObject(By.text(text)) != null) return text
            }
            SystemClock.sleep(POLL_MS)
        }
        return null
    }

    fun monthYearHeader(date: LocalDate): String {
        val shortMonth = localizedMonthNames(DateNameStyle.SHORT)[date.month.number - 1]
        return "$shortMonth ${date.year}"
    }

    fun formattedWeekdayDate(date: LocalDate): String = DateString.dateWeekday(date)

    private fun syncCalendarUri(accountName: String): Uri =
        CalendarContract.Calendars.CONTENT_URI
            .buildUpon()
            .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
            .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, accountName)
            .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            .build()

    companion object {
        @Volatile
        private var permissionsGranted = false

        val FIXED_DATE = LocalDate(2026, 6, 15)
        val FIXED_NEXT_MONTH = LocalDate(2026, 7, 15)

        const val CONTENT_TIMEOUT_MS = 15_000L
        const val SHORT_TIMEOUT_MS = 4_000L
        const val GATE_TIMEOUT_MS = 4_000L
        const val POLL_MS = 200L
        const val SCROLL_STEPS = 18

        const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        const val DEFAULT_CALENDAR_NAME = "My Calendar"

        const val CALENDAR_VIEW_PREFIX = "Calendar view: "
        const val GO_TO_DATE_PREFIX = "Go to date, "
        const val GO_TO_DATE_BUTTON = "Go to date"

        const val ADD_DESCRIPTION = "Add"
        const val SAVE_DESCRIPTION = "Save"
        const val EDIT_DESCRIPTION = "Edit"
        const val DELETE_DESCRIPTION = "Delete"
        const val SETTINGS_DESCRIPTION = "Settings"
        const val TODAY_DESCRIPTION = "Today"
        const val BACK_DESCRIPTION = "Back"
        const val CLOSE_DESCRIPTION = "Close"
        const val SCHEDULE_DESCRIPTION = "Schedule"
        const val DOWNLOAD_DESCRIPTION = "Download"

        const val SETTINGS_TITLE = "Settings"
        const val TITLE_LABEL = "Title"
        const val LOCATION_LABEL = "Location"
        const val ALL_DAY_LABEL = "All-day"
        const val EDIT_TEXT_CLASS = "android.widget.EditText"

        const val OK_BUTTON = "OK"
        const val CANCEL_BUTTON = "Cancel"
        const val CLOSE_BUTTON = "Close"
        const val CREATE_BUTTON = "Create"
        const val SAVE_BUTTON = "Save"
        const val ADD_BUTTON = "Add"
        const val DELETE_BUTTON = "Delete"
        const val RENAME_BUTTON = "Rename"
        const val REMOVE_BUTTON = "Remove"

        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
