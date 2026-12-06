package com.vayunmathur.library.util

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Sibling-route switching: order, replace semantics, deep-link resolution. */
class SiblingRoutesTest {
    private object Parent : NavKey

    private object First : NavKey

    private object Second : NavKey

    private object Third : NavKey

    private data class Detail(
        val id: Long,
    ) : NavKey

    private val siblings = listOf<NavKey>(First, Second, Third)

    @Test fun swipeStepsToAdjacentSiblingWithoutGrowingStack() {
        val stack = NavBackStack(arrayOf<NavKey>(Parent, First))
        assertEquals(Second, stack.navigateToSiblingOffset(siblings, 1))
        assertEquals(listOf(Parent, Second), stack.backStack)
        assertEquals(Third, stack.navigateToSiblingOffset(siblings, 1))
        assertEquals(listOf(Parent, Third), stack.backStack)
        assertEquals(Second, stack.navigateToSiblingOffset(siblings, -1))
        assertEquals(listOf(Parent, Second), stack.backStack)
    }

    @Test fun swipePastEitherEndDoesNothing() {
        val stack = NavBackStack(arrayOf<NavKey>(Parent, First))
        assertNull(stack.navigateToSiblingOffset(siblings, -1))
        assertEquals(listOf(Parent, First), stack.backStack)
        stack.navigateToSiblingOffset(siblings, 1)
        stack.navigateToSiblingOffset(siblings, 1)
        assertNull(stack.navigateToSiblingOffset(siblings, 1))
        assertEquals(listOf(Parent, Third), stack.backStack)
    }

    @Test fun backAfterSiblingSwitchesReturnsToParent() {
        val stack = NavBackStack(arrayOf<NavKey>(Parent, First))
        stack.navigateToSiblingOffset(siblings, 1)
        stack.navigateToSiblingOffset(siblings, 1)
        stack.pop()
        assertEquals(listOf(Parent), stack.backStack)
    }

    @Test fun siblingDeepLinkIndexResolvesClamped() {
        assertEquals(First, siblingRouteForIndex(siblings, 0))
        assertEquals(Third, siblingRouteForIndex(siblings, 2))
        assertEquals(Third, siblingRouteForIndex(siblings, 99))
        assertEquals(First, siblingRouteForIndex(siblings, -1))
        // A deep link lands as [parent, sibling]: one entry over the parent.
        val stack = NavBackStack(arrayOf<NavKey>(Parent, siblingRouteForIndex(siblings, 2)))
        assertEquals(listOf(Parent, Third), stack.backStack)
    }

    @Test fun reselectingCurrentSiblingIsNoOp() {
        val stack = NavBackStack(arrayOf<NavKey>(Parent, Second))
        assertFalse(stack.navigateToSibling(siblings, Second))
        assertEquals(listOf(Parent, Second), stack.backStack)
    }

    @Test fun swipeOnPushedDetailDoesNothing() {
        val stack = NavBackStack(arrayOf<NavKey>(Parent, First, Detail(7)))
        assertNull(stack.navigateToSiblingOffset(siblings, 1))
        assertEquals(listOf(Parent, First, Detail(7)), stack.backStack)
    }

    @Test fun tabSwitchFromDetailPopsBackToSiblingAndReplaces() {
        val stack = NavBackStack(arrayOf<NavKey>(Parent, First, Detail(7)))
        assertTrue(stack.navigateToSibling(siblings, Third))
        assertEquals(listOf(Parent, Third), stack.backStack)
    }

    @Test fun enteringGroupPushesFirstSibling() {
        val stack = NavBackStack(arrayOf<NavKey>(Parent))
        assertTrue(stack.navigateToSibling(siblings, Second))
        assertEquals(listOf(Parent, Second), stack.backStack)
    }
}
