package com.vayunmathur.fooddelivery

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.fooddelivery.data.CartItem
import com.vayunmathur.fooddelivery.intents.OrderLookupIntent
import com.vayunmathur.fooddelivery.notifications.OrderLiveUpdate
import com.vayunmathur.fooddelivery.ui.FoodDeliveryE2eFixtures
import com.vayunmathur.fooddelivery.ui.FoodDeliveryE2eHarness
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Device E2E pass for exported intents, deep links (`fooddelivery://restaurant`,
 * `fooddelivery://checkout`, email verification links, and tracking extras), and
 * OrderTracking screen states — 100% offline via [FoodDeliveryE2eHarness].
 */
@RunWith(AndroidJUnit4::class)
class FoodDeliveryDeviceTest {
    private val harness = FoodDeliveryE2eHarness()

    @Before
    fun setUp() {
        harness.setUp()
    }

    @After
    fun tearDown() {
        harness.tearDown()
    }

    @Test
    fun trackingExtraOpensDeliveredOrderWithNoLocationFallback() {
        val intent =
            Intent(harness.context, MainActivity::class.java)
                .putExtra(OrderLiveUpdate.EXTRA_TRACK_ORDER_ID, FoodDeliveryE2eFixtures.deliveredOrder.id)
        val device = harness.launchIntent(intent)
        harness.waitText("Burger Barn")
        harness.waitText("Delivered")
        harness.waitText("Location unavailable")
        assertEquals(harness.packageName, device.currentPackageName)
    }

    @Test
    fun trackingWithCoordinatesComposesMapCourierAndEta() {
        val intent =
            Intent(harness.context, MainActivity::class.java)
                .putExtra(OrderLiveUpdate.EXTRA_TRACK_ORDER_ID, FoodDeliveryE2eFixtures.activeDeliveryOrder.id)
        val device = harness.launchIntent(intent)
        harness.waitText("Burger Barn")
        harness.waitText("Driving to you")
        harness.waitText("Arriving any moment")
        harness.waitTextContains("mi away")
        harness.waitText("Your courier")
        harness.waitText("Alex Courier")
        harness.waitText("Call")
        harness.scrollToText("Live courier map")
        assertNull(
            "map fallback should not appear when coordinates are present",
            device.findObject(
                androidx.test.uiautomator.By
                    .text("Location unavailable"),
            ),
        )
        assertEquals(harness.packageName, device.currentPackageName)
    }

    @Test
    fun trackingArrivingSoonAndMissingOrderStates() {
        harness.backend.orders.add(FoodDeliveryE2eFixtures.arrivingOrder)
        val arrivingIntent =
            Intent(harness.context, MainActivity::class.java)
                .putExtra(OrderLiveUpdate.EXTRA_TRACK_ORDER_ID, FoodDeliveryE2eFixtures.arrivingOrder.id)
        val device = harness.launchIntent(arrivingIntent)
        harness.waitText("Arriving Soon")
        harness.waitTextContains("About ")
        harness.waitText("Jordan")

        val missingIntent =
            Intent(harness.context, MainActivity::class.java)
                .putExtra(OrderLiveUpdate.EXTRA_TRACK_ORDER_ID, 9999)
        harness.launchIntent(missingIntent)
        harness.waitText("Order not found")
        assertEquals(harness.packageName, device.currentPackageName)
    }

    @Test
    fun emailVerificationDeepLinksCoverSuccessErrorRetryCloseAndMalformed() {
        // Storefront-scheme success + Done returns to Home.
        val device =
            harness.launchDeepLink(
                "com.deliverycollective.storefront://email-verification/cust-1/tok-1",
            )
        harness.waitText("Email verification")
        harness.waitText("Email verified")
        harness.clickText("Done")
        harness.waitText(FoodDeliveryE2eHarness.HOME_TAB)

        // HTTPS form: first attempt fails -> Retry succeeds.
        harness.backend.emailVerifyFailuresRemaining = 1
        harness.launchDeepLink("https://withbites.com/email-verification/cust-2/tok-2")
        harness.waitText("Email verification failed")
        harness.waitText("Link expired or used; request a new email.")
        harness.clickText("Retry")
        harness.waitText("Email verified")
        harness.clickText("Done")
        harness.waitText(FoodDeliveryE2eHarness.HOME_TAB)

        // HTTPS form: failure -> Close returns to Home.
        harness.backend.emailVerifyFailuresRemaining = 2
        harness.launchDeepLink("https://withbites.com/email-verification/cust-3/tok-3")
        harness.waitText("Email verification failed")
        harness.clickText("Close")
        harness.waitText(FoodDeliveryE2eHarness.HOME_TAB)

        // Malformed link (invalid segment characters) falls back to normal Home.
        harness.launchDeepLink("com.deliverycollective.storefront://email-verification/bad%20id/tok")
        harness.waitText(FoodDeliveryE2eHarness.HOME_TAB)
        assertEquals(harness.packageName, device.currentPackageName)
    }

    @Test
    fun checkoutAndMalformedRestaurantDeepLinksRouteCorrectly() {
        harness.seedAddresses(FoodDeliveryE2eFixtures.homeAddress)
        harness.seedCart(
            CartItem(
                menuItem = FoodDeliveryE2eFixtures.simpleFries,
                quantity = 1,
                merchantId = 1,
                merchantName = "Burger Barn",
                lineId = "dl-checkout-line-1",
            ),
        )
        val device = harness.launchDeepLink("fooddelivery://checkout")
        harness.waitText("Checkout")
        harness.waitText("Order Summary")
        harness.waitText("1x Fries")

        // Malformed restaurant id must not crash and lands on normal Home.
        harness.launchDeepLink("fooddelivery://restaurant/not-an-id")
        harness.waitText(FoodDeliveryE2eHarness.HOME_TAB)
        assertEquals(harness.packageName, device.currentPackageName)
    }

    @Test
    fun orderLookupIntentMatchesNearbyRestaurant() {
        fun lookup(
            name: String,
            lat: Double,
            lng: Double,
        ): Pair<Int, Bundle?> {
            val latch = CountDownLatch(1)
            var code = Int.MIN_VALUE
            var data: Bundle? = null
            val receiver =
                object : ResultReceiver(Handler(Looper.getMainLooper())) {
                    override fun onReceiveResult(
                        resultCode: Int,
                        resultData: Bundle?,
                    ) {
                        code = resultCode
                        data = resultData
                        latch.countDown()
                    }
                }
            val intent =
                Intent(harness.context, OrderLookupIntent::class.java)
                    .putExtra("DATA", """{"name":"$name","lat":$lat,"lng":$lng}""")
                    .putExtra("RECEIVER", receiver)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            harness.context.startActivity(intent)
            assertTrue("lookup never answered", latch.await(20, TimeUnit.SECONDS))
            return code to data
        }

        val (code, data) = lookup("Burger Barn", 37.5, -122.3)
        assertEquals(Activity.RESULT_OK, code)
        val response = data!!.getString("RESPONSE_DATA")!!
        assertTrue("expected an orderable match: $response", response.contains("\"available\":true"))
        assertTrue(response.contains("fooddelivery://restaurant/1"))

        val (code2, data2) = lookup("Nonexistent Place", 0.0, 0.0)
        assertEquals(Activity.RESULT_OK, code2)
        assertTrue(data2!!.getString("RESPONSE_DATA")!!.contains("\"available\":false"))
    }
}
