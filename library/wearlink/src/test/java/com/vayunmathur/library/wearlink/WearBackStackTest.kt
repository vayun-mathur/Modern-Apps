package com.vayunmathur.library.wearlink

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WearBackStackTest {
    @Test
    fun deepStackPopsOneLevelAtATime() {
        val stack = WearBackStack("home")
        stack.navigate("list")
        stack.navigate("detail")
        stack.navigate("sub")
        assertEquals("sub", stack.current)
        assertTrue(stack.pop())
        assertEquals("detail", stack.current)
        assertTrue(stack.pop())
        assertEquals("list", stack.current)
        assertTrue(stack.pop())
        assertEquals("home", stack.current)
    }

    @Test
    fun backAtRootExits() {
        val stack = WearBackStack("home")
        assertFalse(stack.pop())
        assertEquals("home", stack.current)
        assertEquals(1, stack.depth)
    }

    @Test
    fun navigateToExistingRouteUnwinds() {
        val stack = WearBackStack("home")
        stack.navigate("list")
        stack.navigate("detail")
        stack.navigate("home")
        assertEquals(listOf("home"), stack.entries)
        assertFalse(stack.pop())
    }

    @Test
    fun repeatedBackPopsToRootThenExits() {
        val stack = WearBackStack("home")
        stack.navigate("a")
        stack.navigate("b")
        stack.navigate("c")
        repeat(3) { assertTrue(stack.pop()) }
        assertEquals("home", stack.current)
        assertFalse(stack.pop())
    }

    @Test
    fun shellBackStackViewModelRetainsHistoryAcrossRecreations() {
        val vm = WearShellBackStackViewModel()
        val stack1 = vm.backStack("home")
        stack1.navigate("list")
        stack1.navigate("detail")
        val stack2 = vm.backStack("home")
        assertTrue(stack1 === stack2)
        assertEquals("detail", stack2.current)
        assertEquals(listOf("home", "list", "detail"), stack2.entries)
    }

    @Test
    fun atomicJsonFileWritesOverwritesAndCleansUpTempOnError() {
        val dir = Files.createTempDirectory("atomic-json").toFile()
        val target = File(dir, "state.json")
        assertTrue(AtomicJsonFile.writeTextAtomic(target, "{\"v\":1}"))
        assertEquals("{\"v\":1}", target.readText())
        assertTrue(AtomicJsonFile.writeTextAtomic(target, "{\"v\":2,\"k\":\"café\"}"))
        assertEquals("{\"v\":2,\"k\":\"café\"}", target.readText())
        assertEquals(listOf("state.json"), dir.listFiles()?.map { it.name })

        // Attempting to overwrite a non-empty directory fails cleanly and leaves no .tmp file.
        val blockerDir = File(dir, "blocked").apply { mkdirs() }
        File(blockerDir, "child").writeText("x")
        assertFalse(AtomicJsonFile.writeTextAtomic(blockerDir, "{\"v\":3}"))
        assertTrue(dir.listFiles()?.none { it.name.endsWith(".tmp") } == true)
        dir.deleteRecursively()
    }
}
