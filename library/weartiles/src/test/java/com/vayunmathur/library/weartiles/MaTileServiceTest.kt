package com.vayunmathur.library.weartiles

import android.content.Context
import androidx.wear.tiles.RequestBuilders
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class MaTileServiceTest {
    @Test
    fun onTileRequestRunsLoadSnapshotOffCallingThreadAndEncodesResourcesVersion() {
        val callerThread = Thread.currentThread().name
        val loadThread = AtomicReference<String>()
        val controller = Robolectric.buildService(FakeTileService::class.java).create()
        val service = controller.get()
        service.loader = {
            loadThread.set(Thread.currentThread().name)
            TileSnapshot(appName = "Weather", primary = "72°", secondary = "Clear", iconResId = 777)
        }

        val tile =
            service
                .requestTile(RequestBuilders.TileRequest.Builder().build())
                .get(5, TimeUnit.SECONDS)

        assertEquals("icon_777", tile.resourcesVersion)
        assertNotEquals(callerThread, loadThread.get())
        controller.destroy()
    }

    @Test
    fun onTileRequestFallsBackToEmptyWhenLoadThrows() {
        val controller = Robolectric.buildService(FakeTileService::class.java).create()
        val service = controller.get()
        service.loader = { error("disk read failed") }

        val tile =
            service
                .requestTile(RequestBuilders.TileRequest.Builder().build())
                .get(5, TimeUnit.SECONDS)

        assertEquals(MaTileService.RESOURCES_VERSION_NONE, tile.resourcesVersion)
        assertTrue(tile.toString().contains("—"))
        controller.destroy()
    }

    @Test
    fun onDestroyCancelsInFlightTileRequest() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val controller = Robolectric.buildService(FakeTileService::class.java).create()
        val service = controller.get()
        service.loader = {
            started.countDown()
            release.await(5, TimeUnit.SECONDS)
            TileSnapshot(appName = "Weather", primary = "72°")
        }

        val future = service.requestTile(RequestBuilders.TileRequest.Builder().build())
        assertTrue(started.await(5, TimeUnit.SECONDS))
        controller.destroy()
        release.countDown()

        assertFailsWith<CancellationException> {
            future.get(5, TimeUnit.SECONDS)
        }
    }

    @Test
    fun onTileResourcesRequestResolvesFromVersionWithoutCallingLoadSnapshot() {
        val loadCount = AtomicInteger(0)
        val controller = Robolectric.buildService(FakeTileService::class.java).create()
        val service = controller.get()
        service.loader = {
            loadCount.incrementAndGet()
            TileSnapshot(appName = "Weather", primary = "72°", iconResId = 111)
        }

        val res =
            service
                .requestResources(
                    RequestBuilders.ResourcesRequest
                        .Builder()
                        .setVersion("icon_999")
                        .build(),
                ).get(5, TimeUnit.SECONDS)

        assertEquals(0, loadCount.get())
        assertEquals("icon_999", res.version)
        assertEquals(999, res.idToImageMapping[TILE_ICON_RESOURCE_ID]?.androidResourceByResId?.resourceId)

        val emptyRes =
            service
                .requestResources(
                    RequestBuilders.ResourcesRequest
                        .Builder()
                        .setVersion(MaTileService.RESOURCES_VERSION_NONE)
                        .build(),
                ).get(5, TimeUnit.SECONDS)

        assertEquals(0, loadCount.get())
        assertTrue(emptyRes.idToImageMapping.isEmpty())
        controller.destroy()
    }

    class FakeTileService : MaTileService() {
        override val launchActivityName: String = "com.vayunmathur.test.MainActivity"

        @Volatile
        var loader: (Context) -> TileSnapshot = { previewSnapshot() }

        fun requestTile(requestParams: RequestBuilders.TileRequest) = onTileRequest(requestParams)

        fun requestResources(requestParams: RequestBuilders.ResourcesRequest) = onTileResourcesRequest(requestParams)

        override fun loadSnapshot(context: Context): TileSnapshot = loader(context)

        override fun previewSnapshot(): TileSnapshot = TileSnapshot(appName = "Test", primary = "OK")
    }
}
