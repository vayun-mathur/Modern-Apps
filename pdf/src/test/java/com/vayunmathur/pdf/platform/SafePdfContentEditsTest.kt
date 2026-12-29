package com.vayunmathur.pdf.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SafePdfContentEditsTest {
    private fun writeU16String(
        out: ByteArrayOutputStream,
        s: String,
    ) {
        val raw = s.toByteArray(Charsets.UTF_8)
        val hdr =
            ByteBuffer
                .allocate(2)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putShort(raw.size.toShort())
                .array()
        out.write(hdr)
        out.write(raw)
    }

    private fun encodeObjects(items: List<EditablePageObject>): ByteArray {
        val out = ByteArrayOutputStream()
        val countBuf =
            ByteBuffer
                .allocate(4)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putInt(items.size)
                .array()
        out.write(countBuf)
        for (o in items) {
            val head =
                ByteBuffer
                    .allocate(4 + 1 + 16)
                    .order(ByteOrder.LITTLE_ENDIAN)
                    .putInt(o.id)
                    .put(o.kind.code.toByte())
                    .putFloat(o.x0)
                    .putFloat(o.y0)
                    .putFloat(o.x1)
                    .putFloat(o.y1)
                    .array()
            out.write(head)
            writeU16String(out, o.text)
            writeU16String(out, o.fontName)
            val mid =
                ByteBuffer
                    .allocate(16)
                    .order(ByteOrder.LITTLE_ENDIAN)
                    .putFloat(o.fontSize)
                    .putInt(o.fillArgb)
                    .putInt(o.strokeArgb)
                    .putFloat(o.lineWidth)
                    .array()
            out.write(mid)
            writeU16String(out, o.resourceName)
            val tail =
                ByteBuffer
                    .allocate(12)
                    .order(ByteOrder.LITTLE_ENDIAN)
                    .putInt(o.imageWidth)
                    .putInt(o.imageHeight)
                    .putFloat(o.angleDeg)
                    .array()
            out.write(tail)
        }
        return out.toByteArray()
    }

    @Test
    fun parsePageObjectsRoundTripsAllKinds() {
        val expected =
            listOf(
                EditablePageObject(
                    id = 0,
                    kind = PageObjectKind.Text,
                    x0 = 72f,
                    y0 = 696f,
                    x1 = 210f,
                    y1 = 714f,
                    text = "Hello § PDF",
                    fontName = "Helvetica",
                    fontSize = 14f,
                    fillArgb = 0xFF112233.toInt(),
                    angleDeg = 0f,
                ),
                EditablePageObject(
                    id = 1,
                    kind = PageObjectKind.Image,
                    x0 = 72f,
                    y0 = 500f,
                    x1 = 172f,
                    y1 = 580f,
                    resourceName = "Im0",
                    imageWidth = 640,
                    imageHeight = 480,
                ),
                EditablePageObject(
                    id = 2,
                    kind = PageObjectKind.Path,
                    x0 = 70f,
                    y0 = 378f,
                    x1 = 194f,
                    y1 = 432f,
                    fillArgb = 0xFFFF0000.toInt(),
                    strokeArgb = 0xFF0000FF.toInt(),
                    lineWidth = 2.5f,
                ),
                EditablePageObject(
                    id = 3,
                    kind = PageObjectKind.Form,
                    x0 = 72f,
                    y0 = 260f,
                    x1 = 132f,
                    y1 = 300f,
                    resourceName = "Fm0",
                ),
            )
        val wire = encodeObjects(expected)
        val parsed = SafePdfContentObjectsParser.parsePageObjects(wire)
        assertEquals(expected, parsed)
    }

    @Test
    fun parsePageObjectsHandlesEmptyBuffer() {
        assertTrue(SafePdfContentObjectsParser.parsePageObjects(ByteArray(0)).isEmpty())
        val zero =
            ByteBuffer
                .allocate(4)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putInt(0)
                .array()
        assertTrue(SafePdfContentObjectsParser.parsePageObjects(zero).isEmpty())
    }
}
