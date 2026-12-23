package com.vayunmathur.photos.data

import android.app.Application
import android.os.Looper
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.photos.platform.FaceRecognizer
import com.vayunmathur.photos.platform.GalleryViewModel
import com.vayunmathur.photos.platform.workInfosOverride
import java.io.File
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.setMain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

/**
 * Room + ViewModel tests for issue #950 face-group merge, lossless ungroup,
 * persisted custom reorder, and PhotoDatabase v23 -> v24 migration.
 */
@RunWith(RobolectricTestRunner::class)
class FaceMergeReorderDbTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private lateinit var installed: TestPhotosRepository.Installed

    @BeforeTest
    fun setup() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        workInfosOverride = { _, _ -> flowOf(emptyList()) }
        installed = TestPhotosRepository.install(app)
    }

    private fun photo(name: String, date: Long) = Photo(
        name = name,
        uri = "content://media/$name",
        date = date,
        width = 400,
        height = 300,
        dateModified = date,
        exifSet = true,
        lat = null,
        long = null,
        videoData = null,
        panoData = null,
    )

    private fun face(photoId: Long, clusterId: Long) = PhotoFace(
        photoId = photoId,
        clusterId = clusterId,
        embedding = FaceRecognizer.floatsToBytes(floatArrayOf(1f, 0f, 0f, 0f)),
        clusterable = true,
        left = 0.1f,
        top = 0.1f,
        right = 0.6f,
        bottom = 0.6f,
        srcWidth = 400,
        srcHeight = 300,
    )

    private fun centroid() = FaceRecognizer.floatsToBytes(floatArrayOf(1f, 0f, 0f, 0f))

    @Test
    fun migration23To24DropsHiddenAddsGroupAndOrderColumnsAndPassesRoomValidation() = runBlocking<Unit> {
        val dbFile = File(app.cacheDir, "photos-v23-to-v24-test.db")
        dbFile.delete()
        File(dbFile.path + "-wal").delete()
        File(dbFile.path + "-shm").delete()

        // Seed a real v23 schema matching schemas/PhotoDatabase/23.json, including a hidden person row.
        BundledSQLiteDriver().open(dbFile.absolutePath).use { conn ->
            conn.execSQL(
                "CREATE TABLE IF NOT EXISTS `Photo` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`name` TEXT NOT NULL, `uri` TEXT NOT NULL, `date` INTEGER NOT NULL, " +
                    "`width` INTEGER NOT NULL, `height` INTEGER NOT NULL, `dateModified` INTEGER NOT NULL, " +
                    "`exifSet` INTEGER NOT NULL, `lat` REAL, `long` REAL, `isTrashed` INTEGER NOT NULL, " +
                    "`faceScanned` INTEGER NOT NULL, `ocrText` TEXT, `ocrScanned` INTEGER NOT NULL, " +
                    "`clipEmbedding` BLOB, `clipScanned` INTEGER NOT NULL, `mimeType` TEXT, `ocrBoxes` TEXT, " +
                    "`album` TEXT, `isFavorite` INTEGER NOT NULL, `duration` INTEGER, `fullWidth` INTEGER, " +
                    "`fullHeight` INTEGER, `croppedWidth` INTEGER, `croppedHeight` INTEGER, " +
                    "`croppedLeft` INTEGER, `croppedTop` INTEGER, `projectionType` TEXT)",
            )
            conn.execSQL("CREATE INDEX IF NOT EXISTS `index_Photo_date` ON `Photo` (`date`)")
            conn.execSQL("CREATE INDEX IF NOT EXISTS `index_Photo_isTrashed_duration` ON `Photo` (`isTrashed`, `duration`)")
            conn.execSQL("CREATE INDEX IF NOT EXISTS `index_Photo_uri` ON `Photo` (`uri`)")
            conn.execSQL("CREATE INDEX IF NOT EXISTS `index_Photo_isFavorite_isTrashed_date` ON `Photo` (`isFavorite`, `isTrashed`, `date`)")
            conn.execSQL(
                "CREATE TABLE IF NOT EXISTS `Person` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`centroid` BLOB NOT NULL, `faceCount` INTEGER NOT NULL, `name` TEXT, `hidden` INTEGER NOT NULL)",
            )
            conn.execSQL(
                "CREATE TABLE IF NOT EXISTS `PhotoFace` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`photoId` INTEGER NOT NULL, `clusterId` INTEGER, `embedding` BLOB NOT NULL, " +
                    "`clusterable` INTEGER NOT NULL, `left` REAL NOT NULL, `top` REAL NOT NULL, " +
                    "`right` REAL NOT NULL, `bottom` REAL NOT NULL, `srcWidth` INTEGER NOT NULL, `srcHeight` INTEGER NOT NULL)",
            )
            conn.execSQL("CREATE INDEX IF NOT EXISTS `index_PhotoFace_photoId` ON `PhotoFace` (`photoId`)")
            conn.execSQL("CREATE INDEX IF NOT EXISTS `index_PhotoFace_clusterId` ON `PhotoFace` (`clusterId`)")
            conn.execSQL(
                "CREATE VIRTUAL TABLE IF NOT EXISTS `PhotoFts` USING FTS4(" +
                    "`ocrText` TEXT, `name` TEXT NOT NULL, tokenize=unicode61 `remove_diacritics=1`, content=`Photo`)",
            )
            conn.execSQL("INSERT INTO `Person` (`id`, `centroid`, `faceCount`, `name`, `hidden`) VALUES (7, X'0102', 4, 'Ada', 1)")
            conn.execSQL("PRAGMA user_version = 23")
        }

        val migrated = androidx.room3.Room.databaseBuilder(app, PhotoDatabase::class.java, dbFile.absolutePath)
            .setDriver(BundledSQLiteDriver())
            .addMigrations(*PhotoDatabase.migrations.toTypedArray())
            .build()
        try {
            val persons = migrated.faceDao().getPersons()
            assertEquals(1, persons.size)
            val ada = persons.single()
            assertEquals(7L, ada.id)
            assertEquals("Ada", ada.name)
            assertEquals(4, ada.faceCount)
            assertNull(ada.groupId)
            assertNull(ada.groupName)
            assertNull(ada.sortOrder)
        } finally {
            migrated.close()
            dbFile.delete()
        }
    }

    @Test
    fun mergeCombinationsNamePreservationAndLosslessUngroup() = runBlocking<Unit> {
        installed.photos.upsertAll(
            listOf(
                photo("p1", 100L),
                photo("p2", 200L),
                photo("p3", 300L),
                photo("p4", 400L),
            ),
        )
        val (p1, p2, p3, p4) = installed.photos.getAll().sortedBy { it.date }
        val dao = installed.database.faceDao()

        val c1 = dao.insertPerson(Person(centroid = centroid(), faceCount = 3, name = null))
        val c2 = dao.insertPerson(Person(centroid = centroid(), faceCount = 3, name = "Ada"))
        val c3 = dao.insertPerson(Person(centroid = centroid(), faceCount = 3, name = "Grace"))
        val c4 = dao.insertPerson(Person(centroid = centroid(), faceCount = 3, name = null))

        // p1 appears in both c1 and c2 to verify photo deduplication across merged clusters.
        dao.insertPhotoFaces(
            listOf(
                face(p1.id, c1), face(p1.id, c1), face(p2.id, c1),
                face(p1.id, c2), face(p2.id, c2), face(p3.id, c2),
                face(p3.id, c3), face(p3.id, c3), face(p4.id, c3),
                face(p4.id, c4), face(p4.id, c4), face(p2.id, c4),
            ),
        )

        val vm = GalleryViewModel(app).also { it.runSyncHook = {} }
        val scope = CoroutineScope(Dispatchers.Default)
        val jobs = listOf(
            scope.launch { vm.people.collect {} },
            scope.launch { vm.photos.collect {} },
            scope.launch { vm.faceBoxesByPhoto.collect {} },
        )

        assertTrue(awaitPhotosCondition { Shadows.shadowOf(Looper.getMainLooper()).idle(); vm.people.value.size == 4 })
        assertTrue(vm.people.value.all { !it.isMergedGroup })

        // 1. Single (unnamed c1) onto single (named c2 "Ada"): preserves "Ada", deduplicates p1/p2/p3.
        vm.mergePersons(sourceId = c1, targetId = c2)
        assertTrue(awaitPhotosCondition { Shadows.shadowOf(Looper.getMainLooper()).idle(); vm.people.value.size == 3 })
        val merged12 = vm.people.value.single { it.isMergedGroup }
        assertEquals(c2, merged12.id)
        assertEquals("Ada", merged12.name)
        assertEquals(listOf(c1, c2).sorted(), merged12.memberIds)
        assertEquals(listOf(p3.id, p2.id, p1.id), merged12.photos.map { it.id })
        assertEquals(setOf(p1.id, p2.id, p3.id), vm.photosForCluster(merged12.id).map { it.id }.toSet())

        // Face boxes in photo viewer carry merged group id and name.
        assertTrue(
            awaitPhotosCondition {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                vm.faceBoxesByPhoto.value[p1.id]?.faces?.all { it.clusterId == c2 && it.name == "Ada" } == true
            },
        )

        // 2. Single (named c3 "Grace") onto existing group (c2 "Ada"): target name "Ada" wins.
        vm.mergePersons(sourceId = c3, targetId = merged12.id)
        assertTrue(awaitPhotosCondition { Shadows.shadowOf(Looper.getMainLooper()).idle(); vm.people.value.size == 2 })
        val merged123 = vm.people.value.single { it.isMergedGroup }
        assertEquals("Ada", merged123.name)
        assertEquals(listOf(c1, c2, c3).sorted(), merged123.memberIds)
        assertEquals(setOf(p1.id, p2.id, p3.id, p4.id), merged123.photos.map { it.id }.toSet())

        // 3. Naming a merged group sets groupName without overwriting constituent names.
        vm.setPersonName(merged123.id, "Team")
        assertTrue(awaitPhotosCondition { Shadows.shadowOf(Looper.getMainLooper()).idle(); vm.people.value.single { it.isMergedGroup }.name == "Team" })

        // 4. Group (merged123 "Team") onto single (unnamed c4): preserves "Team".
        vm.mergePersons(sourceId = merged123.id, targetId = c4)
        assertTrue(awaitPhotosCondition { Shadows.shadowOf(Looper.getMainLooper()).idle(); vm.people.value.size == 1 })
        val allMerged = vm.people.value.single()
        assertTrue(allMerged.isMergedGroup)
        assertEquals(c4, allMerged.id)
        assertEquals("Team", allMerged.name)
        assertEquals(listOf(c1, c2, c3, c4).sorted(), allMerged.memberIds)

        // 5. Lossless ungroup restores all 4 original clusters with their original names and faces intact!
        val faceCountBefore = dao.faceGeometryFlow().first().size
        vm.ungroupPerson(allMerged.id)
        assertTrue(awaitPhotosCondition { Shadows.shadowOf(Looper.getMainLooper()).idle(); vm.people.value.size == 4 })
        assertTrue(vm.people.value.all { !it.isMergedGroup })
        assertEquals(mapOf(c1 to null, c2 to "Ada", c3 to "Grace", c4 to null), vm.people.value.associate { it.id to it.name })
        assertEquals(faceCountBefore, dao.faceGeometryFlow().first().size)

        // 6. Group + Group merge: merge {c1, c2} with {c3, c4}.
        installed.faces.mergePersons(c1, c2)
        installed.faces.mergePersons(c4, c3)
        assertTrue(awaitPhotosCondition { Shadows.shadowOf(Looper.getMainLooper()).idle(); vm.people.value.size == 2 })
        installed.faces.mergePersons(c2, c3)
        assertTrue(awaitPhotosCondition { Shadows.shadowOf(Looper.getMainLooper()).idle(); vm.people.value.size == 1 })
        val gPlusG = vm.people.value.single()
        assertEquals("Grace", gPlusG.name) // target group {c3, c4} wins
        assertEquals(listOf(c1, c2, c3, c4).sorted(), gPlusG.memberIds)

        jobs.forEach { it.cancel() }
    }

    @Test
    fun persistedReorderSurvivesFreshViewModelAndAppendsNewClustersAfterOrderedOnes() = runBlocking<Unit> {
        installed.photos.upsertAll(listOf(photo("p1", 100L), photo("p2", 200L), photo("p3", 300L)))
        val (p1, p2, p3) = installed.photos.getAll().sortedBy { it.date }
        val dao = installed.database.faceDao()

        val small = dao.insertPerson(Person(centroid = centroid(), faceCount = 3, name = "Small"))
        val medium = dao.insertPerson(Person(centroid = centroid(), faceCount = 3, name = "Medium"))
        val large = dao.insertPerson(Person(centroid = centroid(), faceCount = 3, name = "Large"))

        dao.insertPhotoFaces(
            listOf(
                face(p1.id, small),
                face(p1.id, medium), face(p2.id, medium),
                face(p1.id, large), face(p2.id, large), face(p3.id, large),
            ),
        )

        val vm1 = GalleryViewModel(app).also { it.runSyncHook = {} }
        val scope = CoroutineScope(Dispatchers.Default)
        val job1 = scope.launch { vm1.people.collect {} }

        // Default order is photo count descending: Large (3), Medium (2), Small (1).
        assertTrue(
            awaitPhotosCondition {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                vm1.people.value.map { it.name } == listOf("Large", "Medium", "Small")
            },
        )

        // Persist custom order: Small, Large, Medium.
        vm1.reorderPeople(listOf(small, large, medium))
        assertTrue(
            awaitPhotosCondition {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                vm1.people.value.map { it.name } == listOf("Small", "Large", "Medium")
            },
        )
        job1.cancel()

        // Newly auto-discovered cluster (sortOrder = null) with 3 photos appends AFTER ordered clusters.
        val newcomer = dao.insertPerson(Person(centroid = centroid(), faceCount = 3, name = "Newcomer"))
        dao.insertPhotoFaces(listOf(face(p1.id, newcomer), face(p2.id, newcomer), face(p3.id, newcomer)))

        // Fresh ViewModel (simulating app restart) preserves custom order and appends newcomer at end.
        val vm2 = GalleryViewModel(app).also { it.runSyncHook = {} }
        val job2 = scope.launch { vm2.people.collect {} }
        assertTrue(
            awaitPhotosCondition {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                vm2.people.value.map { it.name } == listOf("Small", "Large", "Medium", "Newcomer")
            },
        )
        job2.cancel()
    }

    @Test
    fun deletingPhotosOfOneGroupMemberDissolvesSingletonGroup() = runBlocking<Unit> {
        installed.photos.upsertAll(listOf(photo("onlyA", 100L), photo("onlyB", 200L)))
        val (onlyA, onlyB) = installed.photos.getAll().sortedBy { it.date }
        val dao = installed.database.faceDao()

        val a = dao.insertPerson(Person(centroid = centroid(), faceCount = 1, name = null))
        val b = dao.insertPerson(Person(centroid = centroid(), faceCount = 1, name = "Ada"))
        dao.insertPhotoFaces(listOf(face(onlyA.id, a), face(onlyB.id, b)))

        installed.faces.mergePersons(a, b)
        assertEquals(2, installed.faces.getPersons().count { it.groupId == b })

        // Deleting onlyB removes cluster b; singleton survivor a dissolves out of the group and keeps "Ada".
        installed.photos.deleteByIds(listOf(onlyB.id))
        val remaining = installed.faces.getPersons().single()
        assertEquals(a, remaining.id)
        assertNull(remaining.groupId)
        assertNull(remaining.groupName)
        assertEquals("Ada", remaining.name)
    }
}
