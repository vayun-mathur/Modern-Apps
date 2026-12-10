package com.vayunmathur.photos.util

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.photos.data.BitmapReference
import com.vayunmathur.photos.data.EditDocument
import com.vayunmathur.photos.data.GroupInfo
import com.vayunmathur.photos.data.Photo
import com.vayunmathur.photos.data.PixelLayer
import com.vayunmathur.photos.data.TestPhotosRepository
import com.vayunmathur.photos.data.VideoEditState
import com.vayunmathur.photos.domain.AvifGainMapParser
import com.vayunmathur.photos.domain.AvifMotionPhoto
import com.vayunmathur.photos.domain.ClusterInput
import com.vayunmathur.photos.domain.ImageDimensionParser
import com.vayunmathur.photos.domain.ImageDimensions
import com.vayunmathur.photos.domain.PanoXmpParser
import com.vayunmathur.photos.domain.clusterFaces
import com.vayunmathur.photos.platform.AlbumMediaStore
import com.vayunmathur.photos.platform.ForegroundMediaObserver
import com.vayunmathur.photos.platform.LayerCompositor
import com.vayunmathur.photos.platform.MediaStoreRegistrar
import com.vayunmathur.photos.platform.SecureFolderManager
import com.vayunmathur.photos.platform.SharePhotoCopy
import com.vayunmathur.photos.platform.VideoEditViewModel
import com.vayunmathur.photos.platform.WallpaperUtil
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Deterministic regression tests for bugs fixed in the :photos audit. */
@RunWith(RobolectricTestRunner::class)
class PhotosBugAuditRegressionTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private fun box(type: String, payload: ByteArray): ByteArray {
        val size = payload.size + 8
        return byteArrayOf(
            (size shr 24).toByte(), (size shr 16).toByte(),
            (size shr 8).toByte(), size.toByte(),
        ) + type.toByteArray(Charsets.ISO_8859_1) + payload
    }

    private fun u16(v: Int) = byteArrayOf((v shr 8).toByte(), v.toByte())
    private fun u32(v: Int) = byteArrayOf(
        (v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte(),
    )
    private fun u64(v: Long) = byteArrayOf(
        (v shr 56).toByte(), (v shr 48).toByte(), (v shr 40).toByte(), (v shr 32).toByte(),
        (v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte(),
    )

    @Test
    fun secureFolderRejectsHugeOrTooSmallChunkLengthWithoutOom() {
        val manager = SecureFolderManager(app)
        val corruptHuge = File(app.cacheDir, "corrupt_huge.enc")
        // SEC2 magic + 12-byte IV + encLen = 0x7FFFFFFF (would OOM without cap)
        corruptHuge.writeBytes(
            byteArrayOf(0x53, 0x45, 0x43, 0x32) +
                ByteArray(12) { 1 } +
                byteArrayOf(0x7F, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte()),
        )
        assertNull(manager.decryptThumbnail(corruptHuge.absolutePath, "pw"))
        assertNull(manager.decryptToCacheFile(corruptHuge.absolutePath, "pw", app.cacheDir))

        val corruptSmall = File(app.cacheDir, "corrupt_small.enc")
        // encLen = 4 (< 16-byte GCM tag)
        corruptSmall.writeBytes(
            byteArrayOf(0x53, 0x45, 0x43, 0x32) +
                ByteArray(12) { 2 } +
                byteArrayOf(0, 0, 0, 4, 1, 2, 3, 4),
        )
        assertNull(manager.decryptThumbnail(corruptSmall.absolutePath, "pw"))
        corruptHuge.delete()
        corruptSmall.delete()
    }

    @Test
    fun albumSanitizeRejectsDotDotAndNullBytes() {
        assertEquals("", AlbumMediaStore.sanitizeAlbumName("."))
        assertEquals("", AlbumMediaStore.sanitizeAlbumName(".."))
        assertEquals("", AlbumMediaStore.sanitizeAlbumName("  ..  "))
        assertEquals("Trips", AlbumMediaStore.sanitizeAlbumName("Tri\u0000ps"))
        assertEquals("a_b", AlbumMediaStore.sanitizeAlbumName("a/b"))
    }

    @Test
    fun panoXmpRejectsZeroAndNegativeDimensions() {
        val zeroWidth = """<x:xmpmeta GPano:UsePanoramaViewer="True" GPano:ProjectionType="equirectangular"
            GPano:FullPanoWidthPixels="0" GPano:FullPanoHeightPixels="2000"
            GPano:CroppedAreaImageWidthPixels="1000" GPano:CroppedAreaImageHeightPixels="1000"/>"""
        assertNull(PanoXmpParser.parse(zeroWidth))

        val negativeCrop = """<x:xmpmeta GPano:UsePanoramaViewer="True" GPano:ProjectionType="cylindrical"
            GPano:FullPanoWidthPixels="4000" GPano:FullPanoHeightPixels="2000"
            GPano:CroppedAreaImageWidthPixels="-10" GPano:CroppedAreaImageHeightPixels="1000"/>"""
        assertNull(PanoXmpParser.parse(negativeCrop))
    }

    @Test
    fun avifMotionPhotoParses64BitIlocOffsetsAndSurvivesTruncatedBoxes() {
        val mp4 = byteArrayOf(0, 0, 0, 16) + "ftypmp42FAKE".toByteArray(Charsets.US_ASCII)
        val xmp = (
            """<x:xmpmeta><rdf:RDF><rdf:Description GCamera:MicroVideo="1" """ +
                """GCamera:MicroVideoOffset="${mp4.size}"/></rdf:RDF></x:xmpmeta>"""
            ).toByteArray(Charsets.UTF_8)

        fun build64Bit(xmpOffset: Long): ByteArray {
            val infe = box(
                "infe",
                byteArrayOf(3, 0, 0, 0) + u32(2) + u16(0) + "mime".toByteArray() + byteArrayOf(0) +
                    "application/rdf+xml".toByteArray() + byteArrayOf(0) + byteArrayOf(0),
            )
            val iinf = box("iinf", u32(0) + u16(1) + infe)
            // iloc version=2 (4-byte count & 4-byte itemId), sizes=0x88 (8-byte offset/length, signed byte < 0)
            val ilocPayload = byteArrayOf(2, 0, 0, 0) + byteArrayOf(0x88.toByte(), 0) + u32(1) +
                u32(2) + u16(0) + u16(0) + u16(1) + u64(xmpOffset) + u64(xmp.size.toLong())
            val iloc = box("iloc", ilocPayload)
            val meta = box("meta", u32(0) + iinf + iloc)
            val ftyp = box("ftyp", "avif".toByteArray() + u32(0) + "avifmif1".toByteArray())
            return ftyp + meta + box("mdat", xmp) + mp4
        }
        val probe = build64Bit(0L)
        val xmpOffset = (probe.size - mp4.size - xmp.size).toLong()
        val valid = build64Bit(xmpOffset)

        val info = AvifMotionPhoto.parse(valid)
        assertNotNull(info)
        assertEquals(mp4.size.toLong(), info.videoLength)
        assertTrue(AvifMotionPhoto.extractVideo(valid)!!.contentEquals(mp4))

        // Truncated infe without null terminator must return null, never throw StringIndexOutOfBoundsException.
        val badInfe = box("infe", byteArrayOf(2, 0, 0, 0) + u16(2) + u16(0) + "mime".toByteArray() + byteArrayOf(65, 66))
        val badMeta = box("meta", u32(0) + box("iinf", u32(0) + u16(1) + badInfe))
        val badAvif = box("ftyp", "avif".toByteArray() + u32(0) + "avif".toByteArray()) + badMeta
        assertNull(AvifMotionPhoto.parse(badAvif))
    }

    @Test
    fun avifGainMapAndDimensionsSurviveTruncatedAndFlaggedBoxes() {
        val ftyp = box("ftyp", "avif".toByteArray() + u32(0) + "avif".toByteArray())
        // Empty pitm payload must not throw ArrayIndexOutOfBoundsException.
        val emptyPitmAvif = ftyp + box("meta", u32(0) + box("pitm", byteArrayOf()))
        assertNull(AvifGainMapParser.detect(emptyPitmAvif))
        assertNull(ImageDimensionParser.forBytes(emptyPitmAvif))

        // Truncated ipma payload must not throw.
        val ispe = box("ispe", u32(0) + u32(100) + u32(80))
        val badIpmaAvif = ftyp + box(
            "meta",
            u32(0) + box("pitm", u32(0) + u16(1)) + box("iprp", box("ipco", ispe) + box("ipma", byteArrayOf(0))),
        )
        assertEquals(ImageDimensions(100, 80), ImageDimensionParser.forBytes(badIpmaAvif))

        // ipma with version=0, flags=1 (15-bit 2-byte property indices) + 4-byte entryCount.
        val ipco = box("ipco", box("ispe", u32(0) + u32(32) + u32(24)) + box("ispe", u32(0) + u32(640) + u32(480)))
        val ipmaV0Flag1 = box(
            "ipma",
            byteArrayOf(0, 0, 0, 1) + u32(1) + u16(1) + byteArrayOf(1) + u16(2),
        )
        val flaggedAvif = ftyp + box(
            "meta",
            u32(0) + box("pitm", u32(0) + u16(1)) + box("iprp", ipco + ipmaV0Flag1),
        )
        assertEquals(ImageDimensions(640, 480), ImageDimensionParser.forBytes(flaggedAvif))
    }

    @Test
    fun faceClusteringIgnoresMismatchedEmbeddingDimensions(): Unit = runBlocking {
        val unit = floatArrayOf(1f, 0f, 0f, 0f)
        val inputs = listOf(
            ClusterInput(1L, unit.copyOf(), clusterable = true, label = null),
            ClusterInput(2L, unit.copyOf(), clusterable = true, label = null),
            ClusterInput(3L, unit.copyOf(), clusterable = true, label = null),
            ClusterInput(4L, floatArrayOf(1f, 0f), clusterable = true, label = null), // wrong dim
            ClusterInput(5L, FloatArray(0), clusterable = false, label = null), // empty dim
        )
        val res = clusterFaces(inputs)
        assertEquals(1, res.clusters.size)
        assertTrue(4L in res.unassigned)
        assertTrue(5L in res.unassigned)
    }

    @Test
    fun layerCompositorFlattenClearsGroupsAndCacheInvalidationIsThreadSafe(): Unit = runBlocking {
        val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        val g = GroupInfo(id = "g1", name = "Group")
        val doc = EditDocument(
            layers = listOf(
                PixelLayer(BitmapReference(bmp), name = "Bg", groupId = "g1"),
                PixelLayer(BitmapReference(bmp), name = "Top", groupId = "g1"),
            ),
            activeLayerIndex = 1,
            canvasWidth = 16,
            canvasHeight = 16,
            groups = listOf(g),
        )
        val compositor = LayerCompositor()
        val flat = compositor.flatten(doc)
        assertTrue(flat.groups.isEmpty(), "flatten must clear dead group metadata")
        assertEquals(1, flat.layers.size)

        // Concurrent compositePreview + invalidateCache must never throw NPE on belowCache.
        val ungrouped = doc.copy(groups = emptyList(), layers = doc.layers.map { it.copyBase(groupId = null) })
        val jobs = List(8) { idx ->
            async(Dispatchers.Default) {
                repeat(20) {
                    if (idx % 2 == 0) {
                        val out = compositor.compositePreview(ungrouped, 16)
                        out.recycle()
                    } else {
                        compositor.invalidateCache()
                    }
                }
            }
        }
        jobs.awaitAll()
        bmp.recycle()
    }

    @Test
    fun videoEditClampsInvertedTrimAndRejectsInvertedCrop() {
        val repo = TestPhotosRepository.install(app).photos
        val vm = VideoEditViewModel(app, repo)
        vm.setDuration(10_000L)
        vm.setTrim(7_000L, 2_000L)
        assertEquals(7_000L, vm.state.value.trimStartMs)
        assertEquals(7_000L, vm.state.value.trimEndMs)

        vm.setCrop(0.8f, 0.2f, 0.2f, 0.9f)
        assertFalse(vm.state.value.isCropped)
        assertFalse(VideoEditState(cropLeft = 0.8f, cropTop = 0.2f, cropRight = 0.2f, cropBottom = 0.9f).isCropped)
    }

    @Test
    fun wallpaperCropRectGuardsZeroAndNanZoom() {
        val zeroZoom = WallpaperUtil.computeCropRect(
            srcW = 1000, srcH = 1000, baseDisplayW = 500f, baseDisplayH = 500f,
            zoom = 0f, offsetX = 0f, offsetY = 0f,
            viewportW = 500f, viewportH = 500f, containerW = 500f, containerH = 500f,
        )
        assertEquals(1000, zeroZoom.width())
        assertEquals(1000, zeroZoom.height())

        val nanZoom = WallpaperUtil.computeCropRect(
            srcW = 1000, srcH = 1000, baseDisplayW = 500f, baseDisplayH = 500f,
            zoom = Float.NaN, offsetX = 0f, offsetY = 0f,
            viewportW = 500f, viewportH = 500f, containerW = 500f, containerH = 500f,
        )
        assertEquals(1000, nanZoom.width())
    }

    @Test
    fun sharePhotoCopyCleansUpUnstrippedFileOnExifFailure(): Unit = runBlocking {
        val sourceFile = File(app.cacheDir, "not_exif.bin").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val dir = File(app.cacheDir, "share_stripped")
        dir.deleteRecursively()
        val result = SharePhotoCopy.shareUri(app, Uri.fromFile(sourceFile), "..", "image/jpeg")
        assertNull(result)
        assertTrue(dir.listFiles().isNullOrEmpty(), "failed share copy must not linger in cache")
        sourceFile.delete()
        Unit
    }

    @Test
    fun foregroundMediaObserverDoesNotDropDrainedBatchOnNewEvent(): Unit = runBlocking {
        val registrar = object : MediaStoreRegistrar {
            override fun register(observer: android.database.ContentObserver, uri: Uri, notifyForDescendants: Boolean) {}
            override fun unregister(observer: android.database.ContentObserver) {}
        }
        val firstStarted = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val batches = mutableListOf<List<Uri>>()
        val observer = ForegroundMediaObserver(registrar, this, debounceMs = 10L) { uris ->
            if (batches.isEmpty()) {
                firstStarted.complete(Unit)
                releaseFirst.await()
            }
            batches += uris
        }
        observer.start()
        val u1 = Uri.parse("content://media/external/images/media/1")
        val u2 = Uri.parse("content://media/external/images/media/2")
        observer.onMediaChanged(u1)
        firstStarted.await()
        // A second change arriving while batch 1 is running must NOT cancel/drop batch 1.
        observer.onMediaChanged(u2)
        delay(30L)
        releaseFirst.complete(Unit)
        delay(50L)
        observer.stop()
        assertEquals(listOf(listOf(u1), listOf(u2)), batches)
    }

    @Test
    fun photosRepositoryChunksOver1000IdsWithoutSqliteVariableOverflow(): Unit = runBlocking {
        val repo = TestPhotosRepository.install(app).photos
        val count = 1050
        val baseTime = 1_700_000_000_000L
        val photos = (1..count).map { i ->
            Photo(
                id = i.toLong(),
                name = "p_$i.jpg",
                uri = "content://media/external/images/media/$i",
                date = baseTime + i,
                width = 100,
                height = 100,
                dateModified = 1_700_000_000L,
                exifSet = true,
                lat = null,
                long = null,
                videoData = null,
                panoData = null,
            )
        }
        repo.upsertAll(photos)
        val ids = photos.map { it.id }
        repo.setAlbum(ids, "BigAlbum")
        repo.setFavorite(ids, true)
        val afterUpdate = repo.getAll()
        assertEquals(count, afterUpdate.count { it.album == "BigAlbum" && it.isFavorite })
        repo.deleteByIds(ids)
        assertTrue(repo.getAll().isEmpty())
    }
}
