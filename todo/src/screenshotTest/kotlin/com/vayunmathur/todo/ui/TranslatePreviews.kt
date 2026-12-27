package com.vayunmathur.todo.ui

import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Snackbar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DetailScaffold
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconCopy
import com.vayunmathur.library.ui.IconMove
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.util.LocalNavResultRegistry
import com.vayunmathur.library.util.NavResultRegistry
import com.vayunmathur.todo.R
import com.vayunmathur.todo.data.Todo
import com.vayunmathur.todo.data.TodoList
import com.vayunmathur.todo.domain.DueDates
import com.vayunmathur.todo.domain.HabitHeatmap
import com.vayunmathur.todo.domain.Recurrence
import com.vayunmathur.todo.domain.SortMode
import com.vayunmathur.todo.domain.TodoQuery
import com.vayunmathur.todo.domain.TodoRow
import com.vayunmathur.todo.domain.TodoView
import com.vayunmathur.todo.platform.TodoActions
import com.vayunmathur.todo.platform.TodoListActions
import com.vayunmathur.todo.platform.TodoListUiState
import com.vayunmathur.todo.platform.TodoUiState
import com.vayunmathur.todo.ui.dialogs.ListEditDialog
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.plus

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

private val ZONE = TimeZone.currentSystemDefault()
private val TODAY = LocalDate(2026, 10, 14)
private val NOW = DueDates.at(TODAY, LocalTime(9, 0), ZONE)
private fun day(offset: Int) = DueDates.startOfDay(TODAY.plus(offset, DateTimeUnit.DAY), ZONE)
private fun at(offset: Int, h: Int, m: Int = 0) = DueDates.at(TODAY.plus(offset, DateTimeUnit.DAY), LocalTime(h, m), ZONE)

private val NoopActivityResultRegistryOwner = object : ActivityResultRegistryOwner {
    override val activityResultRegistry: ActivityResultRegistry = object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?,
        ) = Unit
    }
}

private val NoopBulkActions = object : BulkActions {
    override fun clear() = Unit
    override fun selectAll() = Unit
    override fun complete() = Unit
    override fun delete() = Unit
    override fun move(listSyncId: String?) = Unit
    override fun reschedule(dueAt: Long?) = Unit
    override fun setPriority(priority: Int) = Unit
}

/**
 * Non-store-listing previews (`group = "translate"`) providing red-box screenshot context
 * in `metadata_data/photos/todo/strings.json` for every UI string not already shown in the
 * F-Droid store listing shots.
 */
@OptIn(ExperimentalMaterial3Api::class)
class TranslatePreviews {
    @Composable
    private fun WithLocals(content: @Composable () -> Unit) {
        CompositionLocalProvider(
            LocalNavResultRegistry provides remember { NavResultRegistry() },
            LocalActivityResultRegistryOwner provides NoopActivityResultRegistryOwner,
        ) {
            content()
        }
    }

    private val work = TodoList(
        id = 1,
        syncId = "work",
        name = "Work",
        color = 0xFF1E88E5.toInt(),
        icon = "work",
        sections = listOf("Q4", "Backlog"),
    )
    private val home = TodoList(id = 2, syncId = "home", name = "Home", color = 0xFF43A047.toInt(), icon = "home")
    private val grocery = TodoList(id = 3, syncId = "grocery", name = "Groceries", color = 0xFF00ACC1.toInt(), icon = "cart")
    private val lists = listOf(work, home)

    private fun buildListState(
        todos: List<Todo>,
        view: TodoView,
        sort: SortMode = SortMode.MANUAL,
        query: String = "",
        extraLists: List<TodoList> = lists,
        habitStreaks: Map<String, Int> = emptyMap(),
    ) = TodoListUiState(
        view = view,
        model = TodoQuery.build(
            TodoQuery.Input(
                todos = todos,
                lists = extraLists,
                view = view,
                query = query,
                sort = sort,
                now = NOW,
                zone = ZONE,
                habitStreaks = habitStreaks,
            ),
        ),
        lists = extraLists,
        searchQuery = query,
        sort = sort,
        now = NOW,
    )

    @PreviewTest
    @Preview(name = "90-list-buckets-meta", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90ListBucketsAndMeta() {
        val todos = listOf(
            Todo(id = 1, syncId = "b1", title = "", dueAt = day(-1), blockedBy = listOf("b2"), position = 1.0),
            Todo(id = 2, syncId = "b2", title = "Prepare slides", dueAt = day(3), listSyncId = "work", position = 2.0),
            Todo(id = 3, syncId = "b3", title = "Annual checkup", dueAt = day(30), position = 3.0),
            Todo(id = 4, syncId = "b4", title = "Organize garage", dueAt = null, position = 4.0),
        )
        DynamicTheme(darkTheme = true) {
            WithLocals {
                TodoListScreen(
                    state = buildListState(todos, TodoView.All, sort = SortMode.DUE),
                    actions = TodoListActions.Noop,
                    quickAddLeading = { VoiceInputButton(onResult = {}, forceVisible = true) },
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "91-list-sections", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91ListSections() {
        val todos = listOf(
            Todo(id = 1, syncId = "s1", title = "Triage inbox", listSyncId = "work", section = null, position = 1.0),
            Todo(id = 2, syncId = "s2", title = "Finalize roadmap", listSyncId = "work", section = "Q4", position = 2.0),
        )
        DynamicTheme(darkTheme = true) {
            WithLocals {
                TodoListScreen(
                    state = buildListState(todos, TodoView.InList("work")),
                    actions = TodoListActions.Noop,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "92-list-habits", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92ListHabits() {
        val todos = listOf(
            Todo(id = 1, syncId = "h1", title = "Meditate", dueAt = day(0), recurrence = Recurrence.Daily().serialize(), position = 1.0),
            Todo(id = 2, syncId = "h2", title = "Weekly review", dueAt = day(2), recurrence = Recurrence.Weekly().serialize(), position = 2.0),
            Todo(id = 3, syncId = "h3", title = "Pay bills", dueAt = day(10), recurrence = Recurrence.Monthly().serialize(), position = 3.0),
            Todo(id = 4, syncId = "h4", title = "Renew license", dueAt = day(60), recurrence = Recurrence.Yearly().serialize(), position = 4.0),
        )
        val streaks = mapOf("h1" to 7, "h2" to 3, "h3" to 2, "h4" to 1)
        val heatmap = HabitHeatmap.aggregate(
            habitLogDates = mapOf(
                "h1" to (0..18).filter { it != 4 && it != 11 }.map { TODAY.minus(it, DateTimeUnit.DAY) },
                "h2" to listOf(0, 2, 7, 9, 14, 21).map { TODAY.minus(it, DateTimeUnit.DAY) },
                "h3" to listOf(0, 5, 10, 20, 30).map { TODAY.minus(it, DateTimeUnit.DAY) },
                "h4" to listOf(0, 14).map { TODAY.minus(it, DateTimeUnit.DAY) },
            ),
            today = TODAY,
            totalHabits = todos.size,
        ).copy(bestCurrentStreak = 7)
        DynamicTheme(darkTheme = true) {
            WithLocals {
                TodoListScreen(
                    state = buildListState(todos, TodoView.Habits, habitStreaks = streaks)
                        .copy(habitHeatmap = heatmap),
                    actions = TodoListActions.Noop,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "93-list-grocery", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93ListGrocery() {
        val todos = listOf(
            Todo(id = 1, syncId = "g1", title = "2x Milk", tags = listOf("grocery"), position = 1.0),
            Todo(id = 2, syncId = "g2", title = "3 Apples", listSyncId = "grocery", position = 2.0),
        )
        DynamicTheme(darkTheme = true) {
            WithLocals {
                TodoListScreen(
                    state = buildListState(todos, TodoView.Grocery, extraLists = listOf(grocery)),
                    actions = TodoListActions.Noop,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "94-empty-nothing", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94EmptyNothing() {
        DynamicTheme(darkTheme = true) {
            WithLocals {
                TodoListScreen(
                    state = buildListState(emptyList(), TodoView.Inbox),
                    actions = TodoListActions.Noop,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "95-empty-search", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95EmptySearch() {
        DynamicTheme(darkTheme = true) {
            WithLocals {
                TodoListScreen(
                    state = buildListState(emptyList(), TodoView.Today, query = "invoice"),
                    actions = TodoListActions.Noop,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "96-empty-all-done", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96EmptyAllDone() {
        val todos = listOf(
            Todo(
                id = 1,
                syncId = "done1",
                title = "Send status update",
                done = true,
                completedAt = NOW - 3_600_000L,
                dueAt = day(0),
                position = 1.0,
            ),
        )
        DynamicTheme(darkTheme = true) {
            WithLocals {
                TodoListScreen(
                    state = buildListState(todos, TodoView.Today),
                    actions = TodoListActions.Noop,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "97-bulk-action-menu", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97BulkActionMenu() {
        val row1 = TodoRow(todo = Todo(id = 1, syncId = "m1", title = "Prepare slides", dueAt = day(0)))
        val row2 = TodoRow(todo = Todo(id = 2, syncId = "m2", title = "Book flight", dueAt = day(1)))
        DynamicTheme(darkTheme = true) {
            WithLocals {
                Box(Modifier.fillMaxSize()) {
                    LazyListScaffold(
                        topBar = { BulkActionBar(count = 2, actions = NoopBulkActions) },
                    ) {
                        item(key = "r1") {
                            TodoRowItem(
                                row = row1,
                                query = "",
                                now = NOW,
                                showList = false,
                                selected = true,
                                elevation = 0.dp,
                                callbacks = TodoRowCallbacks({}, {}, {}),
                                selectionMode = true,
                            )
                        }
                        item(key = "r2") {
                            TodoRowItem(
                                row = row2,
                                query = "",
                                now = NOW,
                                showList = false,
                                selected = true,
                                elevation = 0.dp,
                                callbacks = TodoRowCallbacks({}, {}, {}),
                                selectionMode = true,
                            )
                        }
                    }
                    Surface(
                        modifier = Modifier.align(Alignment.TopEnd).padding(top = 64.dp, end = 8.dp).width(200.dp),
                        shadowElevation = 3.dp,
                        shape = MaterialTheme.shapes.extraSmall,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                    ) {
                        Column {
                            DropdownMenuItem(text = { Text(stringResource(R.string.select_all)) }, onClick = {})
                            DropdownMenuItem(text = { Text(stringResource(R.string.move_to)) }, onClick = {})
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text(stringResource(R.string.next_week)) }, onClick = {})
                            DropdownMenuItem(text = { Text(stringResource(R.string.pick_date)) }, onClick = {})
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text(stringResource(R.string.no_priority)) }, onClick = {})
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "98-detail-new", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98DetailNewTask() {
        val state = TodoUiState(
            todo = Todo(id = 0, syncId = "new1", title = "", dueAt = null, reminderAt = null),
            isNew = true,
            lists = lists,
            now = NOW,
        )
        DynamicTheme(darkTheme = true) {
            TodoDetailScreen(state = state, actions = TodoActions.Noop)
        }
    }

    @PreviewTest
    @Preview(name = "99-detail-repeating-meta", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99DetailRepeatingAndMeta() {
        val state = TodoUiState(
            todo = Todo(
                id = 20,
                syncId = "rep1",
                title = "Take vitamins",
                notes = "",
                recurrence = Recurrence.Weekly(1, setOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY)).serialize(),
                dueAt = day(1),
                dueAllDay = true,
                reminderAt = at(1, 8, 0),
                startAt = day(5),
                estimateMinutes = 15,
                blockedBy = listOf("a", "b"),
                createdAt = day(-10),
                updatedAt = day(-1),
                done = true,
                completedAt = NOW - 3_600_000L,
            ),
            lists = lists,
            now = NOW,
        )
        DynamicTheme(darkTheme = true) {
            TodoDetailScreen(state = state, actions = TodoActions.Noop)
        }
    }

    @PreviewTest
    @Preview(name = "100-detail-repeating-menu", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview100DetailRepeatingAndMenus() {
        val state = TodoUiState(
            todo = Todo(
                id = 21,
                syncId = "rep2",
                title = "Pay rent",
                notes = "",
                recurrence = Recurrence.Monthly(1, 15).serialize(),
                dueAt = null,
                reminderAt = null,
                createdAt = day(-5),
                updatedAt = day(-5),
            ),
            lists = lists,
            now = NOW,
        )
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                TodoDetailScreen(state = state, actions = TodoActions.Noop)
                Surface(
                    modifier = Modifier.align(Alignment.TopEnd).padding(top = 64.dp, end = 8.dp).width(190.dp),
                    shadowElevation = 3.dp,
                    shape = MaterialTheme.shapes.extraSmall,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Column {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.duplicate)) },
                            leadingIcon = { IconCopy() },
                            onClick = {},
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.move_to)) },
                            leadingIcon = { IconMove() },
                            onClick = {},
                        )
                    }
                }
                Surface(
                    modifier = Modifier.align(Alignment.BottomEnd).padding(bottom = 140.dp, end = 16.dp).width(180.dp),
                    shadowElevation = 3.dp,
                    shape = MaterialTheme.shapes.extraSmall,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Column {
                        DropdownMenuItem(
                            text = { Text(pluralStringResource(R.plurals.estimate_minutes, 30, 30)) },
                            onClick = {},
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.no_estimate)) },
                            onClick = {},
                        )
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "101-detail-remind-before", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview101DetailRemindBefore() {
        val state = TodoUiState(
            todo = Todo(
                id = 22,
                syncId = "rep3",
                title = "Monthly review",
                notes = "",
                recurrence = Recurrence.Monthly(1, Recurrence.LAST_DAY).serialize(),
                dueAt = day(3),
                dueAllDay = true,
                reminderAt = at(2, 9, 0),
                createdAt = day(-5),
                updatedAt = day(-5),
            ),
            lists = lists,
            now = NOW,
        )
        DynamicTheme(darkTheme = true) {
            TodoDetailScreen(state = state, actions = TodoActions.Noop)
        }
    }

    @PreviewTest
    @Preview(name = "102-detail-after-completion", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview102DetailAfterCompletion() {
        val state = TodoUiState(
            todo = Todo(
                id = 23,
                syncId = "rep4",
                title = "Change water filter",
                notes = "",
                recurrence = Recurrence.AfterCompletion(7).serialize(),
                dueAt = day(7),
                dueAllDay = true,
                createdAt = day(-5),
                updatedAt = day(-5),
            ),
            lists = lists,
            now = NOW,
        )
        DynamicTheme(darkTheme = true) {
            TodoDetailScreen(state = state, actions = TodoActions.Noop)
        }
    }

    @PreviewTest
    @Preview(name = "103-due-date-sheet-once", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview103DueDateSheetOnce() {
        DynamicTheme(darkTheme = true) {
            DueDateSheet(dueAt = null, allDay = true, repeating = false, onSet = { _, _ -> }, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "104-due-date-sheet-timed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview104DueDateSheetTimed() {
        DynamicTheme(darkTheme = true) {
            DueDateSheet(dueAt = at(0, 15), allDay = false, repeating = true, onSet = { _, _ -> }, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "105-recurrence-presets", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview105RecurrencePresets() {
        DynamicTheme(darkTheme = true) {
            RecurrenceSheet(current = Recurrence.Daily(), onSet = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "106-recurrence-custom-month", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview106RecurrenceCustomMonth() {
        DynamicTheme(darkTheme = true) {
            RecurrenceSheet(
                current = Recurrence.Monthly(2, Recurrence.LAST_DAY),
                onSet = {},
                onDismiss = {},
                initialCustom = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "107-recurrence-custom-completion", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview107RecurrenceCustomCompletion() {
        DynamicTheme(darkTheme = true) {
            RecurrenceSheet(
                current = Recurrence.AfterCompletion(7),
                onSet = {},
                onDismiss = {},
                initialCustom = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "108-reminder-sheet-timed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview108ReminderSheetTimed() {
        val todo = Todo(id = 1, syncId = "r1", title = "Design review", dueAt = at(0, 15), dueAllDay = false)
        DynamicTheme(darkTheme = true) {
            WithLocals {
                ReminderSheet(todo = todo, onSet = {}, onDismiss = {})
            }
        }
    }

    @PreviewTest
    @Preview(name = "109-reminder-sheet-repeating", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview109ReminderSheetRepeating() {
        val todo = Todo(
            id = 2,
            syncId = "r2",
            title = "Water plants",
            dueAt = day(0),
            dueAllDay = true,
            recurrence = Recurrence.Daily().serialize(),
        )
        DynamicTheme(darkTheme = true) {
            WithLocals {
                ReminderSheet(todo = todo, onSet = {}, onDismiss = {})
            }
        }
    }

    @PreviewTest
    @Preview(name = "110-start-date-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview110StartDateDialog() {
        val state = TodoUiState(
            todo = Todo(id = 1, syncId = "st1", title = "File taxes", startAt = day(5)),
            now = NOW,
        )
        DynamicTheme(darkTheme = true) {
            EditorSheetHost(sheet = EditorSheet.START, state = state, actions = TodoActions.Noop, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "111-tag-editor-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview111TagEditorDialog() {
        DynamicTheme(darkTheme = true) {
            TagEditorDialog(
                tags = listOf("errands"),
                allTags = listOf("errands", "work", "home"),
                onSet = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "112-blocked-by-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview112BlockedByDialog() {
        val candidates = listOf(
            Todo(id = 1, syncId = "c1", title = "Draft proposal"),
            Todo(id = 2, syncId = "c2", title = ""),
        )
        DynamicTheme(darkTheme = true) {
            BlockedByDialog(candidates = candidates, selected = listOf("c1"), onSet = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "113-paste-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview113PasteDialog() {
        DynamicTheme(darkTheme = true) {
            Surface {
                QuickAddBar(
                    lists = emptyList(),
                    onAdd = {},
                    initialText = "Draft memo\nSend invoice\nReview PR",
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "114-list-edit-sections", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview114ListEditWithSections() {
        DynamicTheme(darkTheme = true) {
            ListEditDialog(list = work, onSave = {}, onDelete = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "115-detail-placeholder", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview115DetailPlaceholder() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                TodoDetailPlaceholder(onCreateTodo = {})
            }
        }
    }

    @PreviewTest
    @Preview(name = "116-settings-reminders", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview116SettingsReminders() {
        DynamicTheme(darkTheme = true) {
            WithLocals {
                SettingsScreen(
                    state = SettingsUiState(defaultSort = SortMode.DUE, lists = lists),
                    actions = object : SettingsActions {},
                    extraSections = {
                        ReminderSettingsSection(
                            digestEnabled = true,
                            digestMinutes = 480L,
                            onDigestEnabled = {},
                        )
                    },
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "117-settings-sync-never", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview117SettingsSyncNever() {
        DynamicTheme(darkTheme = true) {
            WithLocals {
                SettingsScreen(
                    state = SettingsUiState(defaultSort = SortMode.CREATED, lists = lists),
                    actions = object : SettingsActions {},
                    extraSections = {
                        SyncSettingsSection(
                            calendarMirror = false,
                            onCalendarMirror = {},
                            lastSyncAt = 0L,
                            pendingChanges = 0,
                        )
                    },
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "118-settings-sync-data", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview118SettingsSyncAndData() {
        DynamicTheme(darkTheme = true) {
            WithLocals {
                DetailScaffold(
                    title = stringResource(R.string.settings),
                    onNavigateBack = {},
                ) {
                    SyncSettingsSection(
                        calendarMirror = false,
                        onCalendarMirror = {},
                        lastSyncAt = NOW - 300_000L,
                        pendingChanges = 3,
                    )
                    SettingsSection(title = stringResource(R.string.settings_data)) {
                        DataSettingsContent(onImport = {}, onExport = {})
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "119-list-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview119ListSnackbars() {
        DynamicTheme(darkTheme = true) {
            WithLocals {
                Box(Modifier.fillMaxSize()) {
                    TodoListScreen(
                        state = buildListState(emptyList(), TodoView.Inbox),
                        actions = TodoListActions.Noop,
                    )
                    Column(
                        modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Snackbar(
                            action = { TextButton(onClick = {}) { Text(stringResource(R.string.undo)) } },
                        ) { Text(stringResource(R.string.task_completed)) }
                        Snackbar { Text(stringResource(R.string.task_rolled, "Thu, Oct 15")) }
                        Snackbar { Text(stringResource(R.string.task_deleted)) }
                        Snackbar { Text(pluralStringResource(R.plurals.tasks_deleted, 3, 3)) }
                        Snackbar { Text(pluralStringResource(R.plurals.groceries_added, 1, 1)) }
                        Snackbar { Text(pluralStringResource(R.plurals.groceries_added, 5, 5)) }
                        Snackbar { Text(stringResource(R.string.voice_input_unavailable)) }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "120-data-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview120DataSnackbars() {
        DynamicTheme(darkTheme = true) {
            WithLocals {
                Box(Modifier.fillMaxSize()) {
                    SettingsScreen(
                        state = SettingsUiState(lists = lists),
                        actions = object : SettingsActions {},
                        dataSection = { DataSettingsContent(onImport = {}, onExport = {}) },
                    )
                    Column(
                        modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Snackbar { Text(stringResource(R.string.export_done)) }
                        Snackbar { Text(stringResource(R.string.import_nothing)) }
                        Snackbar { Text(pluralStringResource(R.plurals.imported, 4, 4)) }
                        Snackbar { Text(stringResource(R.string.export_failed)) }
                        Snackbar { Text(stringResource(R.string.import_failed)) }
                        Snackbar { Text(stringResource(R.string.file_picker_unavailable)) }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "121-detail-habit-heatmap", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview121DetailHabitHeatmap() {
        val recurrence = Recurrence.Daily()
        val logs = (0..27).filter { it != 3 && it != 10 && it != 19 }.map { TODAY.minus(it, DateTimeUnit.DAY) }
        val heatmap = HabitHeatmap.forHabit(recurrence, logs, TODAY)
        val state = TodoUiState(
            todo = Todo(
                id = 25,
                syncId = "hab1",
                title = "Meditate",
                notes = "",
                recurrence = recurrence.serialize(),
                dueAt = day(0),
                dueAllDay = true,
                createdAt = day(-40),
                updatedAt = day(-1),
            ),
            lists = lists,
            now = NOW,
            habitHeatmap = heatmap,
        )
        DynamicTheme(darkTheme = true) {
            TodoDetailScreen(state = state, actions = TodoActions.Noop)
        }
    }

    @PreviewTest
    @Preview(name = "122-detail-completed-meta", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview122DetailCompletedMeta() {
        val state = TodoUiState(
            todo = Todo(
                id = 26,
                syncId = "done-meta",
                title = "Send status update",
                notes = "",
                dueAt = day(0),
                createdAt = day(-10),
                updatedAt = day(-1),
                done = true,
                completedAt = NOW - 3_600_000L,
            ),
            lists = lists,
            now = NOW,
        )
        DynamicTheme(darkTheme = true) {
            TodoDetailScreen(state = state, actions = TodoActions.Noop)
        }
    }
}
