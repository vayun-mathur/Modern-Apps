package com.vayunmathur.library.wearlink.conduit

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ConduitDataStoreTest {
    private fun store(
        dir: File,
        maxItems: Int = 8,
        maxTotalBytes: Long = 1_000_000,
    ) = ConduitDataStore(dir, maxItems, maxTotalBytes)

    @Test
    fun `latest write wins per appId and path and survives reload`() {
        val dir = Files.createTempDirectory("conduit-store").toFile()
        store(dir).put("contacts", "/contacts/snapshot/manifest", "v1".encodeToByteArray())
        store(dir).put("contacts", "/contacts/snapshot/manifest", "v2".encodeToByteArray())
        store(dir).put("notes", "/notes/snapshot", "n".encodeToByteArray())
        val loaded = ConduitDataStore(dir).load()
        assertEquals(2, loaded.size)
        assertEquals(
            "v2",
            loaded["contacts" to "/contacts/snapshot/manifest"]?.decodeToString(),
        )
        assertEquals("n", loaded["notes" to "/notes/snapshot"]?.decodeToString())
    }

    @Test
    fun `item cap evicts oldest items first`() {
        val dir = Files.createTempDirectory("conduit-store").toFile()
        val capped = store(dir, maxItems = 2)
        capped.put("a", "/a/1", byteArrayOf(1))
        Thread.sleep(5)
        capped.put("b", "/b/1", byteArrayOf(2))
        Thread.sleep(5)
        capped.put("c", "/c/1", byteArrayOf(3))
        val loaded = ConduitDataStore(dir, maxItems = 2).load()
        assertEquals(setOf("b", "c"), loaded.keys.map { it.first }.toSet())
    }

    @Test
    fun `byte cap evicts oldest items first`() {
        val dir = Files.createTempDirectory("conduit-store").toFile()
        val capped = store(dir, maxTotalBytes = 5)
        capped.put("a", "/a/1", ByteArray(3))
        Thread.sleep(5)
        capped.put("b", "/b/1", ByteArray(3))
        assertTrue(ConduitDataStore(dir).load().size <= 1)
    }
}
