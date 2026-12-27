package com.vayunmathur.todo.data

import android.content.Context
import androidx.room3.withWriteTransaction
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.room.RoomRepository
import com.vayunmathur.todo.domain.Completion
import com.vayunmathur.todo.domain.DueDates
import com.vayunmathur.todo.domain.Grocery
import com.vayunmathur.todo.domain.Positions
import com.vayunmathur.todo.domain.Recurrence
import com.vayunmathur.todo.domain.TombstonePolicy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.TimeZone

/**
 * The single owner of the todo database. Task operations live here; list operations are in
 * `TodoRepositoryLists.kt` and the relay-only surface in `TodoRepositoryRelay.kt`.
 */
class TodoRepository private constructor(
    context: Context,
    val io: CoroutineDispatcher = Dispatchers.IO,
) : RoomRepository<TodoDatabase>(context, TodoDatabase::class, DB_NAME) {

    private val scopeExceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.error("TodoRepository", "appScope coroutine failed", throwable)
    }

    /** Outlives any screen, so a write started on the way out of the editor still lands. */
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + io + scopeExceptionHandler)

    internal val dao get() = db.todoDao()
    internal val listDao get() = db.todoListDao()
    internal val snapshotDao get() = db.syncSnapshotDao()
    internal val habitLogDao get() = db.habitLogDao()

    val todos: Flow<List<Todo>> get() = dao.getAllFlow()
    val lists: Flow<List<TodoList>> get() = listDao.getAllFlow()
    /** Local-only habit history; never carried by relay envelopes or sync. */
    val habitLogs: Flow<List<HabitLog>> get() = habitLogDao.getAllFlow()
    fun todoBySyncIdFlow(syncId: String): Flow<Todo?> = dao.getBySyncIdFlow(syncId)
    fun subtasksFlow(parentSyncId: String): Flow<List<Todo>> = dao.getSubtasksFlow(parentSyncId)
    fun pendingSyncCount(since: Long): Flow<Int> = dao.countUpdatedSinceFlow(since)

    suspend fun <R> inTransaction(block: suspend () -> R): R = db.withWriteTransaction { block() }

    // --- Tasks ---

    suspend fun getAll(): List<Todo> = dao.getAll()
    suspend fun getById(id: Long): Todo? = dao.getById(id)
    suspend fun getBySyncId(syncId: String): Todo? = dao.getBySyncId(syncId)
    suspend fun getSubtasks(parentSyncId: String): List<Todo> = dao.getSubtasks(parentSyncId)

    suspend fun nextPosition(): Double = Positions.after(dao.maxPosition())

    /** Local write: bumps updatedAt so the change is picked up by sync. */
    suspend fun upsert(value: Todo): Long = dao.upsert(value)

    /** Local bulk write: bumps updatedAt on every row. */
    suspend fun upsertAll(values: List<Todo>) = dao.upsertAll(values)

    /**
     * Inserts [items] directly into the Grocery smart view (tagged `grocery` and placed in an
     * existing grocery-named list when one exists) and returns how many tasks were created.
     */
    suspend fun insertGroceryItems(
        items: List<String>,
        sourceLabel: String = "",
        now: Long = System.currentTimeMillis(),
    ): Int = inTransaction {
        val cleaned = items.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleaned.isEmpty()) return@inTransaction 0
        val groceryListSyncId =
            listDao.getAll().firstOrNull { !it.deleted && it.name.trim().lowercase() in Grocery.LIST_NAMES }?.syncId
        var pos = Positions.after(dao.maxPosition())
        val rows =
            cleaned.map { title ->
                val row =
                    Todo(
                        title = title,
                        notes = sourceLabel.trim(),
                        listSyncId = groceryListSyncId,
                        tags = listOf(Grocery.TAG),
                        position = pos,
                        createdAt = now,
                        updatedAt = now,
                    )
                pos = Positions.after(pos)
                row
            }
        dao.upsertAll(rows)
        rows.size
    }

    /** Soft delete: the relay sync propagates the tombstone. Subtasks go with their parent. */
    suspend fun tombstone(value: Todo) = inTransaction {
        dao.upsert(value.copy(deleted = true))
        dao.upsertAll(dao.getSubtasks(value.syncId).map { it.copy(deleted = true) })
    }

    /**
     * Undoes [tombstone]: restores the task and the subtasks the delete cascaded to.
     * Only rows still marked deleted are touched, so live subtasks keep their timestamps.
     * (A subtask deleted on its own before its parent was deleted comes back too — the
     * rows carry no deletion timestamps to tell the two cases apart.)
     */
    suspend fun restore(value: Todo) = inTransaction {
        dao.upsert(value.copy(deleted = false))
        dao.upsertAll(
            dao.getSubtasksIncludingDeleted(value.syncId)
                .filter { it.deleted }
                .map { it.copy(deleted = false) },
        )
    }

    /**
     * Sets the done state. Completing a repeating task rolls it to the next occurrence and
     * reopens its subtasks; returns the stored row.
     */
    suspend fun setDone(todo: Todo, done: Boolean, now: Long = System.currentTimeMillis()): Todo = inTransaction {
        val zone = TimeZone.currentSystemDefault()
        val updated = if (done) {
            Completion.complete(todo, now, zone)
        } else {
            Completion.uncomplete(todo)
        }
        dao.upsert(updated)
        if (done) recordHabitCompletion(todo, now, zone)
        if (Completion.rolledForward(todo, updated)) {
            dao.upsertAll(dao.getSubtasks(todo.syncId).filter { it.done }.map { Completion.uncomplete(it) })
        }
        updated
    }

    /**
     * Records one habit-history day for completing [todo] at [now], when it recurs.
     *
     * This is the single logging implementation for every real completion: list,
     * widget, intent, reminder-action and watch-originated completions all arrive via
     * [setDone] (watch ops are applied on the phone through [setDone], so a watch
     * completion creates the log on the phone), and the editor — which completes via
     * [Completion.complete] on its own state and flushes through [upsert] — calls this
     * directly from `TodoEditor.setDone`. The unique (syncId, local date) index makes
     * a second call for the same task and day a no-op, so the two paths can never
     * double-log. Habit history is local-only: no relay envelope carries it.
     */
    suspend fun recordHabitCompletion(todo: Todo, now: Long, zone: TimeZone = TimeZone.currentSystemDefault()) {
        if (Recurrence.parse(todo.recurrence) == null) return
        recordHabitCompletion(todo.syncId, now, zone)
    }

    /** [recordHabitCompletion] by sync id, for callers holding editor state rather than a stored row. */
    suspend fun recordHabitCompletion(todoSyncId: String, now: Long, zone: TimeZone = TimeZone.currentSystemDefault()) {
        val date = DueDates.localDate(now, zone)
        habitLogDao.insert(HabitLog(todoSyncId = todoSyncId, localDate = date.toString(), completedAt = now))
    }

    suspend fun habitLogsFor(todoSyncId: String): List<HabitLog> = habitLogDao.getForTodo(todoSyncId)

    suspend fun addSubtask(parent: Todo, title: String): Long {
        val last = dao.getSubtasks(parent.syncId).maxOfOrNull { it.position }
        return dao.upsert(
            Todo(
                title = title,
                parentSyncId = parent.syncId,
                listSyncId = parent.listSyncId,
                position = Positions.after(last),
            ),
        )
    }

    /** Reopens every done subtask, after the parent rolled to its next occurrence. */
    suspend fun reopenSubtasks(parentSyncId: String) {
        dao.upsertAll(dao.getSubtasks(parentSyncId).filter { it.done }.map { Completion.uncomplete(it) })
    }

    suspend fun duplicate(todo: Todo): Todo = inTransaction {
        val copy = todo.copy(
            id = 0,
            syncId = newSyncId(),
            title = todo.title,
            done = false,
            completedAt = null,
            position = nextPosition(),
            createdAt = System.currentTimeMillis(),
        )
        val id = dao.upsert(copy)
        dao.getSubtasks(todo.syncId).forEach { sub ->
            dao.upsert(sub.copy(id = 0, syncId = newSyncId(), parentSyncId = copy.syncId, createdAt = copy.createdAt))
        }
        copy.copy(id = id)
    }

    // --- Housekeeping ---

    /** On launch: drop stale unsynced tombstones and repair colliding positions per ordering space. */
    suspend fun maintain(now: Long = System.currentTimeMillis()) = inTransaction {
        dao.deleteUnsyncedTombstones(TombstonePolicy.cutoff(now))
        val byParent = dao.getAll().groupBy { it.parentSyncId }
        val toUpdate = mutableListOf<Todo>()
        for ((_, group) in byParent) {
            val ordered = group.sortedWith(compareBy({ it.position }, { it.createdAt }))
            if (Positions.needsRenormalize(ordered.map { it.position })) {
                val keys = Positions.renormalized(ordered.size)
                ordered.forEachIndexed { i, t -> toUpdate += t.withPosition(keys[i]) }
            }
        }
        if (toUpdate.isNotEmpty()) dao.upsertAll(toUpdate)
    }

    /** Holds the process-wide TodoRepository singleton. */
    companion object {
        @Volatile private var instance: TodoRepository? = null
        fun get(context: Context): TodoRepository =
            instance ?: synchronized(this) {
                instance ?: TodoRepository(context).also { instance = it }
            }
    }
}
