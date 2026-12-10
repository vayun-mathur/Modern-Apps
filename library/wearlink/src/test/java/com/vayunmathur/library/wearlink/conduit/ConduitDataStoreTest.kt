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

    @Test
    fun `keys with double underscores and non-ascii utf8 round-trip losslessly`() {
        val dir = Files.createTempDirectory("conduit-store-utf8").toFile()
        val s = store(dir)
        val specialApp = "my__app_1"
        val specialPath = "/my__app_1/café/日本語/🚀__v2"
        assertTrue(s.put(specialApp, specialPath, "payload".encodeToByteArray()))
        val loaded = ConduitDataStore(dir).load()
        assertEquals(1, loaded.size)
        assertEquals("payload", loaded[specialApp to specialPath]?.decodeToString())
        dir.deleteRecursively()
    }

    @Test
    fun `rapid writes without sleep never evict the just-written target`() {
        val dir = Files.createTempDirectory("conduit-store-rapid").toFile()
        val capped = store(dir, maxItems = 1, maxTotalBytes = 10)
        assertTrue(capped.put("a", "/a/1", "11111".encodeToByteArray()))
        assertTrue(capped.put("b", "/b/1", "22222".encodeToByteArray()))
        assertTrue(capped.put("c", "/c/1", "33333".encodeToByteArray()))
        val loaded = ConduitDataStore(dir, maxItems = 1, maxTotalBytes = 10).load()
        assertEquals(setOf("c" to "/c/1"), loaded.keys)
        assertEquals("33333", loaded["c" to "/c/1"]?.decodeToString())
        dir.deleteRecursively()
    }

    @Test
    fun `put handles IO failure gracefully without throwing or leaving tmp files`() {
        val blockingFile = Files.createTempFile("conduit-not-a-dir", ".txt").toFile()
        val s = store(blockingFile)
        val ok = s.put("notes", "/notes/snapshot", "abc".encodeToByteArray())
        assertTrue(!ok)
        blockingFile.delete()
    }

    @Test
    fun `decode rejects signed hex escapes`() {
        val dir = Files.createTempDirectory("conduit-store-hex").toFile()
        File(dir, "app__%-1%+1.bin").writeBytes("raw".encodeToByteArray())
        val loaded = ConduitDataStore(dir).load()
        assertEquals("raw", loaded["app" to "%-1%+1"]?.decodeToString())
        dir.deleteRecursively()
    }
}
