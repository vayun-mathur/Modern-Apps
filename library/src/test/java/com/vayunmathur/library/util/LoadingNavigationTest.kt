package com.vayunmathur.library.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LoadingNavigationTest {
    private sealed interface TestRoute : NavKey {
        data object Loading : TestRoute

        data object Home : TestRoute

        data object Detail : TestRoute

        data object MapHost : TestRoute
    }

    @Test
    fun resolveLoadingReplacesSoleLoadingEntry() {
        val stack = NavBackStack<TestRoute>(listOf(TestRoute.Loading))
        stack.resolveLoading(TestRoute.Loading, TestRoute.Home)
        assertEquals(listOf(TestRoute.Home), stack.backStack)
    }

    @Test
    fun resolveLoadingPreservesDeepLinkAboveLoading() {
        val stack = NavBackStack<TestRoute>(listOf(TestRoute.Loading, TestRoute.Detail))
        stack.resolveLoading(TestRoute.Loading, TestRoute.Home)
        assertEquals(listOf(TestRoute.Home, TestRoute.Detail), stack.backStack)
    }

    @Test
    fun resolveLoadingIsNoOpWhenAbsent() {
        val stack = NavBackStack<TestRoute>(listOf(TestRoute.Home, TestRoute.Detail))
        stack.resolveLoading(TestRoute.Loading, TestRoute.Home)
        assertEquals(listOf(TestRoute.Home, TestRoute.Detail), stack.backStack)
    }

    @Test
    fun dismissLoadingOverlayRemovesOverlayKeepingHost() {
        val stack = NavBackStack<TestRoute>(listOf(TestRoute.MapHost, TestRoute.Loading))
        stack.dismissLoadingOverlay(TestRoute.Loading)
        assertEquals(listOf(TestRoute.MapHost), stack.backStack)
    }

    @Test
    fun dismissLoadingOverlayPreservesExtraOverlaysAboveIt() {
        val stack = NavBackStack<TestRoute>(listOf(TestRoute.MapHost, TestRoute.Loading, TestRoute.Detail))
        stack.dismissLoadingOverlay(TestRoute.Loading)
        assertEquals(listOf(TestRoute.MapHost, TestRoute.Detail), stack.backStack)
    }

    @Test
    fun dismissLoadingOverlayNeverEmptiesSingleEntryStack() {
        val stack = NavBackStack<TestRoute>(listOf(TestRoute.Loading))
        stack.dismissLoadingOverlay(TestRoute.Loading)
        assertEquals(listOf(TestRoute.Loading), stack.backStack)
    }

    @Test
    fun loadingPageMetadataMarksSiblingAndLoading() {
        val metadata = LoadingPage()
        assertEquals(NavMotion.Sibling, navMotionIn(metadata))
        assertTrue(metadata[NAV_LOADING_KEY] == true)
    }
}
