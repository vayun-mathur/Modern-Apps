package com.vayunmathur.files.platform

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FilesDeleteTreeTest {
    private fun tempDir(name: String): File = Files.createTempDirectory("delete-tree-$name-").toFile()

    private fun linkExists(link: File): Boolean = Files.exists(link.toPath(), LinkOption.NOFOLLOW_LINKS)

    private fun tryLink(
        link: File,
        target: File,
    ): Boolean =
        runCatching {
            Files.createSymbolicLink(link.toPath(), target.toPath())
        }.isSuccess

    @Test
    fun `plain tree is fully deleted`() {
        val root = tempDir("plain")
        val folder = File(root, "folder").apply { mkdirs() }
        File(folder, "own.txt").writeText("own")
        val sub = File(folder, "sub").apply { mkdirs() }
        File(sub, "inner.txt").writeText("inner")

        assertTrue(folder.deleteTreeWithoutFollowingLinks())
        assertFalse(folder.exists())
        root.deleteRecursively()
    }

    @Test
    fun `deleting a folder preserves the target of a symlink inside it`() {
        val root = tempDir("nested-link")
        val outside = File(root, "outside").apply { mkdirs() }
        File(outside, "keep.txt").writeText("keep")
        val folder = File(root, "folder").apply { mkdirs() }
        File(folder, "own.txt").writeText("own")
        if (!tryLink(File(folder, "innerlink"), outside)) {
            root.deleteRecursively()
            return
        }

        assertTrue(folder.deleteTreeWithoutFollowingLinks())
        assertFalse(folder.exists())
        assertEquals("keep", File(outside, "keep.txt").readText())
        root.deleteRecursively()
    }

    @Test
    fun `deleting a symlink to a directory removes only the link`() {
        val root = tempDir("root-link")
        val outside = File(root, "outside").apply { mkdirs() }
        File(outside, "keep.txt").writeText("keep")
        val browse = File(root, "browse").apply { mkdirs() }
        val link = File(browse, "link")
        if (!tryLink(link, outside)) {
            root.deleteRecursively()
            return
        }

        assertTrue(link.deleteTreeWithoutFollowingLinks())
        assertFalse(linkExists(link))
        assertEquals("keep", File(outside, "keep.txt").readText())
        root.deleteRecursively()
    }

    @Test
    fun `deleting a folder preserves the target of a symlink to a file`() {
        val root = tempDir("file-link")
        val outsideFile = File(root, "outside.txt").apply { writeText("keep") }
        val folder = File(root, "folder").apply { mkdirs() }
        File(folder, "own.txt").writeText("own")
        if (!tryLink(File(folder, "innerlink"), outsideFile)) {
            root.deleteRecursively()
            return
        }

        assertTrue(folder.deleteTreeWithoutFollowingLinks())
        assertFalse(folder.exists())
        assertEquals("keep", outsideFile.readText())
        root.deleteRecursively()
    }
}
