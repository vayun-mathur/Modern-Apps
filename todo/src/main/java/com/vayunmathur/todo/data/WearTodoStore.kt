package com.vayunmathur.todo.data

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.AtomicJsonFile
import com.vayunmathur.library.wearlink.todo.WearTodoCatalog
import com.vayunmathur.library.wearlink.todo.WearTodoOp
import com.vayunmathur.library.wearlink.todo.WearTodoOpKind
import com.vayunmathur.library.wearlink.todo.WearTodoPage
import com.vayunmathur.library.wearlink.todo.WearTodoProtocol
import com.vayunmathur.library.wearlink.todo.pendingOpsNotAckedBy
import com.vayunmathur.library.wearlink.todo.pendingOpsNotReflectedBy
import com.vayunmathur.library.weartiles.MaTileService
import com.vayunmathur.todo.domain.DueDates
import com.vayunmathur.todo.domain.Reminders
import com.vayunmathur.todo.service.TodoTileService
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.serialization.encodeToString
import java.io.File
import java.util.UUID

/**
 * The watch's local cache: the last phone catalog, every visited page
 * snapshot, and this watch's pending ops — all persisted atomically off
 * the main thread as JSON in app-private storage so every page reads
 * fully offline (phone absent, process cold-started). All mutations are
 * serialized under [lock]. The phone stays the source of truth; pending
 * ops leave the queue only when acknowledged by the phone (`ackedOpIds`)
 * or reflected in a fresh page snapshot, never on send alone.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WearTodoStore internal constructor(
    private val catalogFile: File,
    private val pagesFile: File,
    private val pendingFile: File,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val timeZone: () -> TimeZone = TimeZone::currentSystemDefault,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val onTileUpdate: () -> Unit = {},
    private val onWatchStateChanged: () -> Unit = {},
    private val onPendingQueued: () -> Unit = {},
) {

    /** Singleton access and id generation for the watch cache. */
    companion object {
        private const val TAG = "WearTodoStore"

        @Volatile
        private var instance: WearTodoStore? = null

        /** The process-wide store (bridge and UI must agree on one). */
        fun get(context: Context): WearTodoStore {
            val appContext = context.applicationContext
            return instance ?: synchronized(this) {
                instance ?: WearTodoStore(
                    catalogFile = File(appContext.filesDir, "wear-todo-catalog.json"),
                    pagesFile = File(appContext.filesDir, "wear-todo-pages.json"),
                    pendingFile = File(appContext.filesDir, "wear-todo-pending.json"),
                    onTileUpdate = {
                        MaTileService.requestUpdate(appContext, TodoTileService::class.java)
                    },
                    onWatchStateChanged = {
                        com.vayunmathur.todo.sync.WearLinkBridge.publishWatchState(appContext)
                    },
                    onPendingQueued = {
                        com.vayunmathur.todo.sync.WearLinkBridge.flushPending(appContext)
                    },
                ).also { instance = it }
            }
        }

        /** New op / quick-add task ids use the phone's syncId shape (32 hex chars). */
        fun newId(): String = UUID.randomUUID().toString().replace("-", "")
    }

    private val lock = Any()
    private val persistDispatcher = ioDispatcher.limitedParallelism(1)
    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.error(TAG, "persist coroutine failed", throwable)
    }
    private val persistScope = CoroutineScope(SupervisorJob() + persistDispatcher + exceptionHandler)

    private val _catalog = MutableStateFlow(loadCatalog())
    private val _pages = MutableStateFlow(loadPages())
    private val _pendingOps = MutableStateFlow(loadPending())

    val catalog: StateFlow<WearTodoCatalog> = _catalog.asStateFlow()

    /** Cached pages by "pageKey@offset". */
    val pages: StateFlow<Map<String, WearTodoPage>> = _pages.asStateFlow()

    /** Watch-originated ops not yet reflected or acknowledged by the phone. */
    val pendingOps: StateFlow<List<WearTodoOp>> = _pendingOps.asStateFlow()

    val appliedCatalogAtMillis: Long
        get() = synchronized(lock) { _catalog.value.generatedAtMillis }

    fun setCatalog(catalog: WearTodoCatalog) {
        val catalogJson: String
        val pendingJson: String?
        synchronized(lock) {
            if (catalog.generatedAtMillis < _catalog.value.generatedAtMillis) return
            _catalog.value = catalog
            catalogJson = WearTodoProtocol.json.encodeToString(catalog)
            pendingJson = prunePendingLocked { current ->
                pendingOpsNotAckedBy(current, catalog.ackedOpIds, catalog.generatedAtMillis)
            }
        }
        enqueuePersist(catalogFile, catalogJson)
        if (pendingJson != null) enqueuePersist(pendingFile, pendingJson)
        onTileUpdate()
        onWatchStateChanged()
    }

    fun setPage(page: WearTodoPage) {
        val pagesJson: String
        val pendingJson: String?
        synchronized(lock) {
            val key = pageKey(page.pageKey, page.offset)
            val existing = _pages.value[key]
            if (existing != null && page.generatedAtMillis < existing.generatedAtMillis) return
            // A newer offset-0 slice invalidates older higher-offset slices for the same
            // view so shifted rows cannot duplicate across slices; duplicate replays with
            // the same generatedAtMillis keep cached higher slices intact. Also drop any
            // slice whose offset now lies at or past totalCount.
            val newerOffsetZero =
                page.offset == 0 && (existing == null || page.generatedAtMillis > existing.generatedAtMillis)
            val pruned = _pages.value.filterValues { slice ->
                if (slice.pageKey != page.pageKey) return@filterValues true
                if (newerOffsetZero && slice.offset > 0) return@filterValues false
                if (slice.offset > 0 && slice.offset >= page.totalCount) return@filterValues false
                true
            } + (key to page)
            _pages.value = pruned
            pagesJson = WearTodoProtocol.json.encodeToString(pruned)
            pendingJson = prunePendingLocked { current ->
                pendingOpsNotReflectedBy(current, page)
            }
        }
        enqueuePersist(pagesFile, pagesJson)
        if (pendingJson != null) enqueuePersist(pendingFile, pendingJson)
        onTileUpdate()
        onWatchStateChanged()
    }

    /** All cached slices of one view, in offset order (for offline paging). */
    fun pagesFor(pageKey: String): List<WearTodoPage> = synchronized(lock) {
        _pages.value.values.filter { it.pageKey == pageKey }.sortedBy { it.offset }
    }

    fun setDone(syncId: String, done: Boolean, pageKey: String = "") = queue(
        WearTodoOp(
            kind = WearTodoOpKind.SET_DONE,
            opId = newId(),
            syncId = syncId,
            done = done,
            pageKey = pageKey,
            createdAtMillis = nowMillis(),
        ),
    )

    fun snooze(syncId: String, tomorrow: Boolean, pageKey: String = ""): WearTodoOp {
        val now = nowMillis()
        val zone = timeZone()
        val targetReminderAt = if (tomorrow) {
            DueDates.at(
                DueDates.localDate(now, zone).plus(1, DateTimeUnit.DAY),
                Reminders.ALL_DAY_TIME,
                zone,
            )
        } else {
            now + 3_600_000L
        }
        val op = WearTodoOp(
            kind = if (tomorrow) WearTodoOpKind.SNOOZE_TOMORROW else WearTodoOpKind.SNOOZE_HOUR,
            opId = newId(),
            syncId = syncId,
            pageKey = pageKey,
            reminderAt = targetReminderAt,
            createdAtMillis = now,
        )
        queue(op)
        return op
    }

    fun quickAdd(text: String, pageKey: String): WearTodoOp {
        val op = WearTodoOp(
            kind = WearTodoOpKind.QUICK_ADD,
            opId = newId(),
            syncId = newId(),
            text = text.trim().take(WearTodoProtocol.MAX_TEXT_CHARS),
            pageKey = pageKey,
            createdAtMillis = nowMillis(),
        )
        queue(op)
        return op
    }

    fun edit(
        syncId: String,
        title: String?,
        dueAt: Long?,
        clearDue: Boolean,
        priority: Int?,
        pageKey: String = "",
    ) = queue(
        WearTodoOp(
            kind = WearTodoOpKind.EDIT,
            opId = newId(),
            syncId = syncId,
            pageKey = pageKey,
            title = title,
            dueAt = dueAt,
            clearDue = clearDue,
            priority = priority,
            createdAtMillis = nowMillis(),
        ),
    )

    fun delete(syncId: String, pageKey: String = "") = queue(
        WearTodoOp(
            kind = WearTodoOpKind.DELETE,
            opId = newId(),
            syncId = syncId,
            pageKey = pageKey,
            createdAtMillis = nowMillis(),
        ),
    )

    private fun queue(op: WearTodoOp) {
        val pendingJson: String
        synchronized(lock) {
            // One pending op per (kind, task): a newer local action supersedes the
            // older one, merging partial EDIT fields so consecutive offline edits
            // don't drop earlier fields, and coalescing SNOOZE_HOUR/SNOOZE_TOMORROW.
            // QUICK_ADDs are exempt (opId-keyed, each is a new task).
            val priorEdit = if (op.kind == WearTodoOpKind.EDIT) {
                _pendingOps.value.lastOrNull { it.kind == WearTodoOpKind.EDIT && it.syncId == op.syncId }
            } else {
                null
            }
            val effective = if (priorEdit != null) {
                op.copy(
                    title = op.title ?: priorEdit.title,
                    dueAt = when {
                        op.clearDue -> null
                        op.dueAt != null -> op.dueAt
                        else -> priorEdit.dueAt
                    },
                    clearDue = when {
                        op.clearDue -> true
                        op.dueAt != null -> false
                        else -> priorEdit.clearDue
                    },
                    priority = op.priority ?: priorEdit.priority,
                )
            } else {
                op
            }
            val updated = _pendingOps.value.filter { existing ->
                effective.kind == WearTodoOpKind.QUICK_ADD ||
                    existing.syncId != effective.syncId ||
                    !supersedes(effective.kind, existing.kind)
            } + effective
            _pendingOps.value = updated
            pendingJson = WearTodoProtocol.json.encodeToString(updated)
        }
        enqueuePersist(pendingFile, pendingJson)
        onTileUpdate()
        onPendingQueued()
    }

    private fun supersedes(incoming: WearTodoOpKind, existing: WearTodoOpKind): Boolean =
        incoming == existing || (incoming.isSnooze() && existing.isSnooze())

    private fun WearTodoOpKind.isSnooze(): Boolean =
        this == WearTodoOpKind.SNOOZE_HOUR || this == WearTodoOpKind.SNOOZE_TOMORROW

    private fun prunePendingLocked(filter: (List<WearTodoOp>) -> List<WearTodoOp>): String? {
        val current = _pendingOps.value
        if (current.isEmpty()) return null
        val kept = filter(current)
        if (kept.size == current.size) return null
        _pendingOps.value = kept
        return WearTodoProtocol.json.encodeToString(kept)
    }

    /** Wait for all queued off-main atomic writes to finish (for deterministic unit tests). */
    internal suspend fun awaitPersisted() {
        withContext(persistDispatcher) {}
    }

    /** Cancel background persistence for disposable test instances. */
    internal fun close() {
        persistScope.cancel()
    }

    private fun pageKey(pageKey: String, offset: Int) = "$pageKey@$offset"

    private fun loadCatalog(): WearTodoCatalog =
        loadJsonOrDefault(catalogFile, WearTodoCatalog()) {
            WearTodoProtocol.json.decodeFromString<WearTodoCatalog>(it)
        }

    private fun loadPages(): Map<String, WearTodoPage> =
        loadJsonOrDefault(pagesFile, emptyMap()) {
            WearTodoProtocol.json.decodeFromString<Map<String, WearTodoPage>>(it)
        }

    private fun loadPending(): List<WearTodoOp> =
        loadJsonOrDefault(pendingFile, emptyList()) {
            WearTodoProtocol.json.decodeFromString<List<WearTodoOp>>(it)
        }

    private fun <T> loadJsonOrDefault(file: File, default: T, decode: (String) -> T): T {
        if (!file.exists()) return default
        return runCatching { decode(file.readText()) }
            .onFailure { Log.error(TAG, "corrupt or unreadable ${file.name}; using default", it) }
            .getOrDefault(default)
    }

    private fun enqueuePersist(file: File, text: String) {
        persistScope.launch {
            if (!AtomicJsonFile.writeTextAtomic(file, text)) {
                Log.error(TAG, "persist ${file.name} failed")
            }
        }
    }
}
