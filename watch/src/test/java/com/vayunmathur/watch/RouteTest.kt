package com.vayunmathur.watch

import com.vayunmathur.library.util.NavKey
import kotlin.test.Test
import kotlin.test.assertTrue

class RouteTest {
    @Test
    fun `status route is a nav key`() {
        assertTrue(Route.Status is NavKey)
    }

    @Test
    fun `faces route is a nav key`() {
        assertTrue(Route.Faces is NavKey)
    }
}
