package com.vayunmathur.todo.sync

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneLauncher
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.todo.WearTodoCatalog
import com.vayunmathur.library.wearlink.todo.WearTodoOp
import com.vayunmathur.library.wearlink.todo.WearTodoOpKind
import com.vayunmathur.library.wearlink.todo.WearTodoPage
import com.vayunmathur.library.wearlink.todo.WearTodoPageRequest
import com.vayunmathur.library.wearlink.todo.WearTodoProtocol
import com.vayunmathur.library.wearlink.todo.WearTodoSubtask
import com.vayunmathur.library.wearlink.todo.WearTodoTask
import com.vayunmathur.library.wearlink.todo.WearTodoViewEntry
import com.vayunmathur.library.wearlink.todo.WearTodoWatchState
import com.vayunmathur.library.wearlink.todo.buildWearCatalog
import com.vayunmathur.library.wearlink.todo.buildWearPage
import com.vayunmathur.todo.data.Todo
import com.vayunmathur.todo.data.TodoRepository
import com.vayunmathur.todo.data.getLists
import com.vayunmathur.todo.data.newSyncId
import com.vayunmathur.todo.domain.DueDates
import com.vayunmathur.todo.domain.GroupKey
import com.vayunmathur.todo.domain.QuickAddParser
import com.vayunmathur.todo.domain.Reminders
import com.vayunmathur.todo.domain.TodoQuery
import com.vayunmathur.todo.domain.TodoView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.serialization.encodeToString
import java.util.concurrent.atomic.AtomicBoolean

/** Phone-side wear status; absence of a watch is a normal state, never an error. */
data class WearTodoSyncState(
    val companionPresent: Boolean = false,
    val lastPublishedAtMillis: Long? = null,
    val lastWatchPendingOps: Int = 0,
)

/**
 * Phone side of the Todo wear companion over the Watch conduit client
 * (:library:wearlink `WearLinkClientNode`: a Messenger binding to the
 * Watch app's conduit service, not an RFCOMM link this app owns):
 * presence is the peer-link Connected state the conduit reports, the
 * view catalog and bounded per-view pages are data items, and
 * watch-originated ops are messages handled here while this process
 * lives. The phone stays the source of truth, so a completion runs the
 * same [TodoRepository.setDone] path as the phone UI (repeating tasks
 * roll forward, subtasks reopen) and a quick-add runs the phone's
 * [QuickAddParser] against the phone's lists. After any applied op the
 * catalog and every page the watch has asked for are republished, which
 * is what drops the op from the watch's pending queue. There is no
 * Play-services listener service: a request arriving while the phone app
 * is dead waits until it next runs, and the catalog/pages republish on
 * reconnect and on every todo/list change. With the Watch app absent the
 * node reports `NotInstalled`/`Unavailable` and the sync stays idle.
 */
class WearTodoSync private constructor(context: Context) {

    /** Process-wide singleton and sync timing constants. */
    companion object {
        private const val TAG = "WearTodoSync"
        private const val MAX_TRACKED_PAGES = 6
        private const val DEBOUNCE_PUBLISH_MS = 1_000L
        private const val HOUR_MS = 3_600_000L
        private const val DEFAULT_AWAIT_BOUND_TIMEOUT_MS = 7_000L

        @Volatile
        private var instance: WearTodoSync? = null

        /** The process-wide sync (activity must agree on one). */
        fun get(context: Context): WearTodoSync = instance ?: synchronized(this) {
            instance ?: WearTodoSync(context.applicationContext).also { instance = it }
        }
    }

    private val appContext = context.applicationContext
    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.error(TAG, "wear sync coroutine failed", throwable)
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
    private val repository get() = TodoRepository.get(appContext)

    private val _state = MutableStateFlow(WearTodoSyncState())
    val state: StateFlow<WearTodoSyncState> = _state.asStateFlow()

    /** Serializes watch op application so concurrent replays cannot race or double-apply. */
    private val opMutex = Mutex()

    /** Bounded recent applied/terminal opIds echoed back in catalog/page snapshots. */
    private val appliedOpIds = LinkedHashSet<String>()

    /** Pages and loaded offsets the watch has opened, most recent last; republished after changes. */
    private val trackedPages = LinkedHashMap<String, MutableSet<Int>>()

    private val listener = object : WearLinkListener {
        override fun onData(path: String, body: ByteArray) {
            if (path != WearTodoProtocol.WATCH_STATE_PATH) return
            val watchState = runCatching {
                WearTodoProtocol.json.decodeFromString<WearTodoWatchState>(body.decodeToString())
            }.onFailure {
                Log.error(TAG, "ignoring malformed watch state", it)
            }.getOrNull() ?: return
            _state.update { it.copy(lastWatchPendingOps = watchState.pendingOps) }
        }

        override fun onMessage(path: String, body: ByteArray) {
            if (path.endsWith("/open-on-phone")) {
                val entityId = com.vayunmathur.todo.intents.LaunchIntentContract
                    .sanitizeSyncId(body.decodeToString())
                    .orEmpty()
                OpenOnPhoneLauncher.launch(
                    appContext,
                    com.vayunmathur.todo.MainActivity::class.java,
                    entityId,
                )
                return
            }
            when (path) {
                WearTodoProtocol.REQUEST_SYNC_PATH -> scope.launch {
                    refreshPublished()
                }
                WearTodoProtocol.REQUEST_PAGE_PATH -> {
                    val request = runCatching {
                        WearTodoProtocol.json.decodeFromString<WearTodoPageRequest>(body.decodeToString())
                    }.onFailure {
                        Log.error(TAG, "ignoring malformed page request", it)
                    }.getOrNull() ?: return
                    trackPageRequest(request)
                    scope.launch { publishPage(request) }
                }
                WearTodoProtocol.OP_PATH -> {
                    val op = runCatching {
                        WearTodoProtocol.json.decodeFromString<WearTodoOp>(body.decodeToString())
                    }.onFailure {
                        Log.error(TAG, "ignoring malformed wear op", it)
                    }.getOrNull() ?: return
                    scope.launch { handleWearOp(op) }
                }
            }
        }
    }

    // Conduit appId = first path segment of the todo paths (the
    // ConduitProtocol route key), not the RFCOMM handshake capability.
    private val node = WearLinkClientNode(
        appContext,
        ConduitProtocol.routeKey(WearTodoProtocol.CATALOG_PATH),
        listener,
    )
    private val collectorsStarted = AtomicBoolean(false)
    private val publishLock = Any()
    private var pendingPublish: Job? = null

    @Synchronized
    fun start() {
        if (collectorsStarted.compareAndSet(false, true)) {
            scope.launch {
                node.state.collect { linkState ->
                    val present = linkState is WearLinkState.Connected
                    val wasPresent = _state.value.companionPresent
                    _state.update { it.copy(companionPresent = present) }
                    if (present && !wasPresent) {
                        refreshPublished()
                    }
                }
            }
            scope.launch {
                repository.todos.collect { onTodosChanged() }
            }
            scope.launch {
                repository.lists.collect { onTodosChanged() }
            }
        }
        node.start()
    }

    /**
     * Start if needed, await conduit binding up to [timeoutMs], and publish the
     * catalog and tracked (or default) pages inline.
     */
    suspend fun awaitBoundAndPublish(timeoutMs: Long = DEFAULT_AWAIT_BOUND_TIMEOUT_MS): Boolean {
        start()
        if (!node.awaitBound(timeoutMs)) return false
        return refreshPublished()
    }

    /**
     * Push the catalog and tracked pages now, on request from outside
     * this process's own triggers: the Watch app's scheduled
     * sync-trigger intent (see [ConduitSyncTriggerReceiver]). The same
     * publish path as the Connected and todo/list-change triggers.
     */
    fun triggerPush() {
        scope.launch {
            refreshPublished()
        }
    }

    private fun onTodosChanged() {
        if (!_state.value.companionPresent) return
        synchronized(publishLock) {
            pendingPublish?.cancel()
            pendingPublish = scope.launch {
                delay(DEBOUNCE_PUBLISH_MS)
                refreshPublished()
            }
        }
    }

    // Broad catch: a watch op failure must never crash the phone sync loop.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun handleWearOp(op: WearTodoOp) {
        val changed = try {
            applyWearOp(op)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.error(TAG, "wear op ${op.kind} failed", e)
            return
        }
        if (changed || op.opId.isNotBlank()) refreshPublished()
    }

    internal fun trackPageRequest(request: WearTodoPageRequest) {
        val key = TodoView.fromKey(request.pageKey).key
        val offset = request.offset.coerceAtLeast(0)
        synchronized(trackedPages) {
            val offsets = if (offset == 0) {
                trackedPages.remove(key)
                sortedSetOf(0)
            } else {
                (trackedPages.remove(key) ?: sortedSetOf(0)).apply {
                    add(0)
                    add(offset)
                }
            }
            trackedPages[key] = offsets
            while (trackedPages.size > MAX_TRACKED_PAGES) {
                val oldest = trackedPages.keys.first()
                trackedPages.remove(oldest)
            }
        }
    }

    internal suspend fun resolvePagesToPublish(): List<WearTodoPageRequest> {
        val tracked = synchronized(trackedPages) {
            trackedPages.entries.flatMap { (key, offsets) ->
                offsets.sorted().map { offset -> WearTodoPageRequest(key, offset) }
            }
        }
        return tracked.ifEmpty { listOf(WearTodoPageRequest(defaultViewKey(), 0)) }
    }

    private fun pruneTrackedOffsetsAbove(pageKey: String, totalCount: Int) {
        synchronized(trackedPages) {
            trackedPages[pageKey]?.removeAll { it > 0 && it >= totalCount }
        }
    }

    internal suspend fun refreshPublished(): Boolean {
        val catalogSent = publishCatalog()
        val requests = resolvePagesToPublish()
        val totalsByKey = mutableMapOf<String, Int>()
        for (request in requests) {
            val knownTotal = totalsByKey[request.pageKey]
            if (request.offset > 0 && knownTotal != null && request.offset >= knownTotal) continue
            val published = publishPageReturning(request)
            totalsByKey[published.pageKey] = published.totalCount
            pruneTrackedOffsetsAbove(published.pageKey, published.totalCount)
        }
        return catalogSent
    }

    // Broad catch: DataStore errors fall back to Today so wear publishing still completes.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun defaultViewKey(): String = try {
        com.vayunmathur.todo.data.TodoSettings(appContext).defaultView.first().key
    } catch (ce: CancellationException) {
        throw ce
    } catch (e: Exception) {
        Log.error(TAG, "failed to read default view, falling back to Today", e)
        TodoView.Today.key
    }

    /** Build the view catalog (smart views, lists, tags — the phone drawer) and publish it. */
    suspend fun publishCatalog(): Boolean {
        val catalog = buildCatalog(System.currentTimeMillis())
        val sent = node.putData(
            WearTodoProtocol.CATALOG_PATH,
            WearTodoProtocol.json.encodeToString(catalog).encodeToByteArray(),
        )
        if (sent) {
            _state.update { it.copy(lastPublishedAtMillis = catalog.generatedAtMillis) }
        } else {
            Log.status(TAG, "publish catalog not delivered (conduit link not connected)")
        }
        return sent
    }

    internal suspend fun buildCatalog(now: Long): WearTodoCatalog {
        val todos = repository.getAll().filter { !it.deleted }
        val lists = repository.getLists().filter { !it.deleted }
        val zone = TimeZone.currentSystemDefault()
        val counts = TodoQuery.counts(todos, lists, now, zone)
        val views = mutableListOf<WearTodoViewEntry>()
        // Habits and Grocery stay phone-only (like settings/search): they are not published
        // to the watch. A watch completion of a recurring or grocery task still goes through
        // the shared paths on the phone (habit history via TodoRepository.setDone).
        for (view in TodoView.smartViews.filter { it != TodoView.Habits && it != TodoView.Grocery }) {
            val openCount = when (view) {
                TodoView.All -> todos.count { !it.done && it.parentSyncId == null }
                TodoView.Completed -> 0
                else -> counts[view] ?: 0
            }
            val model = TodoQuery.build(TodoQuery.Input(todos, lists, view, now = now, zone = zone))
            val totalCount = model.openCount + if (view == TodoView.Completed) 0 else model.completed.size
            views += WearTodoViewEntry(
                key = view.key,
                title = smartViewTitle(view),
                kind = "SMART",
                openCount = openCount,
                totalCount = totalCount,
            )
        }
        for (list in lists.sortedBy { it.position }) {
            val view = TodoView.InList(list.syncId)
            views += WearTodoViewEntry(
                key = view.key,
                title = list.name,
                kind = "LIST",
                openCount = counts[view] ?: 0,
                totalCount = todos.count { it.parentSyncId == null && it.listSyncId == list.syncId },
            )
        }
        for (tag in TodoQuery.allTags(todos)) {
            val view = TodoView.Tagged(tag)
            val model = TodoQuery.build(TodoQuery.Input(todos, lists, view, now = now, zone = zone))
            views += WearTodoViewEntry(
                key = view.key,
                title = tag,
                kind = "TAG",
                openCount = model.openCount,
                totalCount = model.openCount + model.completed.size,
            )
        }
        return buildWearCatalog(views, now, defaultViewKey(), ackedOpIds = ackedOpIdsSnapshot())
    }

    /** Build and publish one page snapshot for [request]. */
    suspend fun publishPage(request: WearTodoPageRequest) {
        publishPageReturning(request)
    }

    private suspend fun publishPageReturning(request: WearTodoPageRequest): WearTodoPage {
        val page = buildPage(request, System.currentTimeMillis())
        node.putData(
            WearTodoProtocol.pagePath(page.pageKey, page.offset),
            WearTodoProtocol.json.encodeToString(page).encodeToByteArray(),
        )
        return page
    }

    internal suspend fun buildPage(request: WearTodoPageRequest, now: Long): WearTodoPage {
        val view = TodoView.fromKey(request.pageKey)
        val todos = repository.getAll().filter { !it.deleted }
        val lists = repository.getLists().filter { !it.deleted }
        val zone = TimeZone.currentSystemDefault()
        val model = TodoQuery.build(TodoQuery.Input(todos, lists, view, now = now, zone = zone))
        val listsById = lists.associateBy { it.syncId }
        val children = todos.filter { it.parentSyncId != null }.groupBy { it.parentSyncId }
        val tasks = mutableListOf<WearTodoTask>()
        for (group in model.groups) {
            val label = wearGroupLabel(group.key)
            group.rows.forEach { tasks += toWearTask(it, label, listsById, children) }
        }
        if (view != TodoView.Completed) {
            model.completed.forEach { tasks += toWearTask(it, "Completed", listsById, children) }
        }
        return buildWearPage(
            view.key,
            wearPageTitle(view, listsById),
            tasks,
            request.offset,
            now,
            ackedOpIds = ackedOpIdsSnapshot(),
        )
    }

    private fun isOpApplied(opId: String): Boolean =
        opId.isNotBlank() && synchronized(appliedOpIds) { opId in appliedOpIds }

    private fun recordAckedOp(opId: String) {
        if (opId.isBlank()) return
        synchronized(appliedOpIds) {
            appliedOpIds.remove(opId)
            appliedOpIds.add(opId)
            while (appliedOpIds.size > WearTodoProtocol.MAX_ACKED_OP_IDS) {
                val oldest = appliedOpIds.first()
                appliedOpIds.remove(oldest)
            }
        }
    }

    internal fun ackedOpIdsSnapshot(): List<String> = synchronized(appliedOpIds) { appliedOpIds.toList() }

    internal fun resetStateForTest() {
        synchronized(appliedOpIds) { appliedOpIds.clear() }
        synchronized(trackedPages) { trackedPages.clear() }
    }

    /**
     * Applies one watch op on the phone, serialized behind [opMutex] and
     * deduplicated by non-blank [WearTodoOp.opId]. Returns true when the store
     * changed (caller republishes). Applied and terminal ops record their
     * [WearTodoOp.opId] in [appliedOpIds] so snapshots echo the ack back to the
     * watch. Internal for unit tests.
     */
    internal suspend fun applyWearOp(
        op: WearTodoOp,
        now: Long = System.currentTimeMillis(),
        zone: TimeZone = TimeZone.currentSystemDefault(),
    ): Boolean = opMutex.withLock {
        if (isOpApplied(op.opId)) return@withLock false
        val changed = when (op.kind) {
            WearTodoOpKind.SET_DONE -> applySetDone(op, now)
            WearTodoOpKind.SNOOZE_HOUR, WearTodoOpKind.SNOOZE_TOMORROW -> applySnooze(op, now, zone)
            WearTodoOpKind.QUICK_ADD -> applyQuickAdd(op, now, zone)
            WearTodoOpKind.EDIT -> applyEdit(op, zone)
            WearTodoOpKind.DELETE -> applyDelete(op)
        }
        recordAckedOp(op.opId)
        changed
    }

    private suspend fun applySetDone(op: WearTodoOp, now: Long): Boolean {
        val todo = repository.getBySyncId(op.syncId)?.takeIf { !it.deleted } ?: return false
        if (todo.done == op.done) return false
        repository.setDone(todo, op.done, now)
        return true
    }

    private suspend fun applySnooze(op: WearTodoOp, now: Long, zone: TimeZone): Boolean {
        val todo = repository.getBySyncId(op.syncId)?.takeIf { !it.deleted } ?: return false
        val until = op.reminderAt ?: if (op.kind == WearTodoOpKind.SNOOZE_HOUR) {
            now + HOUR_MS
        } else {
            DueDates.at(
                DueDates.localDate(now, zone).plus(1, DateTimeUnit.DAY),
                Reminders.ALL_DAY_TIME,
                zone,
            )
        }
        if (todo.reminderAt == until) return false
        repository.upsert(todo.copy(reminderAt = until))
        return true
    }

    private suspend fun applyEdit(op: WearTodoOp, zone: TimeZone): Boolean {
        val todo = repository.getBySyncId(op.syncId)?.takeIf { !it.deleted } ?: return false
        val newDueAt = when {
            op.clearDue -> null
            op.dueAt != null -> op.dueAt
            else -> todo.dueAt
        }
        val dueUpdated = op.dueAt != null && !op.clearDue && op.dueAt != todo.dueAt
        val edited = todo.copy(
            title = op.title?.trim()?.take(WearTodoProtocol.MAX_TITLE_CHARS)
                ?.takeIf { it.isNotEmpty() } ?: todo.title,
            dueAt = newDueAt,
            reminderAt = Reminders.shifted(todo.reminderAt, todo.dueAt, newDueAt, zone, todo.dueAllDay),
            dueAllDay = if (dueUpdated) true else todo.dueAllDay,
            priority = op.priority?.coerceIn(Todo.PRIORITY_NONE, Todo.PRIORITY_MAX) ?: todo.priority,
        )
        if (edited == todo) return false
        repository.upsert(edited)
        return true
    }

    private suspend fun applyDelete(op: WearTodoOp): Boolean {
        val todo = repository.getBySyncId(op.syncId)?.takeIf { !it.deleted } ?: return false
        repository.tombstone(todo)
        return true
    }

    /** Watch text/dictation entry, parsed here with the phone's QuickAddParser. */
    private suspend fun applyQuickAdd(op: WearTodoOp, now: Long, zone: TimeZone): Boolean {
        if (op.syncId.isNotBlank() && repository.getBySyncId(op.syncId) != null) return false
        val text = op.text.trim().take(WearTodoProtocol.MAX_TEXT_CHARS)
        if (text.isEmpty()) return false
        val lists = repository.getLists().filter { !it.deleted }
        val parsed = QuickAddParser.parse(
            text,
            now,
            zone,
            lists.map { QuickAddParser.ListName(it.syncId, it.name) },
        )
        val view = TodoView.fromKey(op.pageKey)
        val title = parsed.title.ifBlank { parsed.tokens.joinToString(" ") { it.text } }
        if (title.isBlank()) return false
        repository.upsert(
            Todo(
                title = title,
                dueAt = parsed.dueAt
                    ?: if (view == TodoView.Today) {
                        DueDates.startOfDay(DueDates.localDate(now, zone), zone)
                    } else {
                        null
                    },
                dueAllDay = if (parsed.dueAt != null) parsed.dueAllDay else true,
                recurrence = parsed.recurrence?.serialize(),
                tags = ((view as? TodoView.Tagged)?.let { listOf(it.tag) }.orEmpty() + parsed.tags)
                    .distinctBy { it.lowercase() },
                priority = when {
                    parsed.priority != 0 -> parsed.priority
                    view == TodoView.Priority -> 1
                    else -> Todo.PRIORITY_NONE
                },
                listSyncId = parsed.listSyncId ?: (view as? TodoView.InList)?.listSyncId,
                syncId = op.syncId.takeIf { it.isNotBlank() } ?: newSyncId(),
                createdAt = now,
                position = repository.nextPosition(),
            ),
        )
        return true
    }
}

private fun toWearTask(
    row: com.vayunmathur.todo.domain.TodoRow,
    label: String,
    listsById: Map<String, com.vayunmathur.todo.data.TodoList>,
    children: Map<String?, List<Todo>>,
): WearTodoTask {
    val todo = row.todo
    val subs = children[todo.syncId].orEmpty()
    return WearTodoTask(
        syncId = todo.syncId,
        title = todo.title,
        notes = todo.notes,
        done = todo.done,
        dueAt = todo.dueAt,
        dueAllDay = todo.dueAllDay,
        priority = todo.priority,
        listSyncId = todo.listSyncId,
        listName = todo.listSyncId?.let { listsById[it]?.name },
        section = todo.section,
        tags = todo.tags,
        recurrence = todo.recurrence,
        reminderAt = todo.reminderAt,
        completedAt = todo.completedAt,
        updatedAt = todo.updatedAt,
        subtasks = subs.map { WearTodoSubtask(it.syncId, it.title, it.done) },
        overdue = row.overdue,
        blocked = row.blocked,
        groupLabel = label,
    )
}

private fun wearGroupLabel(key: GroupKey): String = when (key) {
    GroupKey.None -> ""
    is GroupKey.Bucket -> key.bucket.name.lowercase().replaceFirstChar { it.uppercase() }
    is GroupKey.Section -> key.name ?: ""
    is GroupKey.ListGroup -> key.name ?: ""
}

private fun wearPageTitle(view: TodoView, listsById: Map<String, com.vayunmathur.todo.data.TodoList>): String =
    when (view) {
        is TodoView.InList -> listsById[view.listSyncId]?.name ?: "List"
        is TodoView.Tagged -> view.tag
        else -> smartViewTitle(view)
    }

private fun smartViewTitle(view: TodoView): String = when (view) {
    TodoView.Inbox -> "Inbox"
    TodoView.Today -> "Today"
    TodoView.Upcoming -> "Upcoming"
    TodoView.Priority -> "Priority"
    TodoView.All -> "All tasks"
    TodoView.Completed -> "Completed"
    TodoView.Habits -> "Habits"
    TodoView.Grocery -> "Groceries"
    is TodoView.InList -> "List"
    is TodoView.Tagged -> view.tag
}
