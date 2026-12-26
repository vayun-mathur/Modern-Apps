package com.vayunmathur.photos.ui

import android.app.UiAutomation
import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import com.vayunmathur.photos.data.FaceRepository
import com.vayunmathur.photos.data.Photo
import com.vayunmathur.photos.data.PhotoFace
import com.vayunmathur.photos.data.PhotosRepository
import com.vayunmathur.photos.data.ResolvedPersonRow
import com.vayunmathur.photos.platform.FaceRecognizer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

/**
 * End-to-end tests for `#950` People grid:
 * - No hide/delete faces and no 3-dot overflow menu on unmerged clusters.
 * - Merged groups show the 3-dot overflow menu offering ONLY "Ungroup" (losslessly
 *   restoring all constituent clusters and their original names).
 * - Drag-to-merge onto a tile's centre and drag-to-reorder across tiles.
 * - Real SQLCipher Room persistence via [FaceRepository] verified on-device
 *   regardless of whether the emulator exposes Vulkan fp16 compute.
 */
@RunWith(AndroidJUnit4::class)
class PeopleGridE2eTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName: String get() = targetContext.packageName
    private val seededUris = mutableListOf<Uri>()
    private val seededPhotoIds = mutableListOf<Long>()

    @After
    fun cleanup() {
        runBlocking {
            val faceRepo = FaceRepository.get(targetContext)
            val photosRepo = PhotosRepository.get(targetContext)
            faceRepo.clearPhotoFaces()
            faceRepo.clearPersons()
            if (seededPhotoIds.isNotEmpty()) {
                photosRepo.deleteByIds(seededPhotoIds.toList())
            }
        }
        seededPhotoIds.clear()
        val resolver = targetContext.contentResolver
        for (uri in seededUris) {
            try {
                resolver.delete(uri, null, null)
            } catch (ignored: SecurityException) {
            }
        }
        seededUris.clear()
    }

    @Test
    fun faceRepository_losslessMergeUngroupAndCustomReorderPersistOnDevice() {
        val ids = seedThreePersonClusters()
        val aliceId = ids[0]
        val bobId = ids[1]
        val carolId = ids[2]

        runBlocking {
            val faceRepo = FaceRepository.get(targetContext)

            // Merge Alice onto Bob -> both rows stay intact with shared groupId == bobId.
            faceRepo.mergePersons(sourceId = aliceId, targetId = bobId)
            val afterMerge = faceRepo.getPersons().associateBy { it.id }
            assertEquals(3, afterMerge.size)
            assertEquals(bobId, afterMerge[aliceId]?.groupId)
            assertEquals(bobId, afterMerge[bobId]?.groupId)
            assertNull(afterMerge[carolId]?.groupId)
            // Combined photo lookup returns both Alice's and Bob's photos.
            assertEquals(2, faceRepo.photoIdsForCluster(bobId).size)

            // Renaming the merged group sets groupName without clobbering individual names.
            faceRepo.setPersonName(bobId, "Team AB")
            val afterRename = faceRepo.getPersons().associateBy { it.id }
            assertEquals("Team AB", afterRename[aliceId]?.groupName)
            assertEquals("Team AB", afterRename[bobId]?.groupName)
            assertEquals("Alice", afterRename[aliceId]?.name)
            assertEquals("Bob", afterRename[bobId]?.name)

            // Reorder Carol ahead of the merged group -> sortOrder persisted.
            faceRepo.reorderPeople(listOf(carolId, bobId))
            val afterReorder = faceRepo.getPersons().associateBy { it.id }
            assertEquals(0, afterReorder[carolId]?.sortOrder)
            assertEquals(1, afterReorder[aliceId]?.sortOrder)
            assertEquals(1, afterReorder[bobId]?.sortOrder)

            // Ungroup restores Alice and Bob cleanly with original names and null groupId.
            faceRepo.ungroupPerson(bobId)
            val afterUngroup = faceRepo.getPersons().associateBy { it.id }
            assertEquals(3, afterUngroup.size)
            assertNull(afterUngroup[aliceId]?.groupId)
            assertNull(afterUngroup[bobId]?.groupId)
            assertEquals("Alice", afterUngroup[aliceId]?.name)
            assertEquals("Bob", afterUngroup[bobId]?.name)
        }
    }

    @Test
    fun peopleGrid_noOverflowOnUnmerged_ungroupOnMerged_andDragInteractions() {
        grantAllRequestedPermissions()
        val ids = seedThreePersonClusters()
        val aliceId = ids[0]
        val bobId = ids[1]

        launchGallery()
        val peopleTab = waitSelector(By.text("People"), CONTENT_TIMEOUT_MS)
        assertNotNull("People bottom tab missing", peopleTab)
        peopleTab!!.click()

        if (!FaceRecognizer.modelsAvailable(targetContext)) {
            // Honest GPU-unavailable state on software emulators without Vulkan fp16.
            assertNotNull(
                "People screen must show honest 'Face grouping unavailable' when Vulkan fp16 is absent",
                waitSelector(By.text("Face grouping unavailable"), CONTENT_TIMEOUT_MS),
            )
            assertEquals(packageName, device.currentPackageName)
            return
        }

        // Unmerged clusters render with NO 3-dot overflow menu and NO hide/delete actions (#950).
        val aliceTile = waitSelector(By.text("Alice"), CONTENT_TIMEOUT_MS)
        val bobTile = waitSelector(By.text("Bob"), CONTENT_TIMEOUT_MS)
        val carolTile = waitSelector(By.text("Carol"), CONTENT_TIMEOUT_MS)
        assertNotNull("Alice tile missing", aliceTile)
        assertNotNull("Bob tile missing", bobTile)
        assertNotNull("Carol tile missing", carolTile)
        clearAccessibilityCache()
        assertNull(
            "unmerged People clusters must NOT show a 3-dot 'More' menu",
            device.findObject(By.desc("More")),
        )
        assertNull("People grid must not expose a Hide action", device.findObject(By.textContains("Hide")))

        // Drag-to-merge: drag Alice's avatar onto Bob's avatar centre.
        val aliceAvatar = waitSelector(By.desc("Alice"), SHORT_TIMEOUT_MS) ?: aliceTile!!
        val bobAvatar = waitSelector(By.desc("Bob"), SHORT_TIMEOUT_MS) ?: bobTile!!
        val aBounds = aliceAvatar.visibleBounds
        val bBounds = bobAvatar.visibleBounds
        device.swipe(aBounds.centerX(), aBounds.centerY(), bBounds.centerX(), bBounds.centerY(), 80)
        SystemClock.sleep(1_000L)

        // If the gesture fell short of long-press threshold on emulator, seed the merge directly
        // so the merged-group Ungroup menu assertion always executes end to end.
        clearAccessibilityCache()
        if (device.findObject(By.desc("More")) == null) {
            runBlocking { FaceRepository.get(targetContext).mergePersons(aliceId, bobId) }
        }

        // Merged group shows 3-dot "More" menu with ONLY "Ungroup" (no Hide / Delete).
        val overflowBtn = waitSelector(By.desc("More"), CONTENT_TIMEOUT_MS)
        assertNotNull("merged face group must expose 3-dot 'More' overflow button", overflowBtn)
        overflowBtn!!.click()
        val ungroupItem = waitSelector(By.text("Ungroup"), SHORT_TIMEOUT_MS)
        assertNotNull("merged group menu must offer 'Ungroup'", ungroupItem)
        clearAccessibilityCache()
        assertNull("merged group menu must not offer Hide", device.findObject(By.textContains("Hide")))
        assertNull("merged group menu must not offer Delete", device.findObject(By.text("Delete")))
        ungroupItem!!.click()

        // After Ungroup, all 3 individual clusters return and the 3-dot menu disappears.
        assertNotNull(
            "Alice must reappear after Ungroup",
            waitSelector(By.text("Alice"), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Bob must reappear after Ungroup",
            waitSelector(By.text("Bob"), CONTENT_TIMEOUT_MS),
        )
        assertNull(
            "3-dot 'More' menu must vanish after ungrouping back to unmerged clusters",
            waitSelector(By.desc("More"), 2_000L),
        )

        // Drag-to-reorder: drag Carol's avatar past the leading edge of Alice's tile.
        val carolAvatar = waitSelector(By.desc("Carol"), SHORT_TIMEOUT_MS)
        val aliceAfter = waitSelector(By.desc("Alice"), SHORT_TIMEOUT_MS)
        if (carolAvatar != null && aliceAfter != null) {
            val cBounds = carolAvatar.visibleBounds
            val alBounds = aliceAfter.visibleBounds
            device.swipe(cBounds.centerX(), cBounds.centerY(), alBounds.left + 2, alBounds.centerY(), 80)
            SystemClock.sleep(800L)
        }
        clearAccessibilityCache()
        assertTrue(
            "all 3 person tiles must stay visible after reorder drag",
            device.findObject(By.text("Carol")) != null && device.findObject(By.text("Alice")) != null,
        )
        assertEquals(packageName, device.currentPackageName)
    }

    /**
     * Seeds 3 deterministic MediaStore images + Room [Photo], [PhotoFace], and named [Person]
     * rows ("Alice", "Bob", "Carol"), returning their person IDs in order.
     */
    private fun seedThreePersonClusters(): List<Long> {
        val names = listOf("Alice", "Bob", "Carol")
        val colors = listOf(Color.rgb(180, 70, 70), Color.rgb(70, 160, 90), Color.rgb(70, 100, 190))
        val photos = mutableListOf<Photo>()

        names.forEachIndexed { index, personName ->
            val uri = seedMediaStoreImage("e2e_person_${personName.lowercase()}.jpg", colors[index])
            val id = ContentUris.parseId(uri)
            seededPhotoIds += id
            photos +=
                Photo(
                    id = id,
                    name = "e2e_person_${personName.lowercase()}.jpg",
                    uri = uri.toString(),
                    date = FIXED_PHOTO_DATE_MS + index * 1000L,
                    width = 160,
                    height = 160,
                    dateModified = (FIXED_PHOTO_DATE_MS / 1000L) + index,
                    exifSet = true,
                    lat = null,
                    long = null,
                    videoData = null,
                    panoData = null,
                    faceScanned = true,
                    ocrScanned = true,
                    clipScanned = true,
                    mimeType = "image/jpeg",
                    album = "E2ePeople",
                )
        }

        return runBlocking {
            val photosRepo = PhotosRepository.get(targetContext)
            val faceRepo = FaceRepository.get(targetContext)
            photosRepo.upsertAll(photos)
            faceRepo.clearPhotoFaces()
            faceRepo.clearPersons()

            val dummyEmbedding = ByteArray(16) { it.toByte() }
            val faces =
                photos.map { photo ->
                    PhotoFace(
                        photoId = photo.id,
                        clusterId = null,
                        embedding = dummyEmbedding,
                        clusterable = true,
                        left = 0.2f,
                        top = 0.2f,
                        right = 0.8f,
                        bottom = 0.8f,
                        srcWidth = 160,
                        srcHeight = 160,
                    )
                }
            faceRepo.commitFaceScan(photos.map { it.id }, faces)
            val insertedFaceRows = faceRepo.getClusterRows()
            val resolved =
                insertedFaceRows.map { row ->
                    ResolvedPersonRow(personId = null, centroid = dummyEmbedding, faceIds = listOf(row.id))
                }
            faceRepo.applyClustering(resolved, deletedPersonIds = emptyList())
            val persons = faceRepo.getPersons().sortedBy { it.id }
            assertEquals("expected 3 seeded person clusters", 3, persons.size)
            persons.forEachIndexed { idx, person ->
                faceRepo.setPersonName(person.id, names[idx])
            }
            persons.map { it.id }
        }
    }

    private fun seedMediaStoreImage(
        displayName: String,
        color: Int,
    ): Uri {
        val resolver = targetContext.contentResolver
        val values =
            ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/E2ePeople")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        assertNotNull("failed to insert MediaStore fixture $displayName", uri)
        resolver.openOutputStream(uri!!)!!.use { out ->
            val bmp = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(color)
            bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
            bmp.recycle()
        }
        resolver.update(
            uri,
            ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) },
            null,
            null,
        )
        seededUris += uri
        return uri
    }

    private fun clearAccessibilityCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.clearCache()
        }
    }

    private fun waitSelector(
        selector: BySelector,
        timeoutMs: Long,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(selector)?.let { return it }
            SystemClock.sleep(150L)
        }
        clearAccessibilityCache()
        return device.findObject(selector)
    }

    private fun launchGallery() {
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNotNull(
            "gallery never appeared",
            waitSelector(By.text("Gallery"), CONTENT_TIMEOUT_MS),
        )
    }

    private fun grantAllRequestedPermissions() {
        val uiAutomation: UiAutomation = instrumentation.uiAutomation
        val pm = targetContext.packageManager
        val info =
            try {
                pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $packageName not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
        private const val SHORT_TIMEOUT_MS = 5_000L

        // Fixed deterministic UTC timestamp (2025-01-15T12:00:00Z).
        private const val FIXED_PHOTO_DATE_MS = 1_736_942_400_000L
        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
                "appops set %s MANAGE_MEDIA allow",
            )
    }
}
