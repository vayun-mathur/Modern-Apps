package com.vayunmathur.weather.network

import com.sun.net.httpserver.HttpServer
import com.vayunmathur.weather.domain.wx.WxGrid
import com.vayunmathur.weather.domain.wx.WxPack
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPInputStream

/**
 * [WxStatic] request behaviour against the fixture packs served by a fake
 * R2 (Range + If-Match + ETag, no network): the first bundle costs entry +
 * tile + the finished days + the geo block (header, entry, block); the same
 * run later costs nothing until `next_check`, then one entry GET; a new run
 * costs entry + tile; a run replaced between the two GETs is caught by
 * If-Match; an ocean tile is a clean [WxStatic.NotCovered] (the flagged
 * no-land-tile case) and is not re-checked for 6 h.
 */
class WxStaticTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val requests = Collections.synchronizedList(mutableListOf<String>())
    private val objects = HashMap<String, Pair<ByteArray, String>>() // key → (bytes, etag)

    private fun res(path: String): ByteArray? =
        javaClass.classLoader!!.getResourceAsStream("wx/$path")?.use { it.readBytes() }

    private fun gz(path: String): ByteArray = GZIPInputStream(res(path)!!.inputStream()).use { it.readBytes() }

    private val case = json.parseToJsonElement(res("cases.json")!!.decodeToString()).jsonArray[0].jsonObject
    private val lat = case["lat"]!!.jsonPrimitive.content.toDouble()
    private val lon = case["lon"]!!.jsonPrimitive.content.toDouble()
    private val now = case["now"]!!.jsonPrimitive.long

    @Before
    fun setUp() {
        WxStatic.resetForTest()
        WxStatic.baseOverride = "https://r2.test/wx/v1/"
        objects["run.wxp"] = gz("run.wxp.gz") to "\"run1\""
        objects["geo.wxp"] = gz("geo.wxp.gz") to "\"geo\""
        for (d in 20762..20769) objects["hist/$d.wxp"] = gz("hist/$d.wxp.gz") to "\"h$d\""
        WxStatic.fetcher = { url, headers ->
            val key = url.removePrefix("https://r2.test/wx/v1/")
            val obj = objects[key]
            val (a, b) = headers.getValue("Range").removePrefix("bytes=").split('-').map { it.toLong() }
            requests += "$key@$a"
            when {
                obj == null -> WxStatic.Resp(404, emptyMap(), ByteArray(0))
                headers["If-Match"]?.let { it != obj.second } == true -> WxStatic.Resp(412, emptyMap(), ByteArray(0))
                else -> WxStatic.Resp(206, mapOf("etag" to obj.second), obj.first.copyOfRange(a.toInt(), b.toInt() + 1))
            }
        }
    }

    @After
    fun tearDown() {
        WxStatic.resetForTest()
        WxStatic.baseOverride = null
    }

    private fun entryAt(): Long {
        val (ty, tx) = WxGrid.tileOf(lat, lon, WxPack.NY, WxPack.NX, WxPack.CELLS)
        return WxPack.runEntryOffset(ty, tx)
    }

    private fun entry(): WxPack.RunEntry {
        val at = entryAt().toInt()
        return WxPack.decodeRunEntry(objects.getValue("run.wxp").first.copyOfRange(at, at + WxPack.RUN_ENTRY_LEN))
    }

    /** A "new run": same tiles, the entry's gen bumped, a new ETag. */
    private fun publishNewRun(etag: String) {
        val b = objects.getValue("run.wxp").first.copyOf()
        b[entryAt().toInt()] = (b[entryAt().toInt()] + 1).toByte()
        objects["run.wxp"] = b to etag
    }

    @Test
    fun `a refresh is zero, one or two ranged GETs`() = runBlocking {
        val b = WxStatic.bundle(lat, lon, now)
        assertTrue(b.hourly != null && b.current != null)
        val e = entry()
        val days = WxGrid.histDaysNeeded(now, e.histToDay * 24L).toList()
        assertTrue("first fetch needs the finished days", days.size >= 7)
        val snap = synchronized(requests) { requests.toList() }
        assertEquals("run.wxp@${entryAt()}", snap.first())
        val expectedSet = (
            listOf("run.wxp@${entryAt()}", "run.wxp@${e.tile.off}") +
                days.map { d -> "hist/$d.wxp@${e.histSpan(d)!!.off}" } + listOf("geo.wxp@0")
            ).toSet()
        assertTrue("all core range requests issued: $snap", snap.containsAll(expectedSet))
        assertEquals("entry + tile + days + geo(header, entry, block)", 5 + days.size, snap.size)
        assertEquals("geo header + entry + block", 3, snap.count { it.startsWith("geo.wxp@") })
        val first = snap.size
        // Same run, an hour later: computed locally, zero requests.
        WxStatic.bundle(lat, lon, now + 3600)
        assertEquals(first, requests.size)
        // Past next_check, no new run: one entry GET.
        val t = maxOf(e.nextCheck, now) + 20 * 60
        WxStatic.bundle(lat, lon, t)
        assertEquals(listOf("run.wxp@${entryAt()}"), requests.drop(first))
        // A new run: entry + tile.
        publishNewRun("\"run2\"")
        WxStatic.bundle(lat, lon, t + ENTRY_MAX_AGE)
        assertEquals(listOf("run.wxp@${entryAt()}", "run.wxp@${e.tile.off}"), requests.drop(first + 1))
    }

    @Test
    fun `a run replaced between entry and tile is caught by If-Match`() = runBlocking {
        val real = WxStatic.fetcher
        var swapped = false
        WxStatic.fetcher = { url, headers ->
            val r = real(url, headers)
            if (!swapped && url.endsWith("run.wxp")) {
                swapped = true
                publishNewRun("\"run2\"") // lands right after the entry read
            }
            r
        }
        assertTrue(WxStatic.bundle(lat, lon, now).current != null)
        assertEquals("entry, tile (412), entry, tile", 4, requests.count { it.startsWith("run.wxp@") })
    }

    @Test
    fun `timezone current and map reads come from the packs`() = runBlocking {
        val b = WxStatic.bundle(lat, lon, now)
        val tz = WxStatic.timezoneAt(lat, lon, now)
        assertEquals(b.tz, tz.timezone)
        assertEquals(b.utcOffset, tz.utcOffsetSeconds)
        assertEquals(b.current!!.temp, WxStatic.currentTemperature(lat, lon, now)!!, 0.0)
        assertEquals(
            mapOf((lat to lon) to b.current!!.temp),
            WxStatic.currentTemperatures(listOf(lat to lon), now),
        )
        val meta = WxStatic.mapMetadata(lat, lon, now)!!
        assertEquals(b.run, meta.referenceTime)
        assertTrue(meta.validTimes.size > 24)
        assertTrue(meta.supports(com.vayunmathur.weather.domain.WeatherMetric.Temperature))
        val values = WxStatic.regionValues(
            "temperature_2m", meta.validTimes[meta.validTimes.size / 2],
            lon - 0.5, lat - 0.5, lon + 0.5, lat + 0.5, 8, 8, now,
        )!!
        assertTrue("some finite samples", values.any { it.isFinite() })
        assertTrue("some gaps stay NaN-transparent or finite, never invented", values.all { it.isNaN() || it.isFinite() })
    }

    @Test
    fun `manifest decodes generated_at and valid times`() = runBlocking {
        WxStatic.manifestFetcher = {
            """{"v":1,"run":"r1","gen":1794600000,"generated_at":1794600000,"next_check":1794607421,"icon_run":"2026-11-13T12:00:00Z","valid_times":["2026-11-13T12:00Z"],"variables":["temperature_2m"]}"""
        }
        val m = WxStatic.manifest(now)
        assertEquals(1794600000L, m.generatedAt)
        assertEquals(listOf("2026-11-13T12:00Z"), m.validTimes)
        assertEquals(1794600000L, WxStatic.generatedAtEpoch())
    }

    @Test
    fun `an ocean tile is NotCovered and not re-checked for hours`() = runBlocking {
        repeat(2) {
            try {
                WxStatic.bundle(-40.0, -130.0, now) // South Pacific: zero entry
                fail("expected NotCovered")
            } catch (_: WxStatic.NotCovered) {
            }
        }
        assertEquals(1, requests.count { it.startsWith("run.wxp@") })
    }

    @Test
    fun `bundle fetches tile history days and geo concurrently`() = runBlocking {
        val real = WxStatic.fetcher
        val entryReq = "run.wxp@${entryAt()}"
        val inFlight = AtomicInteger(0)
        val maxInFlight = AtomicInteger(0)
        val parallelReached = CompletableDeferred<Unit>()
        WxStatic.fetcher = { url, headers ->
            val key = url.removePrefix("https://r2.test/wx/v1/")
            val off = headers.getValue("Range").removePrefix("bytes=").substringBefore('-')
            if ("$key@$off" != entryReq) {
                val cur = inFlight.incrementAndGet()
                maxInFlight.accumulateAndGet(cur, ::maxOf)
                if (cur >= 3) parallelReached.complete(Unit)
                try {
                    withTimeout(5_000) { parallelReached.await() }
                    real(url, headers)
                } finally {
                    inFlight.decrementAndGet()
                }
            } else {
                real(url, headers)
            }
        }
        val b = WxStatic.bundle(lat, lon, now)
        assertTrue(b.current != null && b.hourly != null)
        assertTrue("expected >= 3 concurrent range fetches, got ${maxInFlight.get()}", maxInFlight.get() >= 3)
    }

    @Test
    fun `concurrent bundles for same point coalesce range fetches`() = runBlocking {
        val real = WxStatic.fetcher
        WxStatic.fetcher = { url, headers ->
            delay(20)
            real(url, headers)
        }
        val (a, b) = listOf(
            async { WxStatic.bundle(lat, lon, now) },
            async { WxStatic.bundle(lat, lon, now) },
        ).awaitAll()
        assertEquals(a.current!!.temp, b.current!!.temp, 0.0)
        val days = WxGrid.histDaysNeeded(now, entry().histToDay * 24L).toList()
        assertEquals("coalesced to single cold fetch", 5 + days.size, requests.size)
    }

    @Test
    fun `defaultFetcher uses NetworkClient execute with range and etag`() = runBlocking {
        val payload = "0123456789abcdef".encodeToByteArray()
        var seenRange: String? = null
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/pack.wxp") { ex ->
            seenRange = ex.requestHeaders.getFirst("Range")
            val slice = payload.copyOfRange(2, 6)
            ex.responseHeaders.add("ETag", "\"pooled-v1\"")
            ex.sendResponseHeaders(206, slice.size.toLong())
            ex.responseBody.use { it.write(slice) }
        }
        server.start()
        try {
            val url = "http://127.0.0.1:${server.address.port}/pack.wxp"
            val resp = WxStatic.defaultFetcher(url, mapOf("Range" to "bytes=2-5", "Accept-Encoding" to "identity"))
            assertEquals("bytes=2-5", seenRange)
            assertEquals(206, resp.status)
            assertEquals("\"pooled-v1\"", resp.headers["etag"])
            assertEquals("2345", resp.body.decodeToString())
        } finally {
            server.stop(0)
        }
    }

    private companion object {
        const val ENTRY_MAX_AGE = 12 * 3600L
    }
}
