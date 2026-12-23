package com.vayunmathur.auto

import com.vayunmathur.auto.platform.carRouteFor
import com.vayunmathur.auto.platform.navigateCarRoute
import com.vayunmathur.auto.platform.syncCarRoute
import com.vayunmathur.library.util.NavBackStack
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The car-side stack: [Route.LauncherHome] under at most one secondary car
 * destination ([Route.AppLauncher], [Route.Notifications], [Route.InCall], or
 * [Route.App]), projected by [syncCarRoute] and [navigateCarRoute].
 */
@RunWith(RobolectricTestRunner::class)
class CarRouteTest {
    private fun stackOf(vararg routes: Route) = NavBackStack(routes)

    @Test
    fun `null selection is the dashboard home`() {
        assertEquals(Route.LauncherHome, carRouteFor(null))
        assertEquals(Route.App("maps"), carRouteFor("maps"))
    }

    @Test
    fun `selecting an app pushes it over home`() {
        val stack = stackOf(Route.LauncherHome)
        syncCarRoute(stack, "maps")
        assertEquals(listOf(Route.LauncherHome, Route.App("maps")), stack.backStack)
    }

    @Test
    fun `switching apps replaces instead of stacking`() {
        val stack = stackOf(Route.LauncherHome)
        syncCarRoute(stack, "maps")
        syncCarRoute(stack, "music")
        assertEquals(listOf(Route.LauncherHome, Route.App("music")), stack.backStack)
    }

    @Test
    fun `clearing the selection pops hosted app back home`() {
        val stack = stackOf(Route.LauncherHome)
        syncCarRoute(stack, "maps")
        syncCarRoute(stack, null)
        assertEquals(listOf(Route.LauncherHome), stack.backStack)
        assertNull((stack.backStack.lastOrNull() as? Route.App)?.appId)
    }

    @Test
    fun `null selection preserves non-app car launcher routes`() {
        for (route in listOf<Route>(Route.AppLauncher, Route.Notifications, Route.InCall)) {
            val stack = stackOf(Route.LauncherHome, route)
            syncCarRoute(stack, null)
            assertEquals(listOf(Route.LauncherHome, route), stack.backStack)
        }
    }

    @Test
    fun `navigateCarRoute swaps car destinations without stacking`() {
        val stack = stackOf(Route.LauncherHome)
        navigateCarRoute(stack, Route.AppLauncher)
        assertEquals(listOf(Route.LauncherHome, Route.AppLauncher), stack.backStack)
        navigateCarRoute(stack, Route.Notifications)
        assertEquals(listOf(Route.LauncherHome, Route.Notifications), stack.backStack)
        navigateCarRoute(stack, Route.InCall)
        assertEquals(listOf(Route.LauncherHome, Route.InCall), stack.backStack)
        navigateCarRoute(stack, Route.LauncherHome)
        assertEquals(listOf(Route.LauncherHome), stack.backStack)
    }

    @Test
    fun `sync is idempotent while the selection is unchanged`() {
        val stack = stackOf(Route.LauncherHome)
        syncCarRoute(stack, "maps")
        syncCarRoute(stack, "maps")
        syncCarRoute(stack, null)
        syncCarRoute(stack, null)
        assertEquals(listOf(Route.LauncherHome), stack.backStack)
    }

    @Test
    fun `car routes round trip through serialization`() {
        val json = kotlinx.serialization.json.Json
        val carRoutes =
            listOf<Route>(
                Route.LauncherHome,
                Route.AppLauncher,
                Route.Notifications,
                Route.InCall,
                Route.App("com.example.maps/.Main"),
            )
        for (route in carRoutes) {
            val text = json.encodeToString(Route.serializer(), route)
            assertEquals(route, json.decodeFromString(Route.serializer(), text))
        }
    }
}
