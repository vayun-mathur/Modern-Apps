package com.vayunmathur.launcher.platform

import android.app.Application
import android.content.ComponentName
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Looper
import android.os.Process
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.launcher.data.LauncherItemEntity
import com.vayunmathur.launcher.data.LauncherRepository
import com.vayunmathur.launcher.data.TvPrefs
import com.vayunmathur.launcher.data.TvSettings
import com.vayunmathur.launcher.data.inMemoryLauncherRepository
import com.vayunmathur.launcher.data.swapLauncherRepositoryDb
import com.vayunmathur.launcher.domain.CellRect
import com.vayunmathur.launcher.domain.ContainerRef
import com.vayunmathur.launcher.domain.GridPreview
import com.vayunmathur.launcher.domain.GridSpec
import com.vayunmathur.launcher.domain.LauncherItemType
import com.vayunmathur.launcher.domain.PackageKey
import com.vayunmathur.launcher.domain.WearWatchFace
import com.vayunmathur.launcher.domain.selectWearWatchFace
import com.vayunmathur.launcher.domain.toRaw
import com.vayunmathur.launcher.notifications.NotificationDotState
import com.vayunmathur.launcher.ui.components.CellMetrics
import com.vayunmathur.launcher.ui.components.DragPayload
import com.vayunmathur.launcher.ui.components.DropTarget
import com.vayunmathur.launcher.ui.components.LauncherDragController
import com.vayunmathur.launcher.ui.planDrop
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Regression tests for bugs fixed in the launcher audit across persistence,
 * drag-and-drop, ViewModel lifecycle/state, icon caches, TV art/prefs, and Wear.
 */
@RunWith(RobolectricTestRunner::class)
class LauncherBugFixesTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @AfterTest
    fun resetDots() {
        NotificationDotState.packages.value = emptySet()
    }

    private fun entity(
        pkg: String,
        cellX: Int = 0,
        cellY: Int = 0,
        screen: Int = 0,
        container: ContainerRef = ContainerRef.Desktop,
        rank: Int = 0,
        type: LauncherItemType = LauncherItemType.APPLICATION,
        className: String? = "$pkg.Main",
        widgetId: Int? = null,
        shortcutId: String? = null,
    ) = LauncherItemEntity(
        itemType = type,
        containerId = container.toRaw(),
        screen = screen,
        cellX = cellX,
        cellY = cellY,
        rank = rank,
        packageName = pkg,
        className = className,
        appWidgetId = widgetId,
        appWidgetProvider = widgetId?.let { "$pkg/.Widget" },
        shortcutId = shortcutId,
    )

    private fun clearVm(vm: LauncherViewModel) {
        runCatching {
            androidx.lifecycle.ViewModel::class.java
                .getDeclaredMethod("onCleared").apply { isAccessible = true }.invoke(vm)
        }
        vm.viewModelScope.cancel()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun await(description: String, cond: () -> Boolean) {
        repeat(300) {
            shadowOf(Looper.getMainLooper()).idle()
            if (cond()) return
            Thread.sleep(10)
        }
        fail("timed out waiting for: $description")
    }

    // ---- IconCache ----

    @Test fun iconCacheEvictsThemedEntriesOnPackageUpdate() {
        val cache = IconCache(iconSizePx = 32)
        val key = ComponentKey(ComponentName("com.example.themed", "com.example.themed.Main"), 0L)
        var loads = 0
        assertNotNull(cache.get(key, themed = true) { loads++; ColorDrawable(0xFF112233.toInt()) })
        assertEquals(1, loads)
        assertNotNull(cache.get(key, themed = true) { loads++; ColorDrawable(0xFF445566.toInt()) })
        assertEquals(1, loads)
        cache.evictPackage("com.example.themed", 0L)
        assertNotNull(cache.get(key, themed = true) { loads++; ColorDrawable(0xFF778899.toInt()) })
        assertEquals(2, loads)
    }

    @Test fun iconCacheSurvivesThrowingDrawableAndZeroSize() {
        val cache = IconCache(iconSizePx = 0)
        val key = ComponentKey(ComponentName("com.example.bad", "com.example.bad.Main"), 0L)
        val broken = object : Drawable() {
            override fun draw(canvas: Canvas) = error("broken drawable")
            override fun setAlpha(alpha: Int) {}
            override fun setColorFilter(colorFilter: ColorFilter?) {}
            @Deprecated("opacity")
            override fun getOpacity(): Int = PixelFormat.OPAQUE
        }
        assertNull(cache.get(key) { broken })
        assertNotNull(cache.get(key) { ColorDrawable(0xFF000000.toInt()) })
    }

    // ---- LauncherRepository ----

    @Test fun createFolderRejectsSelfMergeAndNestedFolder() = runTest {
        val holder = inMemoryLauncherRepository(app)
        try {
            val repo = holder.repository
            val a = repo.upsert(entity("com.example.a", cellX = 0))
            val b = repo.upsert(entity("com.example.b", cellX = 1))
            val c = repo.upsert(entity("com.example.c", cellX = 2))
            assertNull(repo.createFolder(a, a))
            assertEquals(ContainerRef.Desktop, repo.get(a)?.container)

            val folderId = repo.createFolder(a, b)!!
            // Target `a` is now inside `folderId`; creating a folder targeting it must be rejected.
            assertNull(repo.createFolder(a, c))
            assertEquals(ContainerRef.Folder(folderId), repo.get(a)?.container)
            assertEquals(ContainerRef.Desktop, repo.get(c)?.container)
        } finally {
            holder.close()
        }
    }

    @Test fun addToFolderValidatesTargetAndItemType() = runTest {
        val holder = inMemoryLauncherRepository(app)
        try {
            val repo = holder.repository
            val a = repo.upsert(entity("com.example.a", cellX = 0))
            val b = repo.upsert(entity("com.example.b", cellX = 1))
            val widget = repo.upsert(entity("com.example.w", cellX = 2, type = LauncherItemType.APPWIDGET, widgetId = 5))
            val folderId = repo.createFolder(a, b)!!

            // Widget cannot enter a folder, folder cannot enter itself, non-folder target is ignored.
            repo.addToFolder(folderId, widget)
            repo.addToFolder(folderId, folderId)
            repo.addToFolder(a, widget)
            assertEquals(ContainerRef.Desktop, repo.get(widget)?.container)
            assertEquals(ContainerRef.Desktop, repo.get(folderId)?.container)
            assertEquals(listOf(a, b), repo.getFolderChildren(folderId).map { it.id })
        } finally {
            holder.close()
        }
    }

    @Test fun reconcileDensifiesRanksInSurvivingFolders() = runTest {
        val holder = inMemoryLauncherRepository(app)
        try {
            val repo = holder.repository
            val a = repo.upsert(entity("com.example.a", cellX = 0))
            val b = repo.upsert(entity("com.example.b", cellX = 1))
            val c = repo.upsert(entity("com.example.c", cellX = 2))
            val folderId = repo.createFolder(a, b)!!
            repo.addToFolder(folderId, c)

            repo.reconcile(
                installed = setOf(PackageKey("com.example.a", 0), PackageKey("com.example.c", 0)),
                unavailable = emptySet(),
                boundWidgetIds = emptySet(),
            )
            val remaining = repo.getFolderChildren(folderId)
            assertEquals(listOf(a, c), remaining.map { it.id })
            assertEquals(listOf(0, 1), remaining.map { it.rank })
        } finally {
            holder.close()
        }
    }

    @Test fun addAtAndResizeToMissingAreAtomicAndSafe() = runTest {
        val holder = inMemoryLauncherRepository(app)
        try {
            val repo = holder.repository
            val existing = repo.upsert(entity("com.example.existing", cellX = 2, cellY = 2))
            val inserted = repo.addAt(
                entity("com.example.new"),
                screen = 0,
                rect = CellRect(2, 2),
                displaced = mapOf(existing to CellRect(3, 2)),
            )
            assertEquals(CellRect(2, 2), repo.get(inserted)?.rect)
            assertEquals(CellRect(3, 2), repo.get(existing)?.rect)

            // Resizing a nonexistent id must not move displaced neighbours.
            repo.resizeTo(99999L, CellRect(0, 0, 2, 2), displaced = mapOf(existing to CellRect(0, 0)))
            assertEquals(CellRect(3, 2), repo.get(existing)?.rect)
        } finally {
            holder.close()
        }
    }

    @Test fun moveToHotseatCollapsesSourceFolderAtomically() = runTest {
        val holder = inMemoryLauncherRepository(app)
        try {
            val repo = holder.repository
            val spec = GridSpec(4, 4, 4)
            val a = repo.upsert(entity("com.example.a", cellX = 1, cellY = 1))
            val b = repo.upsert(entity("com.example.b", cellX = 2, cellY = 1))
            val folderId = repo.createFolder(a, b)!!

            repo.moveToHotseat(b, slot = 0, spec = spec)
            assertNull(repo.get(folderId))
            assertEquals(ContainerRef.Hotseat, repo.get(b)?.container)
            assertEquals(ContainerRef.Desktop, repo.get(a)?.container)
            assertEquals(CellRect(1, 1), repo.get(a)?.rect)
        } finally {
            holder.close()
        }
    }

    // ---- GridPreview & HomeDropLogic ----

    @Test fun gridPreviewNeverReturnsOutOfBoundsTargetOnPushAside() {
        val spec = GridSpec(columns = 4, rows = 4, hotseatSlots = 4)
        val placed = mapOf(1L to CellRect(3, 0, 1, 1))
        val outOfBoundsWanted = CellRect(3, 0, 2, 1) // right = 5 > 4
        val plan = GridPreview.plan(spec, placed, draggedId = null, wanted = outOfBoundsWanted)
        assertNotNull(plan)
        assertTrue(plan.target.cellX >= 0 && plan.target.right <= spec.columns)
        assertTrue(plan.target.cellY >= 0 && plan.target.bottom <= spec.rows)
    }

    @Test fun planDropClampsMultiCellWidgetNearEdges() {
        val spec = GridSpec(columns = 4, rows = 4, hotseatSlots = 4)
        val metrics = CellMetrics(columns = 4, rows = 4, cellWidthPx = 100, cellHeightPx = 100)
        val pageBounds = Rect(0f, 0f, 400f, 400f)
        val widgetPayload = DragPayload(
            itemId = 10L,
            type = LauncherItemType.APPWIDGET,
            label = "Clock",
            rect = CellRect(0, 0, 3, 2),
            origin = ContainerRef.Desktop,
            originScreen = 0,
        )
        val plan = planDrop(
            payload = widgetPayload,
            at = Offset(390f, 390f),
            pageBounds = pageBounds,
            metrics = metrics,
            spec = spec,
            placed = mapOf(10L to CellRect(0, 0, 3, 2)),
            page = 0,
        )
        assertNotNull(plan)
        assertEquals(CellRect(1, 2, 3, 2), plan.target)
    }

    // ---- LauncherDragController ----

    @Test fun dragControllerRefreshesActiveTargetOnReregisterAndFallsThroughOnUnregister() {
        val c = LauncherDragController()
        val calls = mutableListOf<String>()
        var exited = false
        c.registerTarget(
            "page",
            DropTarget(
                bounds = Rect(0f, 0f, 200f, 200f),
                priority = 1,
                accepts = { true },
                onDrop = { _, _ -> calls += "page"; Rect(0f, 0f, 10f, 10f) },
                onEnter = {},
                onExit = {},
            ),
        )
        c.registerTarget(
            "folder",
            DropTarget(
                bounds = Rect(0f, 0f, 200f, 200f),
                priority = 10,
                accepts = { true },
                onDrop = { _, _ -> calls += "folder-old"; Rect(0f, 0f, 10f, 10f) },
                onEnter = {},
                onExit = { exited = true },
            ),
        )
        val p = DragPayload(1L, LauncherItemType.APPLICATION, "Mail", sourceBounds = Rect(0f, 0f, 10f, 10f))
        c.start(p, Offset(50f, 50f))
        // Re-register active target with updated closure; dropping without moving must use new closure.
        c.registerTarget(
            "folder",
            DropTarget(
                bounds = Rect(0f, 0f, 200f, 200f),
                priority = 10,
                accepts = { true },
                onDrop = { _, _ -> calls += "folder-new"; Rect(0f, 0f, 10f, 10f) },
                onEnter = {},
                onExit = { exited = true },
            ),
        )
        assertTrue(c.drop())
        assertEquals(listOf("folder-new"), calls)
        // Second drop while settling is ignored.
        assertFalse(c.drop())
        c.settled()

        // Unregistering the active target mid-drag calls onExit and falls through to underlying target.
        calls.clear()
        c.start(p, Offset(50f, 50f))
        c.unregisterTarget("folder")
        assertTrue(exited)
        assertEquals("page", c.activeTargetKey)
        assertTrue(c.drop())
        assertEquals(listOf("page"), calls)
    }

    // ---- LauncherViewModel lifecycle, dots, delegates, shortcuts, grid mutex ----

    @Test fun vmLifecycleCancelsNotificationDotJobAndIsolatesDelegates() {
        val holder = inMemoryLauncherRepository(app)
        swapLauncherRepositoryDb(LauncherRepository.get(app), holder.database)
        val vm1 = LauncherViewModel(app)
        val vm2 = LauncherViewModel(app)
        try {
            // Separate instances must not clobber each other's action delegates.
            vm1.setShowLabels(false)
            vm2.setShowLabels(true)
            assertFalse(vm1.settings.value.showLabels)
            assertTrue(vm2.settings.value.showLabels)

            // Repeated onStart/onStop must cancel the previous dot collector rather than leak.
            vm1.onStartImpl()
            val firstJob = vm1.notificationDotJob
            assertNotNull(firstJob)
            assertTrue(firstJob.isActive)
            vm1.onStartImpl()
            assertTrue(firstJob.isCancelled)
            val secondJob = vm1.notificationDotJob
            assertNotNull(secondJob)
            vm1.onStopImpl()
            assertTrue(secondJob.isCancelled)
            assertNull(vm1.notificationDotJob)

            // Toggling themed icons bumps iconRevision so Compose icon loaders refresh.
            val beforeRev = vm1.iconRevision
            vm1.setThemedIcons(true)
            assertNotEquals(beforeRev, vm1.iconRevision)
        } finally {
            clearVm(vm1)
            clearVm(vm2)
        }
    }

    @Test fun workspaceFromKeepsShortcutKeyWithoutClassAndDoesNotPolluteCanUninstall() {
        val holder = inMemoryLauncherRepository(app)
        swapLauncherRepositoryDb(LauncherRepository.get(app), holder.database)
        val vm = LauncherViewModel(app)
        try {
            // Install a user app entry in Robolectric's PackageManager + monitor.
            val pkg = "com.example.userapp"
            val pm = shadowOf(app.packageManager)
            pm.addPackage(
                PackageInfo().apply {
                    packageName = pkg
                    applicationInfo = ApplicationInfo().apply {
                        packageName = pkg
                        flags = 0
                    }
                },
            )
            @Suppress("UNCHECKED_CAST")
            val appsField = LauncherAppsMonitor::class.java.getDeclaredField("_apps").apply { isAccessible = true }
            (appsField.get(vm.appsMonitor) as MutableStateFlow<List<AppEntry>>).value = listOf(
                AppEntry(ComponentName(pkg, "$pkg.Main"), "UserApp", Process.myUserHandle(), 0L, isWorkProfile = false),
            )

            // Place WIDGET before APPLICATION for the same package: widget must not pollute app's canUninstall.
            val widgetRow = entity(pkg, cellX = 0, type = LauncherItemType.APPWIDGET, widgetId = 11).copy(id = 1L)
            val appRow = entity(pkg, cellX = 1, type = LauncherItemType.APPLICATION).copy(id = 2L)
            val shortcutRow = entity(
                pkg,
                cellX = 2,
                type = LauncherItemType.DEEP_SHORTCUT,
                className = null,
                shortcutId = "sc-1",
            ).copy(id = 3L)

            val (pages, _) = vm.workspaceFromImpl(listOf(widgetRow, appRow, shortcutRow))
            val byId = pages[0]!!.associateBy { it.id }
            assertFalse(byId[1L]!!.canUninstall)
            assertTrue(byId[2L]!!.canUninstall)
            assertFalse(byId[3L]!!.canUninstall)
            assertNotNull(byId[3L]!!.key)
            assertEquals(pkg, byId[3L]!!.key!!.componentName.packageName)
        } finally {
            clearVm(vm)
        }
    }

    @Test fun backToBackGridChangesDoNotClobberEachOther() {
        val holder = inMemoryLauncherRepository(app)
        swapLauncherRepositoryDb(LauncherRepository.get(app), holder.database)
        val vm = LauncherViewModel(app)
        try {
            vm.setColumns(4)
            vm.setRows(6)
            vm.setHotseatSlots(3)
            await("all three grid settings applied") {
                vm.home.value.grid == GridSpec(columns = 4, rows = 6, hotseatSlots = 3)
            }
            assertEquals(4, vm.drawer.value.columns)
        } finally {
            clearVm(vm)
        }
    }

    // ---- TvArtCache & TvPrefs ----

    @Test fun tvArtCacheInvalidatesIconEvenAfterBannerReloadsNewVersion() = runTest {
        val pkg = "com.example.tvapp"
        val pm = shadowOf(app.packageManager)
        val pkgInfo = PackageInfo().apply {
            packageName = pkg
            longVersionCode = 1L
            lastUpdateTime = 1000L
            applicationInfo = ApplicationInfo().apply { packageName = pkg }
        }
        pm.addPackage(pkgInfo)
        val iconV1 = ColorDrawable(0xFF111111.toInt())
        val iconV2 = ColorDrawable(0xFF222222.toInt())
        pm.setApplicationIcon(pkg, iconV1)

        val cache = TvArtCache(app)
        assertEquals(iconV1, cache.banner(pkg))
        assertEquals(iconV1, cache.icon(pkg))

        // Simulate app update with new version & icon; reload banner first, then icon.
        pkgInfo.longVersionCode = 2L
        pkgInfo.lastUpdateTime = 2000L
        pm.addPackage(pkgInfo)
        pm.setApplicationIcon(pkg, iconV2)

        assertEquals(iconV2, cache.banner(pkg))
        // Previously, updating the shared `versions` map in banner() caused icon() to serve iconV1.
        assertEquals(iconV2, cache.icon(pkg))
    }

    @Test fun tvPrefsRecoversFromCorruptedDataStore() = runTest {
        val file = java.io.File(app.filesDir, "datastore/tvlauncher_config.preferences_pb")
        file.parentFile?.mkdirs()
        file.writeBytes(byteArrayOf(0x7F, 0x7F, 0x7F, 0x7F))
        val settings = TvPrefs(app).settings.first()
        assertEquals(TvSettings(), settings)
    }

    // ---- WearWatchFace ----

    @Test fun selectWearWatchFaceMatchesShortFlattenedComponent() {
        val faces = listOf(
            WearWatchFace("com.example.wf", "com.example.wf.AnalogFace", "Analog", 123),
        )
        assertEquals(faces.first(), selectWearWatchFace(faces, "com.example.wf/.AnalogFace"))
    }
}
