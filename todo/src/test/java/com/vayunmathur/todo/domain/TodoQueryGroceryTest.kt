package com.vayunmathur.todo.domain

import com.vayunmathur.todo.data.Todo
import com.vayunmathur.todo.data.TodoList
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TodoQueryGroceryTest {
    private val zone = TimeZone.of("America/Los_Angeles")
    private val now = DueDates.at(LocalDate(2026, 3, 4), LocalTime(10, 0), zone)
    private fun day(offset: Int) = DueDates.startOfDay(LocalDate(2026, 3, 4 + offset), zone)

    private val shopping = TodoList(syncId = "s", name = "Shopping", position = 1.0)
    private val groceriesList = TodoList(syncId = "g", name = " groceries ", position = 2.0)
    private val work = TodoList(syncId = "w", name = "Work", position = 3.0)
    private val lists = listOf(shopping, groceriesList, work)

    private val todos = listOf(
        Todo(id = 1, syncId = "a", title = "2x Milk", tags = listOf("Grocery"), position = 1.0),
        Todo(id = 2, syncId = "b", title = "Eggs", listSyncId = "s", position = 2.0),
        Todo(id = 3, syncId = "c", title = "Rice", listSyncId = "g", position = 3.0),
        Todo(id = 4, syncId = "d", title = "Report", listSyncId = "w", position = 4.0),
        Todo(id = 5, syncId = "e", title = "Bread", tags = listOf("grocery"), done = true, completedAt = now - 1000, position = 5.0),
        Todo(id = 6, syncId = "f", title = "Old bread", tags = listOf("grocery"), done = true, completedAt = day(-1), position = 6.0),
        Todo(id = 7, syncId = "g7", title = "Future milk", tags = listOf("grocery"), startAt = day(2), position = 7.0),
        Todo(id = 8, syncId = "h", title = "Plain task", position = 8.0),
    )

    private fun build(view: TodoView = TodoView.Grocery) =
        TodoQuery.build(TodoQuery.Input(todos, lists, view, now = now, zone = zone))

    @Test
    fun `grocery view shows tagged and grocery-list open tasks plus completed today`() {
        val m = build()
        // Grouped by list (Shopping, groceries-list, then no-list), so order is group order.
        assertEquals(listOf(2L, 3L, 1L, 7L), m.groups.flatMap { g -> g.rows.map { it.todo.id } })
        assertEquals(listOf(5L), m.completed.map { it.todo.id })
    }

    @Test
    fun `grocery view groups by list with no-list last`() {
        val m = build()
        // Shopping (position 1) before Groceries list (position 2); tagged inbox items have no list.
        assertEquals(listOf("s", "g", null), m.groups.map { (it.key as GroupKey.ListGroup).listSyncId })
        assertTrue(m.groups.all { it.rows.isNotEmpty() })
    }

    @Test
    fun `grocery count is open count for drawer`() {
        val counts = TodoQuery.counts(todos, lists, now, zone)
        assertEquals(4, counts[TodoView.Grocery])
    }

    @Test
    fun `rows carry parsed grocery quantity`() {
        val row = build().groups.flatMap { it.rows }.first { it.todo.id == 1L }
        assertEquals(Grocery.Parsed("Milk", "×2"), row.groceryItem)
    }

    @Test
    fun `grocery key round trips`() {
        assertEquals("groceries", TodoView.Grocery.key)
        assertEquals(TodoView.Grocery, TodoView.fromKey("groceries"))
        assertTrue(TodoView.Grocery in TodoView.smartViews)
    }
}
