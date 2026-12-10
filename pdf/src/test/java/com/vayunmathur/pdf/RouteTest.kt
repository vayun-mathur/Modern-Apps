package com.vayunmathur.pdf

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.pdf.platform.PdfViewModel
import kotlinx.serialization.json.Json
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class RouteTest {

    @Test
    fun `view intent routes to viewer and plain launch routes home`() {
        val view = Intent(Intent.ACTION_VIEW, Uri.parse("content://docs/report.pdf"))
        assertEquals(Route.Viewer("content://docs/report.pdf"), MainActivity.routeFor(view))
        assertEquals(Route.Home, MainActivity.routeFor(Intent(Intent.ACTION_MAIN)))
        assertEquals(Route.Home, MainActivity.routeFor(null))
    }

    @Test
    fun `capture destinations carry the page index`() {
        assertEquals(3, Route.CapturePage(3).index)
        assertEquals(3, Route.Crop(3).index)
    }

    @Test
    fun `loading route round trips serialization`() {
        val json = Json.encodeToString(Route.serializer(), Route.Loading)
        assertEquals(Route.Loading, Json.decodeFromString(Route.serializer(), json))
    }

    @Test
    fun `pdf view model hasLoaded flips true even with empty local state`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = PdfViewModel(app)
        val deadline = System.currentTimeMillis() + 10_000
        while (!vm.hasLoaded.value && System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(50, TimeUnit.MILLISECONDS)
            Thread.sleep(20)
        }
        assertTrue(vm.hasLoaded.value)
    }
}
