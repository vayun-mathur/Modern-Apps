package com.vayunmathur.todo.platform

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.localeFirstDayOfWeek
import com.vayunmathur.todo.R
import com.vayunmathur.todo.data.HabitLog
import com.vayunmathur.todo.data.Todo
import com.vayunmathur.todo.data.TodoList
import com.vayunmathur.todo.data.TodoRepository
import com.vayunmathur.todo.data.TodoSettings
import com.vayunmathur.todo.data.getLists
import com.vayunmathur.todo.data.nextListPosition
import com.vayunmathur.todo.data.tombstoneList
import com.vayunmathur.todo.data.upsertList
import com.vayunmathur.todo.data.upsertLists
import com.vayunmathur.todo.domain.DueDates
import com.vayunmathur.todo.domain.Grocery
import com.vayunmathur.todo.domain.HabitHeatmap
import com.vayunmathur.todo.domain.Habits
import com.vayunmathur.todo.domain.QuickAddParser
import com.vayunmathur.todo.domain.Recurrence
import com.vayunmathur.todo.domain.Reminders
import com.vayunmathur.todo.domain.SortMode
import com.vayunmathur.todo.domain.TodoListModel
import com.vayunmathur.todo.domain.TodoQuery
import com.vayunmathur.todo.domain.TodoView
import com.vayunmathur.todo.domain.format.ExportFormat
import com.vayunmathur.todo.domain.format.ImportedTask
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import java.io.IOException

/** View model owning list state, counts, settings and task mutations for the todo screens. */
class TodoViewModel(
    application: Application,
    private val repository: TodoRepository,
    val settings: TodoSettings,
    private val savedState: SavedStateHandle,
    private val runMaintenance: suspend () -> Unit = { repository.maintain() },
) : AndroidViewModel(application) {

    private val io = repository.io

    private val hasRestoredSort: Boolean = savedState.contains(KEY_SORT)
    private var sortExplicitlySet: Boolean = false

    val searchQuery: StateFlow<String> = savedState.getStateFlow(KEY_QUERY, "")
    val sort: StateFlow<SortMode> = savedState.getStateFlow(KEY_SORT, SortMode.MANUAL.name)
        .map { runCatching { SortMode.valueOf(it) }.getOrDefault(SortMode.MANUAL) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, SortMode.MANUAL)

    /** Minute ticks so "overdue" and relative dates stay current while the list is open. */
    private val clock: Flow<Long> = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(TICK_MS)
        }
    }

    private val _hasLoadedTodos = MutableStateFlow(false)
    private val _hasLoadedLists = MutableStateFlow(false)
    private val _hasLoadedHabitLogs = MutableStateFlow(false)
    private val _hasLoadedSettings = MutableStateFlow(false)

    /** Flips true once the todos DAO emits at least once; the list starts empty. */
    val hasLoadedTodos: StateFlow<Boolean> = _hasLoadedTodos.asStateFlow()

    private val _defaultView = MutableStateFlow<TodoView?>(null)

    /** The user's configured default view, or null until DataStore emits its first value. */
    val defaultView: StateFlow<TodoView?> = _defaultView.asStateFlow()

    private val _showCompleted = MutableStateFlow<Boolean?>(null)

    /**
     * Flips true once the initial Room queries (todos, lists, habit logs) and the batched
     * startup settings snapshot (default view, default sort, showCompleted) have all loaded
     * — even when the database is empty.
     */
    val hasLoaded: StateFlow<Boolean> =
        combine(
            _hasLoadedTodos,
            _hasLoadedLists,
            _hasLoadedHabitLogs,
            _hasLoadedSettings,
        ) { todosLoaded, listsLoaded, logsLoaded, settingsLoaded ->
            todosLoaded && listsLoaded && logsLoaded && settingsLoaded
        }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val todos: StateFlow<List<Todo>> = repository.todos
        .onEach { _hasLoadedTodos.value = true }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val lists: StateFlow<List<TodoList>> = repository.lists
        .onEach { _hasLoadedLists.value = true }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Local-only habit history, grouped for streak computation in [modelFor]. */
    val habitLogs = repository.habitLogs
        .onEach { _hasLoadedHabitLogs.value = true }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Aggregate 12-week habit heatmap across recurring tasks, or null when no recurring habits exist. */
    val aggregateHabitHeatmap: StateFlow<HabitHeatmap.Grid?> = combine(todos, habitLogs, clock) { todos, logs, now ->
        buildAggregateHabitHeatmap(todos, logs, now, TimeZone.currentSystemDefault())
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    private data class Params(val query: String, val sort: SortMode, val now: Long)

    private val params = combine(searchQuery, sort, clock) { q, s, now -> Params(q, s, now) }

    /**
     * The list model for [view] (the view named by the current `Route.TodoList` entry).
     * The route is authoritative: callers pass its view explicitly and this flow is
     * derived from it, never from persisted view state. Each call creates a flow
     * scoped to [viewModelScope]; pages should remember one instance per view.
     */
    fun modelFor(view: TodoView): StateFlow<Pair<TodoListModel, Long>> {
        val initial = buildListModel(
            view = view,
            todos = todos.value,
            lists = lists.value,
            query = searchQuery.value,
            sort = sort.value,
            now = System.currentTimeMillis(),
            showDone = _showCompleted.value ?: true,
            logs = habitLogs.value,
        )
        return combine(
            todos,
            lists,
            params,
            _showCompleted.map { it ?: true },
            habitLogs,
        ) { todos, lists, p, showDone, logs ->
            buildListModel(view, todos, lists, p.query, p.sort, p.now, showDone, logs)
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initial,
        )
    }

    /** Open-task counts per view, for the drawer badges. */
    val counts: StateFlow<Map<TodoView, Int>> = combine(todos, lists, clock) { todos, lists, now ->
        TodoQuery.counts(todos, lists, now, TimeZone.currentSystemDefault())
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyMap())

    val tags: StateFlow<List<String>> = todos.map { TodoQuery.allTags(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    init {
        viewModelScope.launch {
            val startup = withContext(io) { settings.startupSnapshot() }
            if (!hasRestoredSort && !sortExplicitlySet) {
                savedState[KEY_SORT] = startup.defaultSort.name
            }
            _defaultView.value = startup.defaultView
            _showCompleted.value = startup.showCompleted
            _hasLoadedSettings.value = true
            launch { settings.defaultView.collect { _defaultView.value = it } }
            launch { settings.showCompleted.collect { _showCompleted.value = it } }
        }
        viewModelScope.launch(io) {
            hasLoaded.first { it }
            runMaintenance()
        }
    }

    /** Text waiting to open in the quick-add sheet (share target, shortcut, tile), or null. */
    val quickAddRequest: StateFlow<String?> = savedState.getStateFlow(KEY_QUICK_ADD, null)

    fun requestQuickAdd(text: String) {
        savedState[KEY_QUICK_ADD] = text
    }

    fun clearQuickAddRequest() {
        savedState[KEY_QUICK_ADD] = null
    }

    suspend fun idForSyncId(syncId: String): Long? =
        withContext(io) { repository.getBySyncId(syncId)?.takeIf { !it.deleted }?.id }

    fun saveList(list: TodoList) {
        viewModelScope.launch(io) {
            val toSave = if (list.id == 0L) list.copy(position = repository.nextListPosition()) else list
            repository.upsertList(toSave)
        }
    }

    fun deleteList(list: TodoList) {
        // Fallback to Inbox when the deleted list is being viewed is a routing
        // decision: the shell resets the back stack, not this ViewModel.
        viewModelScope.launch(io) { repository.tombstoneList(list) }
    }

    fun reorderLists(moved: List<TodoList>) {
        viewModelScope.launch(io) { repository.upsertLists(moved) }
    }

    /** Changes the next sync still has to carry; meaningful once a sync has happened. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val pendingSync: StateFlow<Int> = settings.lastSyncAt
        .flatMapLatest { since -> repository.pendingSyncCount(since) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), 0)

    private val transfer = TodoDataTransfer(application, repository)

    fun export(uri: Uri, format: ExportFormat, onDone: () -> Unit) {
        viewModelScope.launch(io) {
            val ok = try {
                transfer.export(uri, format)
                true
            } catch (e: IOException) {
                Log.error(TAG, "export failed", e)
                false
            } catch (e: SecurityException) {
                Log.error(TAG, "export permission denied", e)
                false
            }
            if (ok) {
                withContext(Dispatchers.Main) { onDone() }
            } else {
                AppMessages.show(getApplication<Application>().getString(R.string.export_failed))
            }
        }
    }

    /** Reads tasks from [uri], returning null on I/O or permission error (empty list = empty file). */
    suspend fun readImport(uri: Uri): List<ImportedTask>? = withContext(io) {
        try {
            transfer.read(uri)
        } catch (e: IOException) {
            Log.error(TAG, "import read failed", e)
            null
        } catch (e: SecurityException) {
            Log.error(TAG, "import read permission denied", e)
            null
        }
    }

    // Broad catch: Room/SQLite errors during import must surface to the user instead of crashing.
    @Suppress("TooGenericExceptionCaught")
    fun import(tasks: List<ImportedTask>, onDone: (Int) -> Unit) {
        viewModelScope.launch(io) {
            try {
                val count = transfer.import(tasks)
                withContext(Dispatchers.Main) { onDone(count) }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.error(TAG, "import failed", e)
                AppMessages.show(getApplication<Application>().getString(R.string.import_failed))
            }
        }
    }

    /** Tasks parsed from an import file, awaiting confirmation in the import dialog route. */
    private val _importPreview = MutableStateFlow<List<ImportedTask>>(emptyList())
    val importPreview: StateFlow<List<ImportedTask>> = _importPreview.asStateFlow()

    fun setImportPreview(tasks: List<ImportedTask>) {
        _importPreview.value = tasks
    }

    fun updateSettings(block: suspend TodoSettings.() -> Unit) {
        viewModelScope.launch(io) { settings.block() }
    }

    fun setSearchQuery(query: String) {
        savedState[KEY_QUERY] = query
    }

    /** Changing view (a route change) starts with an empty search, as before. */
    fun clearSearchQuery() {
        savedState[KEY_QUERY] = ""
    }

    fun setSort(sort: SortMode) {
        sortExplicitlySet = true
        savedState[KEY_SORT] = sort.name
    }

    fun quickAdd(texts: List<String>, view: TodoView) {
        val currentView = view
        viewModelScope.launch(io) {
            val lists = repository.getLists().map { QuickAddParser.ListName(it.syncId, it.name) }
            val zone = TimeZone.currentSystemDefault()
            val now = System.currentTimeMillis()
            for (text in texts.map { it.trim() }.filter { it.isNotEmpty() }) {
                val parsed = QuickAddParser.parse(text, now, zone, lists)
                repository.upsert(
                    newTodoFromTemplate(parsed, currentView, now, zone)
                        .copy(position = repository.nextPosition()),
                )
            }
        }
    }

    /** Inserts externally supplied grocery [items] into the Grocery view and confirms via snackbar. */
    fun addGroceryItems(items: List<String>, sourceLabel: String = "") {
        viewModelScope.launch(io) {
            val added = repository.insertGroceryItems(items, sourceLabel)
            if (added > 0) {
                val msg = getApplication<Application>().resources.getQuantityString(R.plurals.groceries_added, added, added)
                AppMessages.show(msg)
            }
        }
    }

    fun toggleDone(todo: Todo) {
        viewModelScope.launch(io) { repository.setDone(todo, !todo.done) }
    }

    fun complete(todos: List<Todo>) {
        viewModelScope.launch(io) { todos.filter { !it.done }.forEach { repository.setDone(it, true) } }
    }

    fun delete(todos: List<Todo>) {
        viewModelScope.launch(io) { todos.forEach { repository.tombstone(it) } }
    }

    fun restore(todos: List<Todo>) {
        viewModelScope.launch(io) { todos.forEach { repository.restore(it) } }
    }

    fun upsertAll(todos: List<Todo>) {
        if (todos.isEmpty()) return
        viewModelScope.launch(io) { repository.upsertAll(todos) }
    }

    fun move(todos: List<Todo>, listSyncId: String?) =
        upsertAll(todos.map { it.copy(listSyncId = listSyncId, section = null) })

    fun reschedule(todos: List<Todo>, dueAt: Long?) {
        val zone = TimeZone.currentSystemDefault()
        upsertAll(
            todos.map {
                it.copy(
                    dueAt = dueAt,
                    dueAllDay = true,
                    reminderAt = Reminders.shifted(it.reminderAt, it.dueAt, dueAt, zone, it.dueAllDay),
                )
            },
        )
    }

    fun setPriority(todos: List<Todo>, priority: Int) = upsertAll(todos.map { it.copy(priority = priority) })

    /** [view] is the route's current view, used only as the template for a new task. */
    fun openEditor(id: Long, newSyncId: String?, view: TodoView): TodoEditor {
        val template = templateForView(view, System.currentTimeMillis(), TimeZone.currentSystemDefault())
        return TodoEditor(repository, repository.appScope, id, newSyncId, template)
    }

    /** Saved-state keys, timing constants and the view-model factory. */
    companion object {
        private const val TAG = "TodoViewModel"
        private const val KEY_QUERY = "search_query"
        private const val KEY_SORT = "sort"
        private const val KEY_QUICK_ADD = "quick_add_request"
        private const val STOP_TIMEOUT_MS = 5_000L
        private const val TICK_MS = 60_000L

        fun factory(application: Application, repository: TodoRepository, settings: TodoSettings) = viewModelFactory {
            initializer { TodoViewModel(application, repository, settings, createSavedStateHandle()) }
        }
    }
}

private fun buildListModel(
    view: TodoView,
    todos: List<Todo>,
    lists: List<TodoList>,
    query: String,
    sort: SortMode,
    now: Long,
    showDone: Boolean,
    logs: List<HabitLog>,
): Pair<TodoListModel, Long> {
    val zone = TimeZone.currentSystemDefault()
    val streaks = habitStreaks(todos, logs, now, zone)
    val built = TodoQuery.build(
        TodoQuery.Input(todos, lists, view, query, sort, now, zone, habitStreaks = streaks),
    )
    return (if (showDone) built else built.copy(completed = emptyList())) to now
}

/** Current streak per recurring task, from its logged habit days. */
private fun habitStreaks(
    todos: List<Todo>,
    logs: List<HabitLog>,
    now: Long,
    zone: TimeZone,
): Map<String, Int> {
    if (logs.isEmpty()) return emptyMap()
    val bySync = parseHabitLogDates(logs)
    val today = DueDates.localDate(now, zone)
    return todos.mapNotNull { todo ->
        val recurrence = Recurrence.parse(todo.recurrence) ?: return@mapNotNull null
        val dates = bySync[todo.syncId].orEmpty()
        if (dates.isEmpty()) null else todo.syncId to Habits.stats(recurrence, dates, today).currentStreak
    }.toMap()
}

/** Aggregate 12-week heatmap across all top-level recurring habits, or null when none exist. */
private fun buildAggregateHabitHeatmap(
    todos: List<Todo>,
    logs: List<HabitLog>,
    now: Long,
    zone: TimeZone,
): HabitHeatmap.Grid? {
    val habits = todos.filter { it.parentSyncId == null && Recurrence.parse(it.recurrence) != null }
    if (habits.isEmpty()) return null
    val today = DueDates.localDate(now, zone)
    val bySync = parseHabitLogDates(logs)
    val habitDates = habits.associate { it.syncId to bySync[it.syncId].orEmpty() }
    val bestStreak = habitStreaks(habits, logs, now, zone).values.maxOrNull() ?: 0
    return HabitHeatmap.aggregate(
        habitLogDates = habitDates,
        today = today,
        totalHabits = habits.size,
        firstDayOfWeek = HabitHeatmap.dayOfWeekFromIso(localeFirstDayOfWeek()),
    ).copy(bestCurrentStreak = bestStreak)
}

/** Groups local habit log rows by task syncId as sorted [LocalDate]s, ignoring malformed rows. */
internal fun parseHabitLogDates(logs: List<HabitLog>): Map<String, List<LocalDate>> =
    logs.groupBy { it.todoSyncId }.mapValues { (_, entries) ->
        entries.mapNotNull { runCatching { LocalDate.parse(it.localDate) }.getOrNull() }.sorted()
    }

/** View context fills what the text left out: the open list, today's date, the tag. */
private fun newTodoFromTemplate(p: QuickAddParser.Result, view: TodoView, now: Long, zone: TimeZone): Todo {
    val base = templateForView(view, now, zone)
    return base.copy(
        title = p.title.ifBlank { p.tokens.joinToString(" ") { it.text } },
        dueAt = p.dueAt ?: base.dueAt,
        dueAllDay = if (p.dueAt != null) p.dueAllDay else base.dueAllDay,
        recurrence = p.recurrence?.serialize(),
        tags = (base.tags + p.tags).distinctBy { it.lowercase() },
        priority = if (p.priority != 0) p.priority else base.priority,
        listSyncId = p.listSyncId ?: base.listSyncId,
        createdAt = now,
    )
}

/** A blank task belonging to [view], so it shows up where it was created. */
private fun templateForView(view: TodoView, now: Long, zone: TimeZone): Todo = Todo(
    dueAt = if (view == TodoView.Today) DueDates.startOfDay(DueDates.localDate(now, zone), zone) else null,
    listSyncId = (view as? TodoView.InList)?.listSyncId,
    // Grocery: quick-add (bar/sheet) and the editor both start from this template, so items
    // created in the Grocery view carry the grocery tag even without an explicit #grocery.
    tags = when (view) {
        is TodoView.Tagged -> listOf(view.tag)
        TodoView.Grocery -> listOf(Grocery.TAG)
        else -> emptyList()
    },
    priority = if (view == TodoView.Priority) 1 else Todo.PRIORITY_NONE,
    createdAt = now,
)
