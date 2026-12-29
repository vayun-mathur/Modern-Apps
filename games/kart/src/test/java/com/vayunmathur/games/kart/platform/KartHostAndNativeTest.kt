package com.vayunmathur.games.kart.platform

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.games.kart.util.KartNative
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class KartHostAndNativeTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    @Test fun hostLifecycleWithPairingStore() =
        runBlocking {
            val pairing = KartPairingStore(ctx)
            val host = KartHost(ctx, publicBundle = { null }, unsealSecret = { null }, pairingStore = pairing)
            assertEquals("kart", host.lobby.value.gameId)
            assertTrue(
                host.lobby.value.slots
                    .isEmpty(),
            )
            assertTrue(host.inputs.value.isEmpty())
            assertNull(host.host)
            host.start()
            // Idempotent: a second start is a no-op, not a second lobby.
            host.start()
            assertNotNull(host.host)
            assertEquals("kart", host.lobby.value.gameId)
            host.stop()
        }

    @Test fun hostLifecycleWithLegacyPrefsFallback() =
        runBlocking {
            val host = KartHost(ctx, publicBundle = { byteArrayOf(1) }, unsealSecret = { byteArrayOf(2) })
            host.start()
            assertNotNull(host.host)
            // Give the IO accept loop a moment to bind and advertise before teardown.
            Thread.sleep(300)
            assertEquals("kart", host.lobby.value.gameId)
            host.stop()
            // A fresh host over the same prefs reuses the minted legacy host id path without error.
            val host2 = KartHost(ctx, publicBundle = { null }, unsealSecret = { null })
            host2.start()
            assertNotNull(host2.host)
            host2.stop()
        }

    @Test fun nativeBridgeCallsAreSafe() {
        // On host JVM tests the Rust engine may be present; on Robolectric it may not.
        // Either way every guarded call must return normally and standings must be JSON-shaped.
        KartNative.startRace(listOf("p1", "p2"))
        KartNative.onDriveInput(0, 1f, 0.5f, 0f)
        KartNative.setDrift(0, true)
        KartNative.useItem(0)
        KartNative.surfaceChanged(320, 240)
        // Bundled Theme #3 GLB asset loader & invalid-byte registration stay completely safe.
        val bundledFiles =
            ctx.assets
                .list(KartAssets.MODELS_DIR)
                .orEmpty()
                .toSet()
        val expectedModels =
            listOf(
                "kado.glb",
                "kart_classic.glb",
                "std_item_box.glb",
                "std_coin.glb",
                "std_boost_pad.glb",
            )
        for (expected in expectedModels) {
            assertTrue(expected in bundledFiles, "missing bundled asset models/$expected in $bundledFiles")
        }
        KartAssets.resetForTest()
        val loadedCount = KartAssets.loadBundledModels(ctx.assets)
        if (KartNative.isAvailable) {
            assertTrue(loadedCount >= 5, "expected bundled Theme #3 models to register, got $loadedCount")
        } else {
            assertEquals(0, loadedCount)
        }
        assertEquals(false, KartNative.registerGlbAsset("bad.glb", byteArrayOf(1, 2, 3)))
        val standings = KartNative.getStandingsJson()
        assertTrue(standings.startsWith("[") && standings.endsWith("]"), standings)
        KartNative.surfaceDestroyed()
        KartNative.onDestroy()
    }

    @Test fun hiddenPlacementZoneTelemetryParsesPerPlayer() {
        val row1 =
            """{"player":"p1","lap":2,"progress":0.92,"place":1,"human":true,"finished":false,"placement_hidden":true}"""
        val row2 =
            """{"player":"p2","lap":1,"progress":0.95,"place":2,"human":true,"finished":false,"placement_hidden":false}"""
        val row3 =
            """{"player":"p3","lap":3,"progress":0.01,"place":3,"human":true,"finished":true,"placement_hidden":true}"""
        val parsed = parseNativeStandings("[$row1,$row2,$row3]")
        assertEquals(3, parsed.size)
        assertEquals(true, parsed[0].placementHidden)
        assertEquals(false, parsed[1].placementHidden)
        val track =
            com.vayunmathur.games.kart.domain.KartRules
                .courseById(0)
        val hud = buildNativeTelemetry(parsed, "p1", track, 90_000L)
        assertEquals(true, hud.placementHidden)
        val quads = buildNativeHumanQuads(parsed, listOf("p1", "p2", "p3"), emptyMap(), 3)
        assertEquals(true, quads[0].placementHidden)
        assertEquals(false, quads[1].placementHidden)
        assertEquals(false, quads[2].placementHidden)
    }
}
