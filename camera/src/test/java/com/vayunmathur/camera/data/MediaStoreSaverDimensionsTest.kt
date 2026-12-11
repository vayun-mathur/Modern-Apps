package com.vayunmathur.camera.data

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import org.junit.runner.RunWith
import org.mockito.ArgumentCaptor
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** A saved still must record its true dimensions in MediaStore, never 0x0. */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class MediaStoreSaverDimensionsTest {

    private val row: Uri = Uri.parse("content://media/external/images/media/9")

    /** Minimal JPEG: SOI, SOF0 (4032x3024), SOS, EOI. */
    private fun jpeg(width: Int, height: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
        // SOF0 segment: length 17, precision 8, height, width, 3 components.
        out.write(byteArrayOf(0xFF.toByte(), 0xC0.toByte(), 0x00, 0x11, 0x08))
        out.write(byteArrayOf((height shr 8).toByte(), height.toByte()))
        out.write(byteArrayOf((width shr 8).toByte(), width.toByte()))
        out.write(byteArrayOf(0x03, 0x01, 0x22, 0x00, 0x02, 0x11, 0x01, 0x03, 0x11, 0x01))
        out.write(byteArrayOf(0xFF.toByte(), 0xDA.toByte()))
        out.write(byteArrayOf(0xFF.toByte(), 0xD9.toByte()))
        return out.toByteArray()
    }

    private fun capturingResolver(): Pair<ContentResolver, ArgumentCaptor<ContentValues>> {
        val captor = ArgumentCaptor.forClass(ContentValues::class.java)
        val r = Mockito.mock(ContentResolver::class.java)
        Mockito.`when`(r.insert(Mockito.any(Uri::class.java), captor.capture())).thenReturn(row)
        Mockito.`when`(r.openOutputStream(Mockito.any(Uri::class.java)))
            .thenAnswer { ByteArrayOutputStream() }
        return r to captor
    }

    @Test fun jpegBytesInsertCarriesDimensions() {
        val (r, captor) = capturingResolver()
        val bytes = jpeg(4032, 3024)
        assertNotNull(MediaStoreSaver.saveJpegBytes(r, MediaStoreSaver.imageValues("IMG_a.jpg"), bytes))
        assertEquals(4032, captor.value.getAsInteger(MediaStore.MediaColumns.WIDTH))
        assertEquals(3024, captor.value.getAsInteger(MediaStore.MediaColumns.HEIGHT))
        assertEquals(bytes.size.toLong(), captor.value.getAsLong(MediaStore.MediaColumns.SIZE))
        val dateTaken = captor.value.getAsLong(MediaStore.Images.Media.DATE_TAKEN)
        assertNotNull(dateTaken)
        assertEquals(true, dateTaken > 0L)
    }

    @Test fun motionJpegInsertCarriesDimensions() {
        val (r, captor) = capturingResolver()
        val mp4 = byteArrayOf(0, 0, 0, 8, 0x66, 0x74, 0x79, 0x70)
        val bytes = com.vayunmathur.camera.domain.MotionPhotoWriter.assemble(jpeg(1920, 1080), mp4)
        assertNotNull(MediaStoreSaver.saveJpegBytes(r, MediaStoreSaver.imageValues("IMG_m.jpg"), bytes))
        assertEquals(1920, captor.value.getAsInteger(MediaStore.MediaColumns.WIDTH))
        assertEquals(1080, captor.value.getAsInteger(MediaStore.MediaColumns.HEIGHT))
    }

    @Test fun unknownDimensionsAreAbsentNeverZero() {
        val (r, captor) = capturingResolver()
        assertNotNull(MediaStoreSaver.saveJpegBytes(r, MediaStoreSaver.imageValues("IMG_x.jpg"), byteArrayOf(1, 2, 3)))
        assertEquals(null, captor.value.getAsInteger(MediaStore.MediaColumns.WIDTH))
        assertEquals(null, captor.value.getAsInteger(MediaStore.MediaColumns.HEIGHT))
    }

    @Test fun bitmapInsertCarriesDimensions() {
        val (r, captor) = capturingResolver()
        val bitmap = android.graphics.Bitmap.createBitmap(16, 12, android.graphics.Bitmap.Config.ARGB_8888)
        assertNotNull(MediaStoreSaver.saveBitmap(r, MediaStoreSaver.imageValues("IMG_b.jpg"), bitmap))
        assertEquals(16, captor.value.getAsInteger(MediaStore.MediaColumns.WIDTH))
        assertEquals(12, captor.value.getAsInteger(MediaStore.MediaColumns.HEIGHT))
        bitmap.recycle()
    }
}
