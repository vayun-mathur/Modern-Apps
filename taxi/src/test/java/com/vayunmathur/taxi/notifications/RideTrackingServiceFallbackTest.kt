package com.vayunmathur.taxi.notifications

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.taxi.data.ActiveRide
import com.vayunmathur.taxi.data.RideStatus
import com.vayunmathur.taxi.data.RideStatusResult
import com.vayunmathur.taxi.data.lyft.FakeTokenSealer
import com.vayunmathur.taxi.data.lyft.LyftTokenStore
import com.vayunmathur.taxi.network.TaxiPass3FakeHttp
import com.vayunmathur.taxi.network.lyft.LyftToken
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Regression: the foreground tracking service fell back to a by-id read when the
 * active-ride endpoint reported no ride, and ended itself on *any* non-Active
 * by-id result — including a transient [RideStatusResult.Failed] (HTTP 500).
 * The tracking screen's identical fallback was fixed to keep polling on Failed;
 * the service, which is the only tracker once the app is backgrounded, was not.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RideTrackingServiceFallbackTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val http = TaxiPass3FakeHttp()

    private fun ride(status: RideStatus = RideStatus.APPROACHING) = ActiveRide(
        rideId = "r1",
        status = status,
        statusRaw = status.wire,
        driver = null,
        vehicle = null,
        driverLocation = null,
        stops = emptyList(),
        raw = "",
    )

    @Test
    fun byIdFallbackFailedKeepsTracking() {
        val fallback = byIdFallback(RideStatusResult.Failed("Lyft returned HTTP 500: kaput"))
        assertFalse(fallback.ended)
        assertNull(fallback.ride)
        assertEquals("Lyft returned HTTP 500: kaput", fallback.failureMessage)
    }

    @Test
    fun byIdFallbackNoneAndUnsupportedEndTracking() {
        assertTrue(byIdFallback(RideStatusResult.None).ended)
        assertNull(byIdFallback(RideStatusResult.None).ride)
        assertTrue(byIdFallback(RideStatusResult.Unsupported).ended)
        assertNull(byIdFallback(RideStatusResult.Unsupported).ride)
    }

    @Test
    fun byIdFallbackActiveReturnsRideWithoutEnding() {
        val active = ride()
        val fallback = byIdFallback(RideStatusResult.Active(active))
        assertFalse(fallback.ended)
        assertSame(active, fallback.ride)
        assertNull(fallback.failureMessage)
        // A terminal ride is returned the same way: the poll loop's own
        // isTerminal check (with its linger) owns stopping for it.
        val terminal = ride(RideStatus.COMPLETED)
        assertSame(terminal, byIdFallback(RideStatusResult.Active(terminal)).ride)
    }

    @BeforeTest
    fun setUp() {
        LyftTokenStore.sealerForTest = FakeTokenSealer()
        http.install()
        runBlocking {
            LyftTokenStore(context).save(
                LyftToken(accessToken = "access-tok", refreshToken = "rt", expiresIn = 3600),
            )
        }
    }

    @AfterTest
    fun tearDown() {
        http.uninstall()
        runBlocking { LyftTokenStore(context).clear() }
        LyftTokenStore.sealerForTest = null
    }

    private fun rideJson(status: String): String =
        """{"ride":{"ride_id":"r1","status":"$status",
          "driver":{"first_name":"Jo","last_name":"Smith"},
          "location":{"lat":37.7,"lng":-122.4}}}"""

    @Test
    fun serviceRecoversAfterTransientByIdFailure() {
        // Exact failing state: active-ride 404s (ride not surfaced yet), the
        // first by-id read 500s transiently, the next succeeds. Before the
        // fix the service finished on the 500 and never made the second call.
        http.on("/v1/activeride") { http.raw(404, "none", "text/plain", it.url) }
        val attempts = AtomicInteger()
        http.on("/v1/rides/") {
            if (attempts.incrementAndGet() <= 1) {
                http.raw(500, "kaput", "text/plain", it.url)
            } else {
                http.raw(200, rideJson("approaching"), url = it.url)
            }
        }
        val controller = Robolectric.buildService(RideTrackingService::class.java)
        try {
            val service = controller.create().get()
            service.onStartCommand(
                Intent(context, RideTrackingService::class.java).putExtra("ride_id", "r1"),
                0,
                1,
            )
            // Deadline-polling for the service's real 5s poll cadence.
            val deadline = System.currentTimeMillis() + 15_000
            while (http.callsTo("/v1/rides/").size < 2 && System.currentTimeMillis() < deadline) {
                Thread.sleep(50)
            }
            assertTrue(
                http.callsTo("/v1/rides/").size >= 2,
                "transient by-id 500 ended background tracking after " +
                    "${http.callsTo("/v1/rides/").size} by-id call(s)",
            )
        } finally {
            controller.destroy()
        }
    }
}
