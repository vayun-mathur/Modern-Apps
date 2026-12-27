package com.vayunmathur.todo.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.todo.domain.Grocery
import com.vayunmathur.todo.domain.SortMode
import com.vayunmathur.todo.domain.TodoQuery
import com.vayunmathur.todo.domain.TodoView
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class GrocerySyncTest {
    private lateinit var harness: TestTodoRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        harness = TestTodoRepository.create(context)
    }

    @After
    fun tearDown() {
        harness.close()
    }

    @Test
    fun insertGroceryItemsTagsTasksForGroceryView() = runTest {
        val added =
            harness.repository.insertGroceryItems(
                items = listOf("3 cups flour", "  ", "2 salmon fillets"),
                sourceLabel = "Meal Plan (Dec 21 – Dec 27)",
                now = FIXED_NOW_MS,
            )
        assertEquals(2, added)

        val all = harness.repository.getAll()
        assertEquals(2, all.size)
        assertTrue(all.all { Grocery.TAG in it.tags })
        assertTrue(all.all { it.notes == "Meal Plan (Dec 21 – Dec 27)" })

        val model =
            TodoQuery.build(
                TodoQuery.Input(
                    todos = all,
                    lists = emptyList(),
                    view = TodoView.Grocery,
                    query = "",
                    sort = SortMode.MANUAL,
                    now = FIXED_NOW_MS,
                    zone = TimeZone.UTC,
                ),
            )
        val titles = model.groups.flatMap { g -> g.rows.map { it.todo.title } }
        assertEquals(listOf("3 cups flour", "2 salmon fillets"), titles)
    }

    @Test
    fun insertGroceryItemsRoutesIntoExistingGroceriesList() = runTest {
        harness.repository.upsertList(
            TodoList(syncId = "list-groceries", name = "Groceries", createdAt = FIXED_NOW_MS, updatedAt = FIXED_NOW_MS),
        )
        val added =
            harness.repository.insertGroceryItems(
                items = listOf("1 kg rice"),
                sourceLabel = "Weekly Plan",
                now = FIXED_NOW_MS,
            )
        assertEquals(1, added)
        val item = harness.repository.getAll().single()
        assertEquals("list-groceries", item.listSyncId)
        assertEquals(listOf(Grocery.TAG), item.tags)
    }

    private companion object {
        const val FIXED_NOW_MS = 1_798_300_000_000L
    }
}
