package com.vayunmathur.library.wearlink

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
        assertTrue(stack.pop()); assertEquals("detail", stack.current)
        assertTrue(stack.pop()); assertEquals("list", stack.current)
        assertTrue(stack.pop()); assertEquals("home", stack.current)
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
        stack.navigate("a"); stack.navigate("b"); stack.navigate("c")
        repeat(3) { assertTrue(stack.pop()) }
        assertEquals("home", stack.current)
        assertFalse(stack.pop())
    }
}
