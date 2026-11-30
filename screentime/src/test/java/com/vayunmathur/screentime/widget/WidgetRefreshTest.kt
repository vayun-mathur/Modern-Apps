package com.vayunmathur.screentime.widget

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Regression: a denied usage-stats op (null from usageTodayByPackage) must not
 * be rendered by the widget as "0m" today. Granted-but-unused (empty map) is a
 * real zero and stays 0.
 */
class WidgetRefreshTest {

    @Test
    fun deniedUsageAccessStaysNoDataNotZero() {
        assertNull(widgetTotalMinutes(null))
    }

    @Test
    fun grantedButUnusedIsRealZero() {
        assertEquals(0L, widgetTotalMinutes(emptyMap()))
    }

    @Test
    fun grantedUsageSumsToWholeMinutes() {
        assertEquals(
            90L,
            widgetTotalMinutes(mapOf("com.a.app" to 3_600_000L, "com.b.app" to 1_800_000L)),
        )
    }
}
