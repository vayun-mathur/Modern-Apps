package com.vayunmathur.todo.platform

import com.vayunmathur.todo.data.getLists
import com.vayunmathur.todo.data.nextListPosition
import com.vayunmathur.todo.data.upsertList
import android.content.Context
import android.net.Uri
import com.vayunmathur.todo.data.Todo
import com.vayunmathur.todo.data.TodoList
import com.vayunmathur.todo.data.TodoRepository
import com.vayunmathur.todo.data.newSyncId
import com.vayunmathur.todo.domain.Positions
import com.vayunmathur.todo.domain.format.ExportFormat
import com.vayunmathur.todo.domain.format.ExportSource
import com.vayunmathur.todo.domain.format.ImportedTask
import com.vayunmathur.todo.domain.format.TodoCsv
import com.vayunmathur.todo.domain.format.TodoTxt
import com.vayunmathur.todo.domain.format.VTodo
import kotlinx.datetime.TimeZone

/** Streams todo.txt / CSV / iCalendar files through the Storage Access Framework. */
class TodoDataTransfer(private val context: Context, private val repo: TodoRepository) {

    suspend fun export(uri: Uri, format: ExportFormat) {
        val source = ExportSource(repo.getAll(), repo.getLists())
        val zone = TimeZone.currentSystemDefault()
        val text = when (format) {
            ExportFormat.TODO_TXT -> TodoTxt.export(source, zone)
            ExportFormat.CSV -> TodoCsv.export(source, zone)
            ExportFormat.ICALENDAR -> VTodo.export(source, zone)
        }
        val stream = context.contentResolver.openOutputStream(uri, "wt")
            ?: throw java.io.IOException("Unable to open output stream for $uri")
        stream.use { it.write(text.toByteArray(Charsets.UTF_8)) }
    }

    /** Reads a file and picks the format from its content. */
    fun read(uri: Uri): List<ImportedTask> {
        val stream = context.contentResolver.openInputStream(uri)
            ?: throw java.io.IOException("Unable to open input stream for $uri")
        val bytes = stream.use { it.readBytes() }
        val text = bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF")
        val zone = TimeZone.currentSystemDefault()
        val firstLine = text.lineSequence().firstOrNull().orEmpty().trimStart()
        val isCsv = firstLine.startsWith("Title,", true) || firstLine.startsWith("\"Title\",", true)
        return when {
            text.contains("BEGIN:VCALENDAR", ignoreCase = true) -> VTodo.parse(text, zone)
            isCsv -> TodoCsv.parse(text, zone)
            else -> TodoTxt.parse(text, zone)
        }.filter { it.title.isNotBlank() }
    }

    /** Inserts [tasks] with fresh identities, creating missing lists by name. Returns the count. */
    suspend fun import(tasks: List<ImportedTask>): Int = repo.inTransaction {
        val lists = repo.getLists().associateBy { it.name.lowercase() }.toMutableMap()
        val idsByRef = mutableMapOf<String, String>()
        val assignedSyncIds = tasks.map { task ->
            val syncId = newSyncId()
            if (task.ref != null && task.ref !in idsByRef) idsByRef[task.ref] = syncId
            syncId
        }
        var position = repo.nextPosition()
        val now = System.currentTimeMillis()
        tasks.forEachIndexed { index, task ->
            val listSyncId = task.listName?.let { name ->
                val key = name.lowercase()
                var list = lists[key]
                val section = task.section?.takeIf { it.isNotBlank() }
                if (list == null) {
                    val sections = listOfNotNull(section)
                    val created = TodoList(name = name, position = repo.nextListPosition(), sections = sections)
                    val id = repo.upsertList(created)
                    list = created.copy(id = id)
                    lists[key] = list
                } else if (section != null && section !in list.sections) {
                    val updated = list.copy(sections = list.sections + section)
                    repo.upsertList(updated)
                    list = updated
                    lists[key] = list
                }
                list.syncId
            }
            val parentSyncId = task.parentRef?.takeIf { it != task.ref }?.let { idsByRef[it] }
            repo.upsert(
                Todo(
                    syncId = assignedSyncIds[index],
                    title = task.title,
                    notes = task.notes,
                    done = task.done,
                    dueAt = task.dueAt,
                    dueAllDay = task.dueAllDay,
                    priority = task.priority,
                    listSyncId = listSyncId,
                    section = task.section,
                    tags = task.tags,
                    recurrence = task.recurrence,
                    startAt = task.startAt,
                    createdAt = task.createdAt ?: now,
                    completedAt = task.completedAt ?: if (task.done) now else null,
                    parentSyncId = parentSyncId,
                    position = position,
                ),
            )
            position = Positions.after(position)
        }
        tasks.size
    }
}
