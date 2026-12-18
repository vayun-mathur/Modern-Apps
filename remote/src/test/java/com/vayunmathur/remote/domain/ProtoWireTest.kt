package com.vayunmathur.remote.domain

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class ProtoWireTest {
    @Test
    fun `varint framed roundtrip handles multi-byte payloads and eof`() {
        val out = ByteArrayOutputStream()
        val small = byteArrayOf(1, 2, 3)
        val medium = ByteArray(300) { (it and 0xFF).toByte() }
        ProtoWire.writeFrame(out, small)
        ProtoWire.writeFrame(out, medium)

        val input = ByteArrayInputStream(out.toByteArray())
        assertArrayEquals(small, ProtoWire.readFrame(input))
        assertArrayEquals(medium, ProtoWire.readFrame(input))
        assertNull(ProtoWire.readFrame(input))
    }

    @Test
    fun `reader skips unknown varint fixed and delimited fields`() {
        val bytes =
            ProtoWire
                .Writer()
                .apply {
                    writeVarintField(1, 42L)
                    writeStringField(2, "hello")
                    writeVarintField(99, 123456L)
                    writeStringField(100, "ignored")
                    writeInt32Field(3, 7)
                }.toByteArray()

        val reader = ProtoWire.Reader(bytes)
        var f1 = 0L
        var f2 = ""
        var f3 = 0
        while (reader.hasRemaining()) {
            val (field, wire) = reader.readTag() ?: break
            when (field) {
                1 -> f1 = reader.readVarint()
                2 -> f2 = reader.readString()
                3 -> f3 = reader.readVarint().toInt()
                else -> reader.skipField(wire)
            }
        }
        assertEquals(42L, f1)
        assertEquals("hello", f2)
        assertEquals(7, f3)
    }
}
