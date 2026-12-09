package com.vayunmathur.share.domain.airdrop

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BinaryPlistTest {

    private fun hex(s: String): ByteArray =
        s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun `encodes a one-entry dict byte for byte like plistlib`() {
        val expected = hex(
            "62706c6973743030" + // bplist00
                "d10102" + "5161" + "1001" + // {ref1: ref2}, "a", 1
                "080b0d" + // offset table
                "000000000000" + "01" + "01" +
                "0000000000000003" + "0000000000000000" + "000000000000000f",
        )
        assertArrayEquals(expected, BinaryPlist.encode(mapOf("a" to 1L)))
    }

    @Test
    fun `round trips every AirDrop value type`() {
        val value = linkedMapOf<String, Any?>(
            "SenderComputerName" to "Vayun’s Pixel",
            "ConvertMediaFormats" to false,
            "Big" to 5_000_000_000L,
            "Real" to 1.5,
            "Data" to ByteArray(20) { it.toByte() },
            "Files" to listOf(
                mapOf("FileName" to "a.jpg", "FileSize" to 300L, "FileIsDirectory" to false),
                mapOf("FileName" to "b".repeat(40), "FileSize" to 70_000L),
            ),
            "Empty" to emptyMap<String, Any?>(),
        )
        val decoded = BinaryPlist.decodeDict(BinaryPlist.encode(value))
        assertEquals("Vayun’s Pixel", decoded["SenderComputerName"])
        assertEquals(false, decoded["ConvertMediaFormats"])
        assertEquals(5_000_000_000L, decoded["Big"])
        assertEquals(1.5, decoded["Real"])
        assertArrayEquals(ByteArray(20) { it.toByte() }, decoded["Data"] as ByteArray)
        val files = decoded["Files"] as List<*>
        assertEquals(2, files.size)
        assertEquals("b".repeat(40), (files[1] as Map<*, *>)["FileName"])
        assertEquals(70_000L, (files[1] as Map<*, *>)["FileSize"])
        assertEquals(emptyMap<String, Any?>(), decoded["Empty"])
    }

    @Test
    fun `handles more than 255 objects with two-byte refs`() {
        val list = List(400) { it.toLong() }
        val decoded = BinaryPlist.decode(BinaryPlist.encode(list)) as List<*>
        assertEquals(list, decoded)
    }

    @Test
    fun `rejects garbage and truncated input`() {
        assertThrows(BinaryPlist.FormatException::class.java) { BinaryPlist.decode("hello".toByteArray()) }
        val good = BinaryPlist.encode(mapOf("k" to "v"))
        assertThrows(BinaryPlist.FormatException::class.java) {
            BinaryPlist.decode(good.copyOf(good.size - 3))
        }
    }

    @Test
    fun `decodeDict refuses a non-dict root`() {
        assertThrows(BinaryPlist.FormatException::class.java) {
            BinaryPlist.decodeDict(BinaryPlist.encode(listOf(1L)))
        }
        assertNull(BinaryPlist.decode(BinaryPlist.encode(null)))
        assertTrue(BinaryPlist.decode(BinaryPlist.encode(true)) as Boolean)
    }

    @Test
    fun `rejects trailer integer overflow and negative counts`() {
        // offsetSize = 8, numObjects = 0x2000_0000_0000_0000L so numObjects * 8 overflows Long to 0.
        val crafted = hex(
            "62706c6973743030" + // bplist00
                "08" + // single false object at offset 8
                "0000000000000008" + // 8-byte offset table entry
                "000000000000" + "08" + "01" +
                "2000000000000000" + // numObjects (overflows * 8)
                "0000000000000000" + // topObject = 0
                "0000000000000009", // offsetTableOffset = 9
        )
        assertThrows(BinaryPlist.FormatException::class.java) {
            BinaryPlist.decode(crafted)
        }
    }

    @Test
    fun `rejects truncated length marker and truncated real with FormatException`() {
        // Object at offset 8 is 0x4F (data with extended length), immediately followed by offset table at 9,
        // or 0x23 (8-byte real) with only 1 byte before offset table.
        val truncReal = hex(
            "62706c6973743030" +
                "2300" + // 0x23 real at offset 8, truncated
                "08" + // offset table at offset 10
                "000000000000" + "01" + "01" +
                "0000000000000001" +
                "0000000000000000" +
                "000000000000000a",
        )
        assertThrows(BinaryPlist.FormatException::class.java) {
            BinaryPlist.decode(truncReal)
        }

        // Offset table starts at offset 8; object at 8 has 0x4F at end of object region,
        // wait: place 0x4F at the very last byte before trailer with offsetTableOffset = bytes.size - 32.
        val truncLen = hex(
            "62706c6973743030" +
                "4f" + // offset 8: extended length data with no following int marker in object table
                "08" + // offset table at offset 9
                "000000000000" + "01" + "01" +
                "0000000000000001" +
                "0000000000000000" +
                "0000000000000009",
        )
        assertThrows(BinaryPlist.FormatException::class.java) {
            BinaryPlist.decode(truncLen)
        }
    }

    @Test
    fun `rejects exponential DAG alias bomb`() {
        // 25 levels where object i is a 2-element array [i+1, i+1] and object 25 is false.
        // Depth is only 26 (< MAX_DEPTH 64), but naive traversal visits 2^25 (~33M) nodes.
        val levels = 25
        val out = java.io.ByteArrayOutputStream()
        out.write("bplist00".toByteArray(Charsets.US_ASCII))
        val offsets = IntArray(levels + 1)
        for (i in 0 until levels) {
            offsets[i] = out.size()
            out.write(0xA2) // array of 2 elements
            out.write(i + 1)
            out.write(i + 1)
        }
        offsets[levels] = out.size()
        out.write(0x08) // false leaf
        val tableOffset = out.size()
        offsets.forEach { out.write(it) }
        out.write(ByteArray(6))
        out.write(1) // offsetSize
        out.write(1) // refSize
        val trailer = java.nio.ByteBuffer.allocate(24)
            .putLong((levels + 1).toLong())
            .putLong(0L)
            .putLong(tableOffset.toLong())
            .array()
        out.write(trailer)
        assertThrows(BinaryPlist.FormatException::class.java) {
            BinaryPlist.decode(out.toByteArray())
        }
    }
}
