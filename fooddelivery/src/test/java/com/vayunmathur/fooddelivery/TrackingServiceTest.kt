package com.vayunmathur.fooddelivery

import android.app.Application
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.fooddelivery.network.FoodBackend
import com.vayunmathur.fooddelivery.network.FoodBackendException
import com.vayunmathur.fooddelivery.network.FoodCheckoutSession
import com.vayunmathur.fooddelivery.network.FoodCheckoutSessionRequest
import com.vayunmathur.fooddelivery.network.FoodDishModifiersResponse
import com.vayunmathur.fooddelivery.network.FoodError
import com.vayunmathur.fooddelivery.network.FoodEstablishmentMenuResponse
import com.vayunmathur.fooddelivery.network.FoodOrderStatus
import com.vayunmathur.fooddelivery.network.FoodSearchRequest
import com.vayunmathur.fooddelivery.network.FoodSearchResponse
import com.vayunmathur.fooddelivery.network.foodBackendForTest
import com.vayunmathur.fooddelivery.notifications.OrderTrackingService
import com.vayunmathur.fooddelivery.platform.AppInit
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class TrackingServiceTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        OrderTrackingService.pollIntervalMs = 50L
        OrderTrackingService.terminalLingerMs = 10L
        AppInit.start(ctx)
    }

    @After
    fun tearDown() {
        foodBackendForTest = null
        OrderTrackingService.pollIntervalMs = 15_000L
        OrderTrackingService.terminalLingerMs = 5_000L
    }

    private fun statusBackend(result: Result<FoodOrderStatus>): FoodBackend =
        object : FoodBackend {
            override suspend fun search(request: FoodSearchRequest): Result<FoodSearchResponse> =
                Result.failure(UnsupportedOperationException())

            override suspend fun getEstablishment(id: String): Result<FoodEstablishmentMenuResponse> =
                Result.failure(UnsupportedOperationException())

            override suspend fun getDishModifiers(
                establishmentId: String,
                dishId: String,
            ): Result<FoodDishModifiersResponse> = Result.failure(UnsupportedOperationException())

            override suspend fun createCheckoutSession(
                request: FoodCheckoutSessionRequest,
            ): Result<FoodCheckoutSession> = Result.failure(UnsupportedOperationException())

            override suspend fun getOrderStatus(sessionId: String): Result<FoodOrderStatus> = result
        }

    @Test
    fun servicePollsDeliveredOrderAndStops() {
        foodBackendForTest =
            statusBackend(
                Result.success(
                    FoodOrderStatus(
                        orderId = "ord-9",
                        status = "delivered",
                        establishmentName = "Taqueria del Sol",
                        fulfillmentMode = "delivery",
                        totalCents = 1_500L,
                    ),
                ),
            )
        val intent =
            Intent(
                ctx,
                OrderTrackingService::class.java,
            ).putExtra(OrderTrackingService.EXTRA_SESSION_ID, "sess-9")
        val controller = Robolectric.buildService(OrderTrackingService::class.java, intent).create()
        val service = controller.get()
        assertEquals(Service.START_REDELIVER_INTENT, service.onStartCommand(intent, 0, 1))
        assertEquals(null, service.onBind(null))
        val bad = Intent(ctx, OrderTrackingService::class.java)
        assertEquals(Service.START_NOT_STICKY, service.onStartCommand(bad, 0, 2))
        var stopped = false
        repeat(100) {
            shadowOf(Looper.getMainLooper()).idle()
            if (shadowOf(service).isStoppedBySelf) {
                stopped = true
                return@repeat
            }
            Thread.sleep(50)
        }
        assertTrue(stopped, "service never stopped itself for a delivered order")
        OrderTrackingService.stop(ctx)
        controller.destroy()
    }

    @Test
    fun serviceStopsWhenOrderReturns404() {
        foodBackendForTest = statusBackend(Result.failure(FoodBackendException(FoodError.Http(404, "Not found"))))
        val intent =
            Intent(
                ctx,
                OrderTrackingService::class.java,
            ).putExtra(OrderTrackingService.EXTRA_SESSION_ID, "sess-404")
        val controller = Robolectric.buildService(OrderTrackingService::class.java, intent).create()
        val service = controller.get()
        service.onStartCommand(intent, 0, 1)
        var stopped = false
        repeat(100) {
            shadowOf(Looper.getMainLooper()).idle()
            if (shadowOf(service).isStoppedBySelf) {
                stopped = true
                return@repeat
            }
            Thread.sleep(50)
        }
        assertTrue(stopped, "service never stopped itself for a 404 order")
        controller.destroy()
    }
}
