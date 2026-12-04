package com.vayunmathur.maps.platform

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.library.map.MapBody
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Every non-Earth body loads its bundled raster set with the dimensions and
 * DEM/ring parameters its asset sidecars document. Earth has no raster set.
 */
@RunWith(AndroidJUnit4::class)
class BodyAssetLoaderTest {

    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()

    @Test
    fun `earth has no raster set`() = runBlocking {
        assertNull(BodyAssetLoader.load(app, MapBody.Earth))
    }

    @Test
    fun `rocky bodies load colour plus packed dem at moon resolution`() = runBlocking {
        for (body in listOf(MapBody.Moon, MapBody.Mercury, MapBody.Mars)) {
            val textures = BodyAssetLoader.load(app, body)
            assertNotNull(textures, "$body")
            assertEquals(4096, textures.width, "$body colour width")
            assertEquals(2048, textures.height, "$body colour height")
            assertEquals(4096 * 2048 * 4, textures.colorRgba.size, "$body colour bytes")
            assertEquals(2048, textures.demWidth, "$body dem width")
            assertEquals(1024, textures.demHeight, "$body dem height")
            assertEquals(2048 * 1024 * 2, textures.demRg.size, "$body dem bytes")
            assertTrue(textures.hasDem, "$body has DEM")
            assertEquals(0f, textures.ringOuter, "$body has no rings")
        }
    }

    @Test
    fun `gas and ice giants load colour only`() = runBlocking {
        for (body in listOf(MapBody.Venus, MapBody.Jupiter, MapBody.Uranus, MapBody.Neptune)) {
            val textures = BodyAssetLoader.load(app, body)
            assertNotNull(textures, "$body")
            assertEquals(2048, textures.width, "$body colour width")
            assertEquals(1024, textures.height, "$body colour height")
            assertEquals(2048 * 1024 * 4, textures.colorRgba.size, "$body colour bytes")
            assertTrue(!textures.hasDem, "$body has no DEM")
        }
        val saturn = BodyAssetLoader.load(app, MapBody.Saturn)
        assertNotNull(saturn)
        assertEquals(2048, saturn.width)
        assertTrue(!saturn.hasDem)
    }

    @Test
    fun `outer planets carry ring strips inside out`() = runBlocking {
        val saturn = BodyAssetLoader.load(app, MapBody.Saturn)
        assertNotNull(saturn)
        assertEquals(1024, saturn.ringWidth)
        assertEquals(1024 * 4, saturn.ringRgba?.size)
        assertTrue(saturn.ringInner in 1.1f..1.4f)
        assertTrue(saturn.ringOuter > saturn.ringInner)
        assertTrue(saturn.ringOpacity >= 0.9f)
        for (body in listOf(MapBody.Uranus, MapBody.Neptune)) {
            val textures = BodyAssetLoader.load(app, body)
            assertNotNull(textures, "$body")
            assertEquals(1024 * 4, textures.ringRgba?.size, "$body ring bytes")
            assertTrue(textures.ringOuter > textures.ringInner, "$body ring order")
            assertTrue(textures.ringOpacity in 0.2f..0.7f, "$body rings are faint")
        }
    }

    @Test
    fun `dem packing parameters round trip metres`() {
        for (body in listOf(MapBody.Moon, MapBody.Mercury, MapBody.Mars)) {
            val spec = BodyAssetLoader.specFor(body)
            assertNotNull(spec)
            assertEquals(1234f, spec.demMetres(spec.demPacked(1234f)), "$body dem round trip")
            assertEquals(-5000f, spec.demMetres(spec.demPacked(-5000f)), "$body dem negative")
        }
    }
}
