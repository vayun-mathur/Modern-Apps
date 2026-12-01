package com.vayunmathur.todo.domain

import com.vayunmathur.todo.data.Todo
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals

class TodoDigestCountsTest {
    private val zone = TimeZone.of("America/Los_Angeles")
    private val now = DueDates.at(LocalDate(2026, 3, 4), LocalTime(10, 0), zone)
    private fun day(offset: Int) = DueDates.startOfDay(LocalDate(2026, 3, 4 + offset), zone)

    @Test
    fun `digest counts match the today view for blocked and deferred tasks`() {
        val todos = listOf(
            Todo(syncId = "blocker", title = "Blocker"),
            Todo(syncId = "blocked", title = "Blocked", blockedBy = listOf("blocker"), dueAt = day(0)),
            Todo(syncId = "overdue", title = "Overdue", dueAt = day(-1)),
            Todo(syncId = "deferred", title = "Deferred", dueAt = day(0), startAt = day(2)),
            Todo(syncId = "genuine", title = "Genuine today", dueAt = day(0)),
            Todo(syncId = "sub", title = "Subtask due today", parentSyncId = "genuine", dueAt = day(0)),
            Todo(syncId = "done", title = "Done today", dueAt = day(0), done = true, completedAt = now),
            Todo(syncId = "future", title = "Future", dueAt = day(3)),
            Todo(syncId = "nodate", title = "No date"),
        )
        val counts = TodoQuery.digestCounts(todos, emptyList(), now, zone)
        assertEquals(1, counts.today)
        assertEquals(1, counts.overdue)
    }

    @Test
    fun `timed task due earlier today is overdue not today`() {
        val todos = listOf(
            Todo(
                syncId = "timed",
                title = "Timed earlier",
                dueAt = DueDates.at(LocalDate(2026, 3, 4), LocalTime(9, 0), zone),
                dueAllDay = false,
            ),
            Todo(syncId = "later", title = "Later today", dueAt = day(0)),
        )
        val counts = TodoQuery.digestCounts(todos, emptyList(), now, zone)
        assertEquals(1, counts.today)
        assertEquals(1, counts.overdue)
    }
}
