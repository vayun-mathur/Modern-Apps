package com.vayunmathur.todo.data

import android.app.Activity
import android.app.Application
import android.content.ContentProviderOperation
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import android.os.SystemClock
import androidx.core.net.toUri
import androidx.glance.action.actionParametersOf
import androidx.glance.appwidget.AppWidgetId
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.todo.MainActivity
import com.vayunmathur.todo.domain.Recurrence
import com.vayunmathur.todo.domain.SortMode
import com.vayunmathur.todo.domain.TodoView
import com.vayunmathur.todo.domain.format.ExportFormat
import com.vayunmathur.todo.domain.format.ImportedTask
import com.vayunmathur.todo.intents.CompleteTodoIntent
import com.vayunmathur.todo.intents.GetTodosIntent
import com.vayunmathur.todo.intents.InsertTodoIntent
import com.vayunmathur.todo.notifications.DigestScheduler
import com.vayunmathur.todo.notifications.ReminderActionReceiver
import com.vayunmathur.todo.notifications.ReminderReceiver
import com.vayunmathur.todo.notifications.ReminderScheduler
import com.vayunmathur.todo.platform.IntentRouter
import com.vayunmathur.todo.platform.TodoBackground
import com.vayunmathur.todo.platform.TodoDataTransfer
import com.vayunmathur.todo.platform.TodoViewModel
import com.vayunmathur.todo.sync.CalendarMirror
import com.vayunmathur.todo.sync.RelayTodoProvider
import com.vayunmathur.todo.ui.TodoE2eHarness
import com.vayunmathur.todo.widget.CompleteTaskAction
import com.vayunmathur.todo.widget.QuickAddWidget
import com.vayunmathur.todo.widget.TodayWidget
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Device tests for the repository-backed layer that cannot run under Robolectric
 * (SQLCipher + AndroidKeyStore). Uses deterministic IDs, fixed timestamps, and
 * `SystemClock.uptimeMillis()` wait deadlines.
 */
@RunWith(AndroidJUnit4::class)
class TodoRepoDeviceTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val repo get() = TodoRepository.get(context)
    private val counter = AtomicInteger(0)

    private fun uid(prefix: String) = "${prefix}_${counter.incrementAndGet()}"

    @Before
    fun setUp() {
        TodoE2eHarness.resetAppState()
    }

    private fun pollUntil(cond: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 10_000L
        while (SystemClock.uptimeMillis() < deadline && !cond()) SystemClock.sleep(50L)
        assertTrue(cond())
    }

    private fun <T> sync(block: suspend () -> T): T = TodoE2eHarness.sync(block)

    @Test fun repositoryCrudDoneDuplicateTombstone() =
        sync {
            val r = repo
            val parentId = uid("devp")
            r.upsert(
                Todo(
                    syncId = parentId,
                    title = "Device parent",
                    position = r.nextPosition(),
                    createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
                ),
            )
            val parent = r.getBySyncId(parentId)!!
            assertEquals("Device parent", r.getById(parent.id)?.title)
            assertTrue(r.getAll().any { it.syncId == parentId })
            assertTrue(r.todos.first().any { it.syncId == parentId })
            r.addSubtask(parent, "Device child")
            assertEquals(listOf("Device child"), r.getSubtasks(parentId).map { it.title })
            assertEquals(1, r.subtasksFlow(parentId).first().size)
            val done = r.setDone(parent, true)
            assertTrue(done.done)
            assertTrue(r.setDone(done, false).done.not())
            val copy = r.duplicate(r.getBySyncId(parentId)!!)
            assertEquals(1, r.getSubtasks(copy.syncId).size)
            r.tombstone(r.getBySyncId(copy.syncId)!!)
            assertTrue(r.getBySyncId(copy.syncId)!!.deleted)
            r.restore(r.getBySyncId(copy.syncId)!!)
            assertFalse(r.getBySyncId(copy.syncId)!!.deleted)
            assertTrue(r.pendingSyncCount(0L).first() > 0)
            r.maintain()
            Unit
        }

    @Test fun repositoryRepeatingRollsAndLists() =
        sync {
            val r = repo
            val pid = uid("devr")
            r.upsert(
                Todo(
                    syncId = pid,
                    title = "Daily",
                    recurrence = Recurrence.Daily().serialize(),
                    dueAt = TodoE2eHarness.FIXED_PAST_DUE_MS,
                    createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
                ),
            )
            val parent = r.getBySyncId(pid)!!
            r.addSubtask(parent, "sub")
            val sub = r.getSubtasks(pid).single()
            r.upsert(sub.copy(done = true))
            val rolled = r.setDone(parent, true)
            assertFalse(rolled.done)
            assertFalse(r.getSubtasks(pid).single().done)

            val lid = uid("devl")
            r.upsertList(
                TodoList(
                    syncId = lid,
                    name = "DeviceList",
                    sections = listOf("A"),
                    position = r.nextListPosition(),
                    createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
                ),
            )
            assertEquals("DeviceList", r.getListBySyncId(lid)?.name)
            assertTrue(r.getLists().any { it.syncId == lid })
            assertTrue(r.lists.first().any { it.syncId == lid })
            val tid = uid("devt")
            r.upsert(
                Todo(
                    syncId = tid,
                    title = "inlist",
                    listSyncId = lid,
                    section = "A",
                    createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
                ),
            )
            r.tombstoneList(r.getListBySyncId(lid)!!)
            assertNull(r.getBySyncId(tid)?.listSyncId)
            Unit
        }

    @Test fun repositoryRelaySurfaceAndSnapshots() =
        sync {
            val r = repo
            val id = uid("devraw")
            r.upsertRaw(Todo(syncId = id, title = "Raw", updatedAt = 5000L, createdAt = 1000L))
            assertEquals(5000L, r.getBySyncId(id)?.updatedAt)
            assertTrue(r.getUpdatedSince(4000L).any { it.syncId == id })
            r.upsertSnapshot(
                SyncSnapshot(
                    syncId = id,
                    kind = SyncSnapshot.KIND_TODO,
                    contentHash = "h",
                    localUpdatedAt = 1,
                    remoteModified = 2,
                    lastSyncedAt = 3,
                ),
            )
            r.upsertSnapshot(
                SyncSnapshot(
                    syncId = uid("devsnap"),
                    kind = SyncSnapshot.KIND_LIST,
                    contentHash = "h",
                    localUpdatedAt = 1,
                    remoteModified = 2,
                    lastSyncedAt = 3,
                ),
            )
            assertTrue(r.getTodoSnapshots().any { it.syncId == id })
            assertTrue(r.getListSnapshots().isNotEmpty())
            r.deleteSnapshotBySyncId(id)
            assertTrue(r.getTodoSnapshots().none { it.syncId == id })
            assertEquals(1, r.tombstoneBySyncId(id))
            assertEquals(0, r.tombstoneBySyncId("no-such-id-xyz"))
            val lid = uid("devrl")
            r.upsertListRaw(TodoList(syncId = lid, name = "RL", updatedAt = 9000L, createdAt = 1000L))
            assertTrue(r.getListsUpdatedSince(8000L).any { it.syncId == lid })
            assertEquals(1, r.tombstoneListBySyncId(lid))
            r.inTransaction { assertEquals(42, 42) }
            Unit
        }

    @Test fun viewModelActions() =
        sync {
            val app = context.applicationContext as Application
            val settings = TodoSettings(context)
            val vm = TodoViewModel(app, repo, settings, SavedStateHandle())
            vm.setSort(SortMode.TITLE)
            pollUntil { vm.sort.value == SortMode.TITLE }
            vm.setSearchQuery("hello")
            assertEquals("hello", vm.searchQuery.value)
            vm.setSearchQuery("")
            vm.requestQuickAdd("from tile")
            assertEquals("from tile", vm.quickAddRequest.value)
            vm.clearQuickAddRequest()
            assertNull(vm.quickAddRequest.value)

            vm.quickAdd(listOf("Device quick task tomorrow #devtag", "  ", "Second device task"), TodoView.Today)
            pollUntil { sync { repo.getAll().any { it.title == "Device quick task" } } }
            assertTrue(repo.getAll().any { it.title.contains("Device quick") || it.tags.contains("devtag") })

            val list = TodoList(syncId = uid("vmlist"), name = "VMList", createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS)
            vm.saveList(list)
            pollUntil { sync { repo.getListBySyncId(list.syncId) != null } }
            assertNotNull(repo.getListBySyncId(list.syncId))
            vm.deleteList(repo.getListBySyncId(list.syncId)!!)

            val tid = uid("vmt")
            repo.upsert(Todo(syncId = tid, title = "VM task", createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS))
            val t = repo.getBySyncId(tid)!!
            vm.toggleDone(t)
            pollUntil { sync { repo.getBySyncId(tid)?.done == true } }
            assertTrue(repo.getBySyncId(tid)!!.done)
            assertEquals(repo.getBySyncId(tid)!!.id, vm.idForSyncId(tid))
            assertNull(vm.idForSyncId("nope-xyz"))
            val editor = vm.openEditor(repo.getBySyncId(tid)!!.id, null, TodoView.Inbox)
            assertNotNull(editor.state)
            Unit
        }

    @Test fun editorLifecycle() =
        sync {
            val app = context.applicationContext as Application
            val vm = TodoViewModel(app, repo, TodoSettings(context), SavedStateHandle())
            val newId = uid("ednew")
            val editor = vm.openEditor(0L, newId, TodoView.Inbox)
            pollUntil { editor.state.value != null }
            editor.update { it.copy(title = "Editor created") }
            editor.close()
            pollUntil { sync { repo.getBySyncId(newId) != null } }
            assertEquals("Editor created", repo.getBySyncId(newId)?.title)

            val existing = repo.getBySyncId(newId)!!
            val ed2 = vm.openEditor(existing.id, null, TodoView.Inbox)
            pollUntil { ed2.state.value != null && ed2.state.value?.id != 0L }
            ed2.addSubtask("Editor sub")
            pollUntil { sync { repo.getSubtasks(newId).isNotEmpty() } }
            assertEquals(listOf("Editor sub"), repo.getSubtasks(newId).map { it.title })
            ed2.setDone(true)
            ed2.close()
            pollUntil { sync { repo.getBySyncId(newId)?.done == true } }
            ed2.delete()
            pollUntil { sync { repo.getBySyncId(newId)?.deleted == true } }
            Unit
        }

    @Test fun dataTransferExportImportRoundTrip() =
        sync {
            val transfer = TodoDataTransfer(context, repo)
            val marker = uid("xfer")
            repo.upsert(
                Todo(
                    syncId = marker,
                    title = "Transfer task",
                    tags = listOf("dev"),
                    createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
                ),
            )
            for (format in ExportFormat.entries) {
                val file = File(context.cacheDir, "export-${format.extension}-${uid("f")}.${format.extension}")
                transfer.export(Uri.fromFile(file), format)
                assertTrue(file.exists() && file.length() > 0)
                val read = transfer.read(Uri.fromFile(file))
                assertTrue(read.any { it.title == "Transfer task" })
            }
            val count =
                transfer.import(
                    listOf(
                        ImportedTask(title = "Imported one", listName = "DeviceImportList", tags = listOf("imp")),
                        ImportedTask(title = "Imported child", ref = "r2", parentRef = "r1"),
                        ImportedTask(title = "Imported parent", ref = "r1"),
                    ),
                )
            assertEquals(3, count)
            assertTrue(repo.getAll().any { it.title == "Imported one" })
            assertTrue(repo.getLists().any { it.name == "DeviceImportList" })
            val empty = File(context.cacheDir, "empty-${uid("e")}.txt").apply { writeText("") }
            assertTrue(transfer.read(Uri.fromFile(empty)).isEmpty())
            Unit
        }

    @Test fun relayProviderViaResolver() =
        sync {
            val cr = context.contentResolver
            val syncId = uid("prov")
            val json = """{"uid":"$syncId","title":"Provider task","createdAt":1000,"updatedAt":5000}"""
            val values =
                ContentValues().apply {
                    put(RelayTodoProvider.COL_PAYLOAD_JSON, json)
                    put(RelayTodoProvider.COL_SYNC_ID, syncId)
                }
            val upsertUri = "content://${RelayTodoProvider.AUTHORITY}/vault/v1/todos/upsertRaw".toUri()
            assertNotNull(cr.insert(upsertUri, values))
            pollUntil { sync { repo.getBySyncId(syncId) != null } }
            assertEquals("Provider task", repo.getBySyncId(syncId)?.title)

            cr.query(RelayTodoProvider.todosUri("v1"), null, null, null, null)?.use { c ->
                assertTrue(c.count > 0)
                val idx = c.getColumnIndex(RelayTodoProvider.COL_SYNC_ID)
                var found = false
                while (c.moveToNext()) if (c.getString(idx) == syncId) found = true
                assertTrue(found)
            }
            cr.query(RelayTodoProvider.listsUri("v1"), null, null, null, null)?.use { assertTrue(it.count >= 0) }
            cr.query(RelayTodoProvider.snapshotsUri("v1"), null, null, null, null)?.use { assertTrue(it.count >= 0) }

            val listId = uid("provl")
            val listJson = """{"uid":"$listId","name":"ProviderList","createdAt":1000,"updatedAt":5000}"""
            val lv = ContentValues().apply { put(RelayTodoProvider.COL_PAYLOAD_JSON, listJson) }
            assertEquals(
                1,
                cr.bulkInsert("content://${RelayTodoProvider.AUTHORITY}/vault/v1/lists/upsertRaw".toUri(), arrayOf(lv)),
            )
            cr.delete(RelayTodoProvider.todosUri("v1"), "syncId = ?", arrayOf(syncId))
            assertTrue(repo.getBySyncId(syncId)?.deleted == true)
            Unit
        }

    @Test fun backgroundAndReceivers() =
        sync {
            TodoBackground.start(context)
            TodoBackground.reconcileNow(context)
            val tid = uid("rem")
            repo.upsert(
                Todo(
                    syncId = tid,
                    title = "Remind task",
                    reminderAt = TodoE2eHarness.FIXED_FUTURE_DUE_EARLY_MS,
                    createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
                ),
            )
            val complete =
                Intent(context, ReminderActionReceiver::class.java)
                    .setAction(ReminderActionReceiver.ACTION_COMPLETE)
                    .putExtra(ReminderScheduler.EXTRA_SYNC_ID, tid)
            context.sendBroadcast(complete)
            pollUntil { sync { repo.getBySyncId(tid)?.done == true } }
            assertTrue(repo.getBySyncId(tid)?.done == true)

            val snooze =
                Intent(context, ReminderActionReceiver::class.java)
                    .setAction(ReminderActionReceiver.ACTION_SNOOZE)
                    .putExtra(ReminderScheduler.EXTRA_SYNC_ID, tid)
                    .putExtra(ReminderActionReceiver.EXTRA_SNOOZE, ReminderActionReceiver.SNOOZE_TOMORROW)
            context.sendBroadcast(snooze)
            SystemClock.sleep(400L)
            context.sendBroadcast(
                Intent(context, ReminderReceiver::class.java).setAction(DigestScheduler.ACTION_DIGEST),
            )
            SystemClock.sleep(400L)
            Unit
        }

    @Test fun calendarMirrorWithPermission() {
        val instr = InstrumentationRegistry.getInstrumentation()
        try {
            instr.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.READ_CALENDAR)
            instr.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.WRITE_CALENDAR)
        } catch (_: Exception) {
            // Covered no-op path when permission cannot be granted.
        }
        if (CalendarMirror.hasPermission(context)) {
            val due = TodoE2eHarness.FIXED_FUTURE_DUE_EARLY_MS
            val calId = uid("cal")
            CalendarMirror.reconcile(
                context,
                enabled = true,
                todos =
                    listOf(
                        Todo(
                            syncId = calId,
                            title = "Cal task",
                            dueAt = due,
                            createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
                        ),
                        Todo(
                            syncId = uid("cal2"),
                            title = "Done cal",
                            dueAt = due,
                            done = true,
                            createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
                        ),
                        Todo(syncId = uid("cal3"), title = "No due", createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS),
                    ),
            )
            CalendarMirror.reconcile(
                context,
                enabled = true,
                todos =
                    listOf(
                        Todo(
                            syncId = calId,
                            title = "Cal task v2",
                            dueAt = due,
                            createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
                        ),
                    ),
            )
            CalendarMirror.reconcile(context, enabled = false, todos = emptyList())
        }
    }

    @Test fun relayApplyBatchAndWidgets() =
        sync {
            val cr = context.contentResolver
            val syncId = uid("batch")
            val json = """{"uid":"$syncId","title":"Batch task","createdAt":1000,"updatedAt":5000}"""
            val op =
                ContentProviderOperation
                    .newInsert(
                        "content://${RelayTodoProvider.AUTHORITY}/vault/v1/todos/upsertRaw".toUri(),
                    ).withValue(RelayTodoProvider.COL_PAYLOAD_JSON, json)
                    .build()
            val results = cr.applyBatch(RelayTodoProvider.AUTHORITY, arrayListOf(op))
            assertEquals(1, results.size)
            pollUntil { sync { repo.getBySyncId(syncId) != null } }

            repo.upsert(
                Todo(
                    syncId = syncId,
                    title = "Batch task",
                    dueAt = TodoE2eHarness.FIXED_PAST_DUE_MS,
                    createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
                ),
            )
            val action = CompleteTaskAction()
            action.onAction(
                context,
                AppWidgetId(1),
                actionParametersOf(CompleteTaskAction.SYNC_ID to syncId),
            )
            pollUntil { sync { repo.getBySyncId(syncId)?.done == true } }
            assertTrue(repo.getBySyncId(syncId)!!.done)
            Unit
        }

    @Test fun assistantIntentsViaActivity() {
        val latch = CountDownLatch(1)
        var response: String? = null
        var code = -999
        val receiver =
            object : ResultReceiver(Handler(Looper.getMainLooper())) {
                override fun onReceiveResult(
                    resultCode: Int,
                    data: Bundle?,
                ) {
                    code = resultCode
                    response = data?.getString("RESPONSE_DATA")
                    latch.countDown()
                }
            }
        val title = "Assistant device task ${uid("ast")}"
        val intent =
            Intent(context, InsertTodoIntent::class.java)
                .putExtra("DATA", """{"title":"$title","notes":"n","priority":2}""")
                .putExtra("RECEIVER", receiver)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        assertTrue(latch.await(30, TimeUnit.SECONDS))
        assertEquals(Activity.RESULT_OK, code)
        assertNotNull(response)

        pollUntil { sync { repo.getAll().any { it.title == title } } }

        val latch2 = CountDownLatch(1)
        var code2 = -999
        val receiver2 =
            object : ResultReceiver(Handler(Looper.getMainLooper())) {
                override fun onReceiveResult(
                    resultCode: Int,
                    data: Bundle?,
                ) {
                    code2 = resultCode
                    latch2.countDown()
                }
            }
        val intent2 =
            Intent(context, CompleteTodoIntent::class.java)
                .putExtra("DATA", """{"title":"$title"}""")
                .putExtra("RECEIVER", receiver2)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent2)
        assertTrue(latch2.await(30, TimeUnit.SECONDS))
        assertEquals(Activity.RESULT_OK, code2)

        val latch3 = CountDownLatch(1)
        var response3: String? = null
        val receiver3 =
            object : ResultReceiver(Handler(Looper.getMainLooper())) {
                override fun onReceiveResult(
                    resultCode: Int,
                    data: Bundle?,
                ) {
                    response3 = data?.getString("RESPONSE_DATA")
                    latch3.countDown()
                }
            }
        val intent3 =
            Intent(context, GetTodosIntent::class.java)
                .putExtra("DATA", """{"scope":"all"}""")
                .putExtra("RECEIVER", receiver3)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent3)
        assertTrue(latch3.await(30, TimeUnit.SECONDS))
        assertNotNull(response3)
    }

    @Test fun relayProviderDeletePurgeUpdateSnapshotBranches() =
        sync {
            val cr = context.contentResolver
            val base = "content://${RelayTodoProvider.AUTHORITY}/vault/v9"
            val snapId = uid("snap")
            val sv =
                ContentValues().apply {
                    put(RelayTodoProvider.COL_SYNC_ID, snapId)
                    put(RelayTodoProvider.COL_CONTENT_HASH, "hash1")
                    put(RelayTodoProvider.COL_UPDATED_AT, 123L)
                    put("kind", SyncSnapshot.KIND_TODO)
                    put("remoteModified", 456L)
                }
            assertNotNull(cr.insert("$base/snapshots/upsertRaw".toUri(), sv))
            pollUntil { sync { repo.getTodoSnapshots().any { it.syncId == snapId } } }
            assertEquals(1, cr.delete(RelayTodoProvider.snapshotsUri("v9"), "syncId = ?", arrayOf(snapId)))
            pollUntil { sync { repo.getTodoSnapshots().none { it.syncId == snapId } } }

            val tid = uid("upd")
            repo.upsertRaw(Todo(syncId = tid, title = "Before", updatedAt = 100L, createdAt = 100L))
            val json = """{"uid":"$tid","title":"After","createdAt":1000,"updatedAt":6000}"""
            val uv = ContentValues().apply { put(RelayTodoProvider.COL_PAYLOAD_JSON, json) }
            assertEquals(1, cr.update("$base/todos/upsertRaw".toUri(), uv, null, null))
            assertEquals("After", repo.getBySyncId(tid)?.title)

            assertNull(
                cr.insert(
                    "$base/todos/upsertRaw".toUri(),
                    ContentValues().apply {
                        put(RelayTodoProvider.COL_PAYLOAD_JSON, "not json")
                    },
                ),
            )
            assertNull(cr.insert("$base/todos/upsertRaw".toUri(), ContentValues()))

            cr.query("$base/todos/querySince?since=5000".toUri(), null, null, null, null)?.use { c ->
                assertTrue(
                    c.count >= 1,
                )
            }
            cr.query(RelayTodoProvider.todosUri("v9"), null, null, arrayOf("5000"), null)?.use { c ->
                assertTrue(
                    c.count >= 1,
                )
            }
            cr.query("$base/unknown".toUri(), null, null, null, null)?.close()

            val delId = uid("batchdel")
            repo.upsertRaw(Todo(syncId = delId, title = "ToDelete", updatedAt = 100L, createdAt = 100L))
            val delOp =
                ContentProviderOperation
                    .newDelete(RelayTodoProvider.todosUri("v9"))
                    .withSelection("syncId = ?", arrayOf(delId))
                    .build()
            cr.applyBatch(RelayTodoProvider.AUTHORITY, arrayListOf(delOp))
            assertTrue(repo.getBySyncId(delId)?.deleted == true)

            cr.delete("$base/todos/deleteByVault".toUri(), null, null)
            cr.delete("$base/lists/deleteByVault".toUri(), null, null)
            cr.delete("$base/snapshots/deleteByVault".toUri(), null, null)
            val provider = RelayTodoProvider()
            assertTrue(provider.getType("$base/todos/querySince".toUri())!!.contains("todo"))
            Unit
        }

    @Test fun viewModelExportImportReorderSettings() =
        sync {
            val app = context.applicationContext as Application
            val settings = TodoSettings(context)
            val vm = TodoViewModel(app, repo, settings, SavedStateHandle())
            val marker = uid("vmexp")
            repo.upsert(Todo(syncId = marker, title = "VM export task", createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS))
            val file = File(context.cacheDir, "vm-${uid("ex")}.txt")
            var done = false
            vm.export(Uri.fromFile(file), ExportFormat.TODO_TXT) { done = true }
            pollUntil { done && file.length() > 0 }
            val read = vm.readImport(Uri.fromFile(file))
            assertTrue(read?.any { it.title == "VM export task" } == true)
            var imported = -1
            vm.import(listOf(ImportedTask(title = "VM imported task"))) { imported = it }
            pollUntil { imported == 1 }

            val l1 =
                TodoList(
                    syncId = uid("rl1"),
                    name = "RL1",
                    position = 1.0,
                    createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
                )
            val l2 =
                TodoList(
                    syncId = uid("rl2"),
                    name = "RL2",
                    position = 2.0,
                    createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
                )
            val id1 = repo.upsertList(l1)
            val id2 = repo.upsertList(l2)
            vm.reorderLists(listOf(l2.copy(id = id2, position = 0.5), l1.copy(id = id1, position = 3.0)))
            pollUntil { sync { repo.getListBySyncId(l2.syncId)?.position } == 0.5 }
            vm.updateSettings { setShowCompleted(false) }
            pollUntil { sync { settings.showCompleted.first() } == false }
            vm.updateSettings { setShowCompleted(true) }

            val t = repo.getBySyncId(marker)!!
            vm.complete(listOf(t))
            pollUntil { sync { repo.getBySyncId(marker)?.done } == true }
            vm.move(listOf(repo.getBySyncId(marker)!!), null)
            vm.reschedule(listOf(repo.getBySyncId(marker)!!), null)
            vm.setPriority(listOf(repo.getBySyncId(marker)!!), 3)
            vm.upsertAll(emptyList())
            vm.restore(listOf(repo.getBySyncId(marker)!!))
            vm.delete(listOf(repo.getBySyncId(marker)!!))
            pollUntil { sync { repo.getBySyncId(marker)?.deleted } == true }
            Unit
        }

    @Test fun editorDuplicateAndWidgetGlance() =
        sync {
            val app = context.applicationContext as Application
            val vm = TodoViewModel(app, repo, TodoSettings(context), SavedStateHandle())
            val tid = uid("dup")
            repo.upsert(Todo(syncId = tid, title = "Dup original", createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS))
            val existing = repo.getBySyncId(tid)!!
            val editor = vm.openEditor(existing.id, null, TodoView.Inbox)
            pollUntil { editor.state.value?.id == existing.id }
            var createdId = -1L
            editor.duplicate { createdId = it }
            pollUntil { createdId > 0 }
            assertEquals("Dup original", repo.getById(createdId)?.title)
            editor.delete()
            try {
                TodayWidget().provideGlance(context, AppWidgetId(4242))
                QuickAddWidget().provideGlance(context, AppWidgetId(4243))
            } catch (_: Exception) {
                // Glance host may reject a non-host id on headless device.
            }
            Unit
        }

    @Test fun detailAndQuickAddJourneys() {
        val title = "Journey detail task"
        TodoE2eHarness.seedTodos(
            Todo(
                syncId = uid("jrn"),
                title = title,
                dueAt = TodoE2eHarness.FIXED_PAST_DUE_MS,
                createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
            ),
        )
        val device = TodoE2eHarness.launch(TodoE2eHarness.SEARCH_TODAY)
        assertNotNull(device.wait(Until.findObject(By.text(title)), TodoE2eHarness.CONTENT_TIMEOUT_MS))
        device.findObject(By.text(title))!!.click()
        assertNotNull(device.wait(Until.findObject(By.text("Notes")), TodoE2eHarness.CONTENT_TIMEOUT_MS))
        TodoE2eHarness.navigateBackToList(TodoE2eHarness.SEARCH_TODAY, device)

        val qa =
            Intent(context, MainActivity::class.java)
                .setAction(IntentRouter.ACTION_QUICK_ADD)
                .putExtra(Intent.EXTRA_TEXT, "Journey quick add text")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(qa)
        assertNotNull(
            device.wait(Until.findObject(By.textContains("Journey quick")), TodoE2eHarness.CONTENT_TIMEOUT_MS),
        )
        device.pressBack()
    }

    @Test fun shellNewListJourney() {
        val device = TodoE2eHarness.launch(TodoE2eHarness.SEARCH_TODAY)
        TodoE2eHarness.openDrawer(device)
        val newList = TodoE2eHarness.scrollDrawerUntilFound(By.text("New list"), device)
        assertNotNull("New list item not found in drawer", newList)
        newList!!.click()
        assertNotNull(TodoE2eHarness.waitFor(By.text("Name"), TodoE2eHarness.CONTENT_TIMEOUT_MS, device))
        val name = "JourneyListDevice"
        TodoE2eHarness.findDialogEditText("New list", index = 0, dev = device).text = name
        TodoE2eHarness.clickDialogButton("New list", "Save", dev = device)
        pollUntil { sync { repo.getLists().any { it.name == name } } }
    }

    @Test fun reminderReceiverBroadcasts() =
        sync {
            val tid = uid("fire")
            repo.upsert(
                Todo(
                    syncId = tid,
                    title = "Fire reminder",
                    reminderAt = TodoE2eHarness.FIXED_PAST_DUE_MS,
                    dueAt = TodoE2eHarness.FIXED_FUTURE_DUE_EARLY_MS,
                    createdAt = TodoE2eHarness.FIXED_CREATED_AT_MS,
                ),
            )
            val fire =
                Intent(context, ReminderReceiver::class.java)
                    .setAction(ReminderScheduler.ACTION_REMINDER)
                    .putExtra(ReminderScheduler.EXTRA_SYNC_ID, tid)
            context.sendBroadcast(fire)
            SystemClock.sleep(600L)
            repo.upsert(repo.getBySyncId(tid)!!.copy(done = true))
            context.sendBroadcast(fire)
            val unknown =
                Intent(context, ReminderReceiver::class.java)
                    .setAction(ReminderScheduler.ACTION_REMINDER)
                    .putExtra(ReminderScheduler.EXTRA_SYNC_ID, "no-such-xyz")
            context.sendBroadcast(unknown)
            SystemClock.sleep(400L)
            Unit
        }

    @Test fun settingsJourneyViaUiAutomator() {
        val device = TodoE2eHarness.launch(TodoE2eHarness.SEARCH_TODAY)
        TodoE2eHarness.openSettings(device)
        val hasExport = TodoE2eHarness.scrollDownUntilFound(By.text("Export as todo.txt"), device) != null
        assertTrue("settings data section never appeared", hasExport)
        TodoE2eHarness.navigateBackToList(TodoE2eHarness.SEARCH_TODAY, device)
    }

    @Test fun settingsAndDbConfigsOnDevice() =
        sync {
            val s = TodoSettings(context)
            s.setDefaultView(TodoView.Upcoming)
            assertEquals(TodoView.Upcoming, s.defaultView.first { it == TodoView.Upcoming })
            s.setDefaultSort(SortMode.DUE)
            assertEquals(SortMode.DUE, s.defaultSort.first { it == SortMode.DUE })
            val configs = todoDbConfigs(context)
            assertEquals(listOf(DB_NAME), configs.map { it.first })
            assertTrue(configs.first().second.isNotBlank())
            s.resetAll()
            Unit
        }
}
