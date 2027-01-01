package com.vayunmathur.maps.platform

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.library.map.MapBody
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.DeflaterOutputStream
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

    @Test
    fun `rocky dems decode bit-for-bit losslessly`() = runBlocking {
        val expectedSha256 = mapOf(
            MapBody.Mercury to "f15b83fc6bbc4fbf057fe8d49675cf5c20bab8b7180872f578e17dd6815e088a",
            MapBody.Moon to "9c610d5a6c0fca07123292281843d4186411c09e6ff26412f6d88af06af4d90a",
            MapBody.Mars to "a615e3f92650cd1dd8d581441569a42b7af7cd88a4ba131c0b18dd1caa82bc57",
        )
        for ((body, expected) in expectedSha256) {
            val textures = BodyAssetLoader.load(app, body)
            assertNotNull(textures, "$body")
            val digest = MessageDigest.getInstance("SHA-256").digest(textures.demRg)
            val hex = digest.joinToString("") { "%02x".format(it) }
            assertEquals(expected, hex, "$body DEM SHA-256 mismatch")
        }
    }

    @Test
    fun `decoded jpeg colour textures keep rgba channel order and full opacity`() = runBlocking {
        val mars = BodyAssetLoader.load(app, MapBody.Mars)
        assertNotNull(mars)
        val (marsR, _, marsB, marsA) = meanRgba(mars.colorRgba)
        assertTrue(marsR > marsB + 20.0, "Mars must be red-dominant (R=$marsR, B=$marsB)")
        assertEquals(255.0, marsA, "Mars alpha must be opaque")

        val neptune = BodyAssetLoader.load(app, MapBody.Neptune)
        assertNotNull(neptune)
        val (nepR, _, nepB, nepA) = meanRgba(neptune.colorRgba)
        assertTrue(nepB > nepR + 60.0, "Neptune must be blue-dominant (R=$nepR, B=$nepB)")
        assertEquals(255.0, nepA, "Neptune alpha must be opaque")
    }

    @Test
    fun `dem decoder rejects truncated and overlong streams`() {
        fun zlibOf(bytes: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            DeflaterOutputStream(out).use { it.write(bytes) }
            return out.toByteArray()
        }
        assertNull(BodyAssetLoader.decodeDemRgz(ByteArrayInputStream(zlibOf(ByteArray(6))), 2, 2))
        assertNull(BodyAssetLoader.decodeDemRgz(ByteArrayInputStream(zlibOf(ByteArray(10))), 2, 2))
        assertNotNull(BodyAssetLoader.decodeDemRgz(ByteArrayInputStream(zlibOf(ByteArray(8))), 2, 2))
    }

    private fun meanRgba(rgba: ByteArray): DoubleArray {
        val pixels = rgba.size / 4
        var r = 0L
        var g = 0L
        var b = 0L
        var a = 0L
        var i = 0
        while (i < rgba.size) {
            r += rgba[i].toInt() and 0xFF
            g += rgba[i + 1].toInt() and 0xFF
            b += rgba[i + 2].toInt() and 0xFF
            a += rgba[i + 3].toInt() and 0xFF
            i += 4
        }
        return doubleArrayOf(
            r.toDouble() / pixels,
            g.toDouble() / pixels,
            b.toDouble() / pixels,
            a.toDouble() / pixels,
        )
    }
}
