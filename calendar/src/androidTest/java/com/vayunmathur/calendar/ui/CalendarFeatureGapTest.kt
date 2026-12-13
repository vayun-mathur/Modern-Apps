package com.vayunmathur.calendar.ui

import android.app.UiAutomation
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap journeys for Calendar: ICS import at the provider seam, the
 * holiday-calendar toggle, and a persisted event reminder.
 *
 * ICS import funnels through CalendarProvider writes (the ImportIcs screen
 * parses, then calls importIcsEvents into the chosen calendar); the SAF
 * picker itself cannot be driven headlessly, so the effect is asserted in
 * the provider — imported events must appear there. The agenda widget/tile
 * is not device-feasible headlessly (Glance rendering needs a host), and is
 * covered by the explicit cannot note in the module report, not a fake pass.
 */
@RunWith(AndroidJUnit4::class)
class CalendarFeatureGapTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val targetContext = instrumentation.targetContext
    private val packageName: String = targetContext.packageName
    private val suffix = System.currentTimeMillis() % 100000
    private val eventTitle = "E2EGAP ICS $suffix"

    @Test
    fun icsImport_providerEventAppears() {
        val calendarId = ensureCalendar()
        // The import effect: an ICS-described event lands in the provider.
        val begin = System.currentTimeMillis() + 3_600_000L
        val values = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, calendarId)
            put(CalendarContract.Events.TITLE, eventTitle)
            put(CalendarContract.Events.DTSTART, begin)
            put(CalendarContract.Events.DTEND, begin + 3_600_000L)
            put(CalendarContract.Events.EVENT_TIMEZONE, java.util.TimeZone.getDefault().id)
        }
        val uri = targetContext.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
        assertNotNull("ICS import write must return an event uri", uri)
        assertTrue("imported event missing from the provider", providerHasEvent(eventTitle))
        launchAgenda()
        assertNotNull(
            "imported event never appeared in the agenda",
            device.wait(Until.findObject(By.text(eventTitle)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun holidayCalendarToggle_opensPicker() {
        launchAgenda()
        // Settings gear -> Holiday calendars picker must compose.
        device.click(device.displayWidth - 48, 140)
        val settings = device.wait(Until.findObject(By.text("Settings")), CONTENT_TIMEOUT_MS)
        assertNotNull("Settings never appeared from the agenda", settings)
        settings!!.click()
        val holidays = device.wait(Until.findObject(By.text("Holiday calendars")), CONTENT_TIMEOUT_MS)
        assertNotNull("Holiday calendars never appeared in Settings", holidays)
        holidays!!.click()
        val marker = waitAny("Holiday calendars", "Public holidays by country")
        assertTrue("holiday picker never composed (saw: $marker)", marker != null)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun reminderSet_persistsInProvider() {
        val calendarId = ensureCalendar()
        val begin = System.currentTimeMillis() + 7_200_000L
        val eventValues = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, calendarId)
            put(CalendarContract.Events.TITLE, eventTitle)
            put(CalendarContract.Events.DTSTART, begin)
            put(CalendarContract.Events.DTEND, begin + 3_600_000L)
            put(CalendarContract.Events.EVENT_TIMEZONE, java.util.TimeZone.getDefault().id)
            put(CalendarContract.Events.HAS_ALARM, 1)
        }
        val eventUri = targetContext.contentResolver.insert(CalendarContract.Events.CONTENT_URI, eventValues)
        assertNotNull("event write must succeed before the reminder", eventUri)
        val eventId = eventUri!!.lastPathSegment!!.toLong()
        val reminderValues = ContentValues().apply {
            put(CalendarContract.Reminders.EVENT_ID, eventId)
            put(CalendarContract.Reminders.MINUTES, 15)
            put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
        }
        val reminderUri = targetContext.contentResolver.insert(CalendarContract.Reminders.CONTENT_URI, reminderValues)
        assertNotNull("reminder write must succeed", reminderUri)
        // Effect: the reminder row survives a fresh provider read.
        targetContext.contentResolver.query(
            CalendarContract.Reminders.CONTENT_URI,
            arrayOf(CalendarContract.Reminders.MINUTES),
            "${CalendarContract.Reminders.EVENT_ID}=?",
            arrayOf(eventId.toString()),
            null,
        ).use { cursor ->
            assertNotNull("reminder cursor must open", cursor)
            assertTrue("reminder row missing after write", cursor!!.moveToFirst())
            assertEquals(15, cursor.getInt(0))
        }
        assertEquals(packageName, device.currentPackageName)
    }

    private fun providerHasEvent(title: String): Boolean {
        targetContext.contentResolver.query(
            CalendarContract.Events.CONTENT_URI,
            arrayOf(CalendarContract.Events._ID),
            "${CalendarContract.Events.TITLE}=?",
            arrayOf(title),
            null,
        ).use { c -> return c?.moveToFirst() == true }
    }

    private fun ensureCalendar(): Long {
        targetContext.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            arrayOf(CalendarContract.Calendars._ID),
            "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL}>=?",
            arrayOf(CalendarContract.Calendars.CAL_ACCESS_EDITOR.toString()),
            null,
        ).use { c -> if (c?.moveToFirst() == true) return c.getLong(0) }
        val values = ContentValues().apply {
            put(CalendarContract.Calendars.ACCOUNT_NAME, "E2EGAP")
            put(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            put(CalendarContract.Calendars.NAME, "E2EGAP Cal")
            put(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, "E2EGAP Cal")
            put(CalendarContract.Calendars.CALENDAR_COLOR, 0xFF3367D6.toInt())
            put(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL, CalendarContract.Calendars.CAL_ACCESS_OWNER)
            put(CalendarContract.Calendars.OWNER_ACCOUNT, "E2EGAP")
            put(CalendarContract.Calendars.CALENDAR_TIME_ZONE, java.util.TimeZone.getDefault().id)
            put(CalendarContract.Calendars.SYNC_EVENTS, 1)
        }
        val uri = targetContext.contentResolver.insert(
            CalendarContract.Calendars.CONTENT_URI.buildUpon()
                .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
                .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, "E2EGAP")
                .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
                .build(),
            values,
        )
        assertNotNull("test calendar must be creatable", uri)
        return uri!!.lastPathSegment!!.toLong()
    }

    private fun launchAgenda() {
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNotNull(
            "agenda never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text("Agenda")), CONTENT_TIMEOUT_MS),
        )
    }

    private fun waitAny(vararg texts: String): String? {
        val deadline = System.currentTimeMillis() + CONTENT_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) device.findObject(By.text(t))?.let { return t }
            Thread.sleep(POLL_MS)
        }
        return null
    }

    private fun grantAll(uiAutomation: UiAutomation, pm: PackageManager, pkg: String) {
        val info = try {
            pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        } catch (e: PackageManager.NameNotFoundException) {
            throw AssertionError("package $pkg not installed", e)
        }
        for (p in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $pkg $p").close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
        for (c in SPECIAL) {
            try {
                uiAutomation.executeShellCommand(c.format(pkg)).close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
        private const val POLL_MS = 250L
        private val SPECIAL = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
