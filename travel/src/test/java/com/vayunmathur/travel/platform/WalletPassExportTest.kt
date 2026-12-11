package com.vayunmathur.travel.platform

import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.travel.data.BookedTrip
import com.vayunmathur.travel.data.TRIP_STATUS_CONFIRMED
import com.vayunmathur.travel.data.TRIP_STATUS_PENDING_PAYMENT
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Unit tests for [exportWalletPass]: eligibility gate, cache path scoping, and safe intent launch. */
@RunWith(RobolectricTestRunner::class)
class WalletPassExportTest {
    private val ctx: Application get() = ApplicationProvider.getApplicationContext()

    @Test
    fun pendingTrip_isNotEligible() =
        runBlocking {
            val trip =
                BookedTrip(
                    orderId = "ord_pending",
                    bookingReference = "ABC123",
                    route = "SFO → JFK",
                    departDate = "2026-07-01",
                    amount = "300.00",
                    currency = "USD",
                    status = TRIP_STATUS_PENDING_PAYMENT,
                )
            assertEquals(WalletPassResult.NOT_ELIGIBLE, exportWalletPass(ctx, trip))
        }

    @Test
    fun confirmedTrip_writesPkpassUnderCachePkpassDir() =
        runBlocking {
            val trip =
                BookedTrip(
                    orderId = "ord_confirmed",
                    bookingReference = "XYZ789",
                    route = "SFO → JFK",
                    departDate = "2026-07-01",
                    amount = "300.00",
                    currency = "USD",
                    status = TRIP_STATUS_CONFIRMED,
                )
            val result = exportWalletPass(ctx, trip)
            assertTrue(
                result == WalletPassResult.OPENED || result == WalletPassResult.SHARED,
                "Expected OPENED or SHARED, got $result",
            )
            val passFile = File(File(ctx.cacheDir, "pkpass"), "XYZ789.pkpass")
            assertTrue(passFile.exists() && passFile.length() > 0L, "Expected non-empty .pkpass in cacheDir/pkpass")
            val started: Intent? = Shadows.shadowOf(ctx).nextStartedActivity
            assertTrue(started != null, "Expected an activity intent to be launched")
        }
}
