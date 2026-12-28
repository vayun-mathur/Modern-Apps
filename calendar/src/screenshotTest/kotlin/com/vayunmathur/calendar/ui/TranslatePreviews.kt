package com.vayunmathur.calendar.ui

import android.provider.CalendarContract
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.calendar.R
import com.vayunmathur.calendar.Route
import com.vayunmathur.calendar.data.Calendar
import com.vayunmathur.calendar.data.Event
import com.vayunmathur.calendar.data.Instance
import com.vayunmathur.calendar.domain.RRule
import com.vayunmathur.calendar.domain.RecurrenceParams
import com.vayunmathur.calendar.platform.CalendarActions
import com.vayunmathur.calendar.platform.CalendarUiState
import com.vayunmathur.calendar.platform.CalendarViewModel
import com.vayunmathur.calendar.platform.EventActions
import com.vayunmathur.calendar.platform.EventUiState
import com.vayunmathur.calendar.platform.SettingsActions
import com.vayunmathur.calendar.platform.SettingsUiState
import com.vayunmathur.calendar.platform.describe
import com.vayunmathur.calendar.ui.dialogs.COLOR_SWATCHES
import com.vayunmathur.calendar.ui.dialogs.CalendarPickerDialogContent
import com.vayunmathur.calendar.ui.dialogs.CalendarSetDateDialog
import com.vayunmathur.calendar.ui.dialogs.RecurrenceDialog
import com.vayunmathur.calendar.ui.dialogs.SettingsAddCalendarDialogContent
import com.vayunmathur.calendar.ui.dialogs.SettingsChangeColorDialogContent
import com.vayunmathur.calendar.ui.dialogs.SettingsDefaultRemindersDialogContent
import com.vayunmathur.calendar.ui.dialogs.SettingsDeleteCalendarDialogContent
import com.vayunmathur.calendar.ui.dialogs.SettingsRenameCalendarDialogContent
import com.vayunmathur.calendar.ui.dialogs.TimezonePickerDialogContent
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.DetailScaffold
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconSave
import com.vayunmathur.library.ui.LabeledTextField
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.PermissionWall
import com.vayunmathur.library.ui.RadioButton
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Switch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberOdfMarkdownEditorController
import com.vayunmathur.library.util.LocalNavResultRegistry
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.NavResultRegistry
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

private val TODAY = LocalDate(2026, 3, 9)
private val NEXT_DAY = LocalDate(2026, 3, 10)
private val UNTIL_DATE = LocalDate(2026, 6, 30)
private val ZONE = TimeZone.currentSystemDefault()

private fun at(
    date: LocalDate,
    hour: Int,
): Long = LocalDateTime(date, LocalTime(hour, 0)).toInstant(ZONE).toEpochMilliseconds()

private val PERSONAL_CAL =
    Calendar(
        id = 1,
        accountName = "Personal",
        displayName = "Personal",
        color = 0xFF4285F4.toInt(),
        accessLevel = CalendarContract.Calendars.CAL_ACCESS_OWNER,
        visible = true,
    )

private val WORK_CAL =
    Calendar(
        id = 2,
        accountName = "Personal",
        displayName = "Work",
        color = 0xFFEA4335.toInt(),
        accessLevel = CalendarContract.Calendars.CAL_ACCESS_OWNER,
        visible = true,
    )

private val LOCAL_UNACCOUNTED_CAL =
    Calendar(
        id = 3,
        accountName = "",
        displayName = "Offline Calendar",
        color = 0xFF0B8043.toInt(),
        accessLevel = CalendarContract.Calendars.CAL_ACCESS_OWNER,
        visible = true,
    )

private val READONLY_CAL =
    Calendar(
        id = 4,
        accountName = "Holidays",
        displayName = "United States holidays",
        color = 0xFF0B8043.toInt(),
        accessLevel = CalendarContract.Calendars.CAL_ACCESS_READ,
        visible = true,
    )

private fun fixtureEvent(
    id: Long,
    title: String,
    startDate: LocalDate = TODAY,
    endDate: LocalDate = TODAY,
    startHour: Int = 9,
    endHour: Int = 10,
    rrule: RRule? = null,
    rdate: List<LocalDate> = emptyList(),
    reminders: List<Int> = emptyList(),
    location: String = "",
    description: String = "",
) = Event(
    id = id,
    calendarID = WORK_CAL.id,
    title = title,
    description = description,
    location = location,
    color = null,
    start = at(startDate, startHour),
    end = at(endDate, endHour),
    timezone = ZONE.id,
    allDay = false,
    rrule = rrule,
    rdate = rdate,
    reminders = reminders,
)

private fun fixtureInstance(event: Event) =
    Instance(
        id = 200 + (event.id ?: 1L),
        eventID = event.id ?: 1L,
        begin = event.start,
        end = event.end,
        timezone = event.timezone,
        allDay = event.allDay,
        eventTitle = event.title,
        color = WORK_CAL.color,
        rrule = event.rrule,
    )

private val SAMPLE_ZONES =
    listOf(
        "America/Los_Angeles" to "UTC-08:00",
        "America/New_York" to "UTC-05:00",
        "Europe/London" to "UTC+00:00",
        "Asia/Tokyo" to "UTC+09:00",
    )

@Composable
private fun PreviewNavHost(content: @Composable (NavBackStack<Route>) -> Unit) {
    val backStack = remember { NavBackStack<Route>(listOf(Route.Calendar)) }
    val registry = remember { NavResultRegistry() }
    CompositionLocalProvider(LocalNavResultRegistry provides registry) {
        content(backStack)
    }
}

@Composable
private fun InlineMenuSurface(
    items: List<String>,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        tonalElevation = 6.dp,
        shadowElevation = 6.dp,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(vertical = 8.dp)) {
            items.forEach { label ->
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        }
    }
}

@Composable
private fun SnackbarOverlayStack(
    messages: List<String>,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        messages.forEach { message ->
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(4.dp),
                color = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                shadowElevation = 6.dp,
            ) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                )
            }
        }
    }
}

/**
 * Non-store translation-context previews (`group = "translate"`) covering every
 * translatable UI string in `:calendar` with exact red-box captures in
 * `metadata_data/photos/calendar/strings.json`.
 */
@OptIn(ExperimentalMaterial3Api::class)
class TranslatePreviews {
    @PreviewTest
    @Preview(name = "90-layout-agenda", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90LayoutAgenda() {
        DynamicTheme(darkTheme = true) {
            CalendarLoadingScreen(dateViewing = TODAY, layout = CalendarViewModel.CalendarLayout.Agenda)
        }
    }

    @PreviewTest
    @Preview(name = "91-layout-day", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91LayoutDay() {
        DynamicTheme(darkTheme = true) {
            CalendarLoadingScreen(dateViewing = TODAY, layout = CalendarViewModel.CalendarLayout.Day)
        }
    }

    @PreviewTest
    @Preview(name = "92-layout-work-week", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92LayoutWorkWeek() {
        DynamicTheme(darkTheme = true) {
            CalendarLoadingScreen(dateViewing = TODAY, layout = CalendarViewModel.CalendarLayout.WorkWeek)
        }
    }

    @PreviewTest
    @Preview(name = "93-layout-full-week", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93LayoutFullWeek() {
        DynamicTheme(darkTheme = true) {
            CalendarLoadingScreen(dateViewing = TODAY, layout = CalendarViewModel.CalendarLayout.FullWeek)
        }
    }

    @PreviewTest
    @Preview(name = "94-layout-month-agenda", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94LayoutMonthAgenda() {
        DynamicTheme(darkTheme = true) {
            CalendarLoadingScreen(dateViewing = TODAY, layout = CalendarViewModel.CalendarLayout.MonthAgenda)
        }
    }

    @PreviewTest
    @Preview(name = "95-layout-work-week-summary", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95LayoutWorkWeekSummary() {
        DynamicTheme(darkTheme = true) {
            CalendarLoadingScreen(dateViewing = TODAY, layout = CalendarViewModel.CalendarLayout.WorkWeekSummary)
        }
    }

    @PreviewTest
    @Preview(name = "96-layout-full-week-summary", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96LayoutFullWeekSummary() {
        DynamicTheme(darkTheme = true) {
            CalendarLoadingScreen(dateViewing = TODAY, layout = CalendarViewModel.CalendarLayout.FullWeekSummary)
        }
    }

    @PreviewTest
    @Preview(name = "97-layout-work-week-compact", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97LayoutWorkWeekCompact() {
        DynamicTheme(darkTheme = true) {
            CalendarLoadingScreen(dateViewing = TODAY, layout = CalendarViewModel.CalendarLayout.WorkWeekCompact)
        }
    }

    @PreviewTest
    @Preview(name = "98-layout-full-week-compact", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98LayoutFullWeekCompact() {
        DynamicTheme(darkTheme = true) {
            CalendarLoadingScreen(dateViewing = TODAY, layout = CalendarViewModel.CalendarLayout.FullWeekCompact)
        }
    }

    @PreviewTest
    @Preview(name = "99-settings-light-no-account", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99SettingsLightNoAccount() {
        DynamicTheme(darkTheme = true) {
            SettingsScreen(
                state =
                    SettingsUiState(
                        calendars = listOf(LOCAL_UNACCOUNTED_CAL),
                        calendarVisibility = mapOf(LOCAL_UNACCOUNTED_CAL.id to true),
                        layout = CalendarViewModel.CalendarLayout.Month,
                        themeMode = CalendarViewModel.ThemeMode.Light,
                    ),
                actions = SettingsActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "100-settings-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview100SettingsEmpty() {
        DynamicTheme(darkTheme = true) {
            SettingsScreen(
                state =
                    SettingsUiState(
                        calendars = emptyList(),
                        layout = CalendarViewModel.CalendarLayout.Month,
                        themeMode = CalendarViewModel.ThemeMode.System,
                    ),
                actions = SettingsActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "101-settings-system-theme", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview101SettingsSystemTheme() {
        DynamicTheme(darkTheme = true) {
            SettingsScreen(
                state =
                    SettingsUiState(
                        calendars = listOf(PERSONAL_CAL),
                        calendarVisibility = mapOf(PERSONAL_CAL.id to true),
                        layout = CalendarViewModel.CalendarLayout.Month,
                        themeMode = CalendarViewModel.ThemeMode.System,
                    ),
                actions = SettingsActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "102-event-multiday-reminders", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview102EventMultidayReminders() {
        val multiDayEvent =
            fixtureEvent(
                id = 10,
                title = "",
                startDate = TODAY,
                endDate = NEXT_DAY,
                startHour = 9,
                endHour = 17,
                rdate = listOf(LocalDate(2026, 3, 12), LocalDate(2026, 3, 19)),
                reminders = listOf(1440),
                location = "Meeting Room B",
            )
        DynamicTheme(darkTheme = true) {
            val missingCalendar =
                Calendar(
                    id = 99,
                    accountName = "",
                    displayName = stringResource(R.string.calendar_not_found),
                    color = 0xFF808080.toInt(),
                    accessLevel = 0,
                    visible = false,
                )
            EventScreen(
                state =
                    EventUiState(
                        event = multiDayEvent,
                        calendar = missingCalendar,
                        instance = fixtureInstance(multiDayEvent),
                    ),
                actions = EventActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "103-event-not-found", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview103EventNotFound() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = "",
                onNavigateBack = {},
            ) { paddingValues ->
                EmptyState(
                    title = stringResource(R.string.event_not_found),
                    modifier = Modifier.fillMaxSize().padding(paddingValues),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "104-event-delete-menu", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview104EventDeleteMenu() {
        val recurringEvent =
            fixtureEvent(
                id = 11,
                title = "Weekly planning",
                rrule = RRule.EveryXWeeks(1, listOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY), RRule.EndCondition.Never),
                location = "Conference Room A",
            )
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                EventScreen(
                    state =
                        EventUiState(
                            event = recurringEvent,
                            calendar = WORK_CAL,
                            instance = fixtureInstance(recurringEvent),
                        ),
                    actions = EventActions.Noop,
                )
                InlineMenuSurface(
                    items =
                        listOf(
                            stringResource(R.string.delete_this_event),
                            stringResource(R.string.delete_all_events),
                        ),
                    modifier = Modifier.align(Alignment.TopEnd).padding(top = 56.dp, end = 12.dp),
                )
                SnackbarOverlayStack(
                    messages = listOf(stringResource(R.string.no_app_found)),
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "105-detail-placeholder", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview105DetailPlaceholder() {
        DynamicTheme(darkTheme = true) {
            CalendarDetailPlaceholder(
                dateViewing = TODAY,
                onCreateEvent = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "106-permission-gate", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview106PermissionGate() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = "") { paddingValues ->
                PermissionWall(
                    title = stringResource(R.string.please_grant_calendar_permission),
                    actionLabel = stringResource(R.string.ok),
                    onRequest = {},
                    modifier = Modifier.fillMaxSize().padding(paddingValues),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "107-edit-event-new", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview107EditEventNew() {
        DynamicTheme(darkTheme = true) {
            PreviewNavHost { backStack ->
                val controller = rememberOdfMarkdownEditorController(initialMarkdown = "") {}
                DetailScaffold(
                    title = "",
                    onNavigateBack = {},
                    actions = {
                        IconButton(onClick = {}) { IconSave() }
                    },
                ) {
                    LabeledTextField(
                        value = "",
                        onValueChange = {},
                        label = stringResource(R.string.label_title),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    )
                    Item(
                        { Box(Modifier.size(24.dp).background(Color(WORK_CAL.color))) },
                        { Text(stringResource(R.string.select_calendar)) },
                        {},
                    )
                    EditEventDescription(
                        descriptionText = "",
                        descriptionController = controller,
                    )
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    EditEventDateTimeSection(
                        allDay = false,
                        onAllDay = {},
                        startDate = TODAY,
                        endDate = TODAY,
                        startTime = LocalTime(9, 0),
                        endTime = LocalTime(10, 0),
                        timezone = "America/Los_Angeles",
                        rruleObj = null,
                        rdateObj = emptyList(),
                        repeatSummary = "",
                        onRecurrence = { _, _ -> },
                        backStack = backStack,
                        startDateKey = "startDate",
                        endDateKey = "endDate",
                        startTimeKey = "startTime",
                        endTimeKey = "endTime",
                        recurrenceKey = "recurrence",
                        timezoneKey = "timezone",
                    )
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    EditEventReminders(
                        reminders = listOf(0, 60, 1440),
                        onReminders = {},
                        backStack = backStack,
                        customReminderKey = "customReminder",
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "108-edit-event-recurring", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview108EditEventRecurring() {
        DynamicTheme(darkTheme = true) {
            PreviewNavHost { backStack ->
                Box(Modifier.fillMaxSize()) {
                    DetailScaffold(
                        title = "",
                        onNavigateBack = {},
                        actions = {
                            IconButton(onClick = {}) { IconSave() }
                        },
                    ) {
                        EditEventDateTimeSection(
                            allDay = false,
                            onAllDay = {},
                            startDate = TODAY,
                            endDate = TODAY,
                            startTime = LocalTime(9, 0),
                            endTime = LocalTime(10, 0),
                            timezone = "America/Los_Angeles",
                            rruleObj = RRule.EveryXDays(1, RRule.EndCondition.Never),
                            rdateObj = emptyList(),
                            repeatSummary = "",
                            onRecurrence = { _, _ -> },
                            backStack = backStack,
                            startDateKey = "startDate",
                            endDateKey = "endDate",
                            startTimeKey = "startTime",
                            endTimeKey = "endTime",
                            recurrenceKey = "recurrence",
                            timezoneKey = "timezone",
                        )
                        HorizontalDivider(Modifier.padding(vertical = 8.dp))
                        EditEventReminders(
                            reminders = listOf(15),
                            onReminders = {},
                            backStack = backStack,
                            customReminderKey = "customReminder",
                        )
                        HorizontalDivider(Modifier.padding(vertical = 8.dp))
                        LabeledTextField(
                            value = "",
                            onValueChange = {},
                            label = stringResource(R.string.label_location),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        )
                    }
                    InlineMenuSurface(
                        items =
                            listOf(
                                stringResource(R.string.save_this_event),
                                stringResource(R.string.save_this_and_following_events),
                                stringResource(R.string.save_all_events),
                            ),
                        modifier = Modifier.align(Alignment.TopEnd).padding(top = 56.dp, end = 12.dp),
                    )
                    InlineMenuSurface(
                        items = listOf(stringResource(R.string.reminder_custom)),
                        modifier = Modifier.align(Alignment.BottomStart).padding(start = 44.dp, bottom = 120.dp),
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "109-recurrence-weekly", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview109RecurrenceWeekly() {
        DynamicTheme(darkTheme = true) {
            PreviewNavHost { backStack ->
                RecurrenceDialog(
                    backStack = backStack,
                    resultKey = "recurrence",
                    startDate = TODAY,
                    initial =
                        RecurrenceParams(
                            freq = "weeks",
                            interval = 2,
                            daysOfWeek = listOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY),
                            endCondition = RRule.EndCondition.Until(UNTIL_DATE),
                        ),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "110-recurrence-monthly-day", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview110RecurrenceMonthlyDay() {
        DynamicTheme(darkTheme = true) {
            PreviewNavHost { backStack ->
                RecurrenceDialog(
                    backStack = backStack,
                    resultKey = "recurrence",
                    startDate = TODAY,
                    initial =
                        RecurrenceParams(
                            freq = "months",
                            interval = 1,
                            monthlyType = 0,
                            endCondition = RRule.EndCondition.Count(5),
                        ),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "111-recurrence-monthly-nth", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview111RecurrenceMonthlyNth() {
        DynamicTheme(darkTheme = true) {
            PreviewNavHost { backStack ->
                RecurrenceDialog(
                    backStack = backStack,
                    resultKey = "recurrence",
                    startDate = TODAY,
                    initial =
                        RecurrenceParams(
                            freq = "months",
                            interval = 1,
                            monthlyType = 1,
                            endCondition = RRule.EndCondition.Never,
                        ),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "112-recurrence-monthly-last", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview112RecurrenceMonthlyLast() {
        DynamicTheme(darkTheme = true) {
            PreviewNavHost { backStack ->
                RecurrenceDialog(
                    backStack = backStack,
                    resultKey = "recurrence",
                    startDate = TODAY,
                    initial =
                        RecurrenceParams(
                            freq = "months",
                            interval = 1,
                            monthlyType = 2,
                            endCondition = RRule.EndCondition.Never,
                        ),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "113-recurrence-yearly-month-day", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview113RecurrenceYearlyMonthDay() {
        DynamicTheme(darkTheme = true) {
            PreviewNavHost { backStack ->
                RecurrenceDialog(
                    backStack = backStack,
                    resultKey = "recurrence",
                    startDate = TODAY,
                    initial =
                        RecurrenceParams(
                            freq = "years",
                            interval = 1,
                            endCondition = RRule.EndCondition.Never,
                        ),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "114-recurrence-yearly-week", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview114RecurrenceYearlyWeek() {
        DynamicTheme(darkTheme = true) {
            PreviewNavHost { backStack ->
                RecurrenceDialog(
                    backStack = backStack,
                    resultKey = "recurrence",
                    startDate = TODAY,
                    initial =
                        RecurrenceParams(
                            freq = "years",
                            interval = 1,
                            byWeekNo = listOf(11),
                            endCondition = RRule.EndCondition.Never,
                        ),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "115-recurrence-yearly-day-of-year", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview115RecurrenceYearlyDayOfYear() {
        DynamicTheme(darkTheme = true) {
            PreviewNavHost { backStack ->
                RecurrenceDialog(
                    backStack = backStack,
                    resultKey = "recurrence",
                    startDate = TODAY,
                    initial =
                        RecurrenceParams(
                            freq = "years",
                            interval = 1,
                            byYearDay = listOf(68),
                            endCondition = RRule.EndCondition.Never,
                        ),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "116-recurrence-dates", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview116RecurrenceDates() {
        DynamicTheme(darkTheme = true) {
            PreviewNavHost { backStack ->
                RecurrenceDialog(
                    backStack = backStack,
                    resultKey = "recurrence",
                    startDate = TODAY,
                    initial = null,
                    initialDates = listOf(LocalDate(2026, 3, 16), LocalDate(2026, 3, 23)),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "117-recurrence-freq-menu", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview117RecurrenceFreqMenu() {
        DynamicTheme(darkTheme = true) {
            AlertDialog(
                onDismissRequest = {},
                title = { Text(stringResource(R.string.repeat)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.freq_days))
                        Text(stringResource(R.string.freq_weeks))
                        Text(stringResource(R.string.freq_months))
                        Text(stringResource(R.string.freq_years))
                    }
                },
                confirmButton = {
                    Button(onClick = {}) { Text(stringResource(R.string.ok)) }
                },
                dismissButton = {
                    Button(onClick = {}) { Text(stringResource(R.string.cancel)) }
                },
            )
        }
    }

    @PreviewTest
    @Preview(name = "118-import-ics-existing", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview118ImportIcsExisting() {
        val sampleEvents =
            listOf(
                fixtureEvent(20, "Morning standup", rrule = RRule.EveryXDays(1, RRule.EndCondition.Never)),
                fixtureEvent(21, "Water plants", rrule = RRule.EveryXDays(3, RRule.EndCondition.Never)),
                fixtureEvent(22, "Weekly sync", rrule = RRule.EveryXWeeks(1, emptyList(), RRule.EndCondition.Never)),
                fixtureEvent(23, "Biweekly retro", rrule = RRule.EveryXWeeks(2, emptyList(), RRule.EndCondition.Never)),
            )
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                AppScaffold(
                    title = stringResource(R.string.import_events),
                    onNavigateBack = {},
                ) { paddingValues ->
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().padding(paddingValues),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        item {
                            Text(
                                pluralStringResource(R.plurals.import_summary, sampleEvents.size, sampleEvents.size),
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        item {
                            Card(modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(16.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        RadioButton(selected = true, onClick = null)
                                        Spacer(Modifier.width(8.dp))
                                        Text(stringResource(R.string.import_to_existing_calendar))
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        RadioButton(selected = false, onClick = null)
                                        Spacer(Modifier.width(8.dp))
                                        Text(stringResource(R.string.create_new_calendar_option))
                                    }
                                }
                            }
                        }
                        item {
                            CalendarSelectorDropdown(
                                calendars = listOf(LOCAL_UNACCOUNTED_CAL, PERSONAL_CAL),
                                selectedCalendar = PERSONAL_CAL,
                                onCreateNew = {},
                                onSelect = {},
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        itemsIndexed(sampleEvents) { _, ev ->
                            EventCard(event = ev)
                        }
                    }
                }
                InlineMenuSurface(
                    items =
                        listOf(
                            stringResource(R.string.local_account),
                            stringResource(R.string.create_new_calendar),
                        ),
                    modifier = Modifier.align(Alignment.CenterEnd).padding(end = 16.dp),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "119-import-ics-rrule-variants", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview119ImportIcsRruleVariants() {
        val sampleEvents =
            listOf(
                fixtureEvent(30, "Rent due", rrule = RRule.EveryXMonths(1, 0, RRule.EndCondition.Never)),
                fixtureEvent(31, "Dental checkup", rrule = RRule.EveryXMonths(6, 0, RRule.EndCondition.Never)),
                fixtureEvent(32, "Anniversary", rrule = RRule.EveryXYears(1, RRule.EndCondition.Never)),
                fixtureEvent(33, "Biennial summit", rrule = RRule.EveryXYears(2, RRule.EndCondition.Never)),
                fixtureEvent(
                    34,
                    "Gym session",
                    rrule =
                        RRule.EveryXWeeks(
                            1,
                            listOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY),
                            RRule.EndCondition.Never,
                        ),
                ),
            )
        DynamicTheme(darkTheme = true) {
            val context = LocalContext.current
            AppScaffold(
                title = stringResource(R.string.import_events),
                onNavigateBack = {},
            ) { paddingValues ->
                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(paddingValues),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(sampleEvents) { _, ev ->
                        EventCard(event = ev)
                    }
                    item {
                        Card(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row {
                                    Text(RRule.EveryXDays(1, RRule.EndCondition.Never).describe(context))
                                    Text(pluralStringResource(R.plurals.rrule_count_suffix, 5, 5))
                                }
                                Row {
                                    Text(RRule.EveryXWeeks(1, emptyList(), RRule.EndCondition.Never).describe(context))
                                    Text(
                                        stringResource(R.string.rrule_until_suffix, DateString.dateWeekday(UNTIL_DATE)),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "120-import-ics-new-calendar", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview120ImportIcsNewCalendar() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.import_events),
                onNavigateBack = {},
            ) { paddingValues ->
                Column(
                    modifier = Modifier.fillMaxSize().padding(paddingValues).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            OutlinedTextField(
                                value = "Imported",
                                onValueChange = {},
                                label = { Text(stringResource(R.string.calendar_name)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(16.dp))
                            Text(stringResource(R.string.choose_color))
                            Spacer(Modifier.height(8.dp))
                            LazyRow {
                                itemsIndexed(COLOR_SWATCHES) { idx, c ->
                                    val desc =
                                        stringResource(
                                            R.string.a11y_color_option_format,
                                            idx + 1,
                                            COLOR_SWATCHES.size,
                                        )
                                    Box(
                                        modifier =
                                            Modifier
                                                .size(48.dp)
                                                .clip(CircleShape)
                                                .semantics { contentDescription = desc },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Box(
                                            modifier =
                                                Modifier
                                                    .size(40.dp)
                                                    .clip(CircleShape)
                                                    .background(Color(c))
                                                    .border(
                                                        1.dp,
                                                        MaterialTheme.colorScheme.outlineVariant,
                                                        CircleShape,
                                                    ),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "121-import-ics-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview121ImportIcsEmpty() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.import_events),
                onNavigateBack = {},
            ) { paddingValues ->
                EmptyState(
                    title = stringResource(R.string.no_events_found),
                    modifier = Modifier.fillMaxSize().padding(paddingValues),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "122-goto-date-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview122GotoDateDialog() {
        DynamicTheme(darkTheme = true) {
            PreviewNavHost { backStack ->
                CalendarSetDateDialog(backStack = backStack, dateViewingEpochDays = TODAY)
            }
        }
    }

    @PreviewTest
    @Preview(name = "123-calendar-picker-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview123CalendarPickerDialog() {
        DynamicTheme(darkTheme = true) {
            CalendarPickerDialogContent(
                calendars = listOf(LOCAL_UNACCOUNTED_CAL, PERSONAL_CAL, WORK_CAL),
                onSelect = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "124-calendar-picker-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview124CalendarPickerEmpty() {
        DynamicTheme(darkTheme = true) {
            CalendarPickerDialogContent(
                calendars = listOf(READONLY_CAL),
                onSelect = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "125-settings-add-calendar", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview125SettingsAddCalendar() {
        DynamicTheme(darkTheme = true) {
            SettingsAddCalendarDialogContent(
                onCreate = { _, _ -> },
                onDismiss = {},
                initialDisplayName = "Family",
            )
        }
    }

    @PreviewTest
    @Preview(name = "126-settings-change-color", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview126SettingsChangeColor() {
        DynamicTheme(darkTheme = true) {
            SettingsChangeColorDialogContent(
                calendarKey = PERSONAL_CAL.id,
                initialColor = PERSONAL_CAL.color,
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "127-settings-default-reminders", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview127SettingsDefaultReminders() {
        DynamicTheme(darkTheme = true) {
            SettingsDefaultRemindersDialogContent(
                calendarId = WORK_CAL.id,
                calendarName = WORK_CAL.displayName,
                initialSelected = setOf(0, 15, 60, 1440),
                onSave = { _, _ -> },
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "128-settings-delete-named", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview128SettingsDeleteNamed() {
        DynamicTheme(darkTheme = true) {
            SettingsDeleteCalendarDialogContent(
                displayName = WORK_CAL.displayName,
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "129-settings-delete-unnamed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview129SettingsDeleteUnnamed() {
        DynamicTheme(darkTheme = true) {
            SettingsDeleteCalendarDialogContent(
                displayName = "",
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "130-settings-rename-calendar", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview130SettingsRenameCalendar() {
        DynamicTheme(darkTheme = true) {
            SettingsRenameCalendarDialogContent(
                initialName = WORK_CAL.displayName,
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "131-timezone-picker", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview131TimezonePicker() {
        DynamicTheme(darkTheme = true) {
            TimezonePickerDialogContent(
                zoneWithOffset = SAMPLE_ZONES,
                onSelect = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "132-timezone-picker-no-results", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview132TimezonePickerNoResults() {
        DynamicTheme(darkTheme = true) {
            TimezonePickerDialogContent(
                zoneWithOffset = SAMPLE_ZONES,
                onSelect = {},
                onDismiss = {},
                initialQuery = "Atlantis",
            )
        }
    }

    @PreviewTest
    @Preview(name = "133-holiday-calendars-busy", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview133HolidayCalendarsBusy() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.holiday_calendars),
                onNavigateBack = {},
                search =
                    ScaffoldSearch(
                        query = "",
                        onQueryChange = {},
                        placeholder = stringResource(R.string.search),
                    ),
            ) { paddingValues ->
                Column(Modifier.fillMaxSize().padding(paddingValues)) {
                    ListItem(
                        content = { Text("United States", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text("English") },
                        trailingContent = { Text(stringResource(R.string.loading)) },
                    )
                    HorizontalDivider()
                    ListItem(
                        content = { Text("Canada", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        trailingContent = { Switch(checked = false, onCheckedChange = {}) },
                    )
                    HorizontalDivider()
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "134-holiday-language-picker", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview134HolidayLanguagePicker() {
        DynamicTheme(darkTheme = true) {
            AlertDialog(
                onDismissRequest = {},
                title = { Text(stringResource(R.string.choose_language)) },
                text = {
                    Column {
                        OutlinedTextField(
                            value = "",
                            onValueChange = {},
                            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                            label = { Text(stringResource(R.string.search)) },
                            singleLine = true,
                        )
                        Text("English", modifier = Modifier.padding(12.dp))
                        Text("French", modifier = Modifier.padding(12.dp))
                    }
                },
                confirmButton = {
                    Button(onClick = {}) { Text(stringResource(R.string.close)) }
                },
            )
        }
    }

    @PreviewTest
    @Preview(name = "135-event-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview135EventSnackbars() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                CalendarScreen(
                    state =
                        CalendarUiState(
                            layout = CalendarViewModel.CalendarLayout.Month,
                            dateViewing = TODAY,
                            today = TODAY,
                            calendars = mapOf(PERSONAL_CAL.id to PERSONAL_CAL, WORK_CAL.id to WORK_CAL),
                            calendarVisibility = mapOf(PERSONAL_CAL.id to true, WORK_CAL.id to true),
                        ),
                    actions = CalendarActions.Noop,
                )
                SnackbarOverlayStack(
                    messages =
                        listOf(
                            stringResource(R.string.event_save_failed),
                            stringResource(R.string.event_delete_failed),
                            stringResource(R.string.edit_occurrence_not_found),
                            stringResource(R.string.permission_exact_alarms_rationale),
                        ),
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "136-settings-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview136SettingsSnackbars() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                SettingsScreen(
                    state =
                        SettingsUiState(
                            calendars = listOf(PERSONAL_CAL, WORK_CAL),
                            calendarVisibility = mapOf(PERSONAL_CAL.id to true, WORK_CAL.id to true),
                            layout = CalendarViewModel.CalendarLayout.Month,
                            themeMode = CalendarViewModel.ThemeMode.Dark,
                        ),
                    actions = SettingsActions.Noop,
                )
                SnackbarOverlayStack(
                    messages =
                        listOf(
                            stringResource(R.string.export_ics_success),
                            stringResource(R.string.export_ics_failed_format, "permission denied"),
                            stringResource(R.string.import_ics_failed),
                            stringResource(R.string.calendar_update_failed),
                            stringResource(R.string.calendar_create_failed),
                        ),
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "137-settings-default-calendar", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview137SettingsDefaultCalendar() {
        DynamicTheme(darkTheme = true) {
            val defaultCalendar = PERSONAL_CAL.copy(displayName = stringResource(R.string.default_calendar_name))
            SettingsScreen(
                state =
                    SettingsUiState(
                        calendars = listOf(defaultCalendar),
                        calendarVisibility = mapOf(defaultCalendar.id to true),
                        layout = CalendarViewModel.CalendarLayout.Month,
                        themeMode = CalendarViewModel.ThemeMode.Dark,
                    ),
                actions = SettingsActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "138-layout-year", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview138LayoutYear() {
        DynamicTheme(darkTheme = true) {
            CalendarLoadingScreen(dateViewing = TODAY, layout = CalendarViewModel.CalendarLayout.Year)
        }
    }

    @PreviewTest
    @Preview(name = "139-settings-layout-year", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview139SettingsLayoutYear() {
        DynamicTheme(darkTheme = true) {
            SettingsScreen(
                state =
                    SettingsUiState(
                        calendars = listOf(PERSONAL_CAL, WORK_CAL),
                        calendarVisibility = mapOf(PERSONAL_CAL.id to true, WORK_CAL.id to true),
                        layout = CalendarViewModel.CalendarLayout.Year,
                        themeMode = CalendarViewModel.ThemeMode.Dark,
                    ),
                actions = SettingsActions.Noop,
            )
        }
    }
}
