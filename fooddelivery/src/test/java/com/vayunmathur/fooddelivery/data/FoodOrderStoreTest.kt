package com.vayunmathur.fooddelivery.data

import android.app.Application
import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.fooddelivery.network.FoodCheckoutLineItem
import com.vayunmathur.fooddelivery.network.FoodCheckoutSession
import com.vayunmathur.fooddelivery.network.FoodDish
import com.vayunmathur.fooddelivery.network.FoodOrderStatus
import com.vayunmathur.fooddelivery.network.FoodOrderStatusItem
import com.vayunmathur.fooddelivery.network.FoodTotalLine
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val FIXED_TIME_1 = 1_798_783_811_000L
private const val FIXED_TIME_2 = 1_798_784_111_000L

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class FoodOrderStoreTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private val sampleSession =
        FoodCheckoutSession(
            sessionId = "sess-101",
            status = "requires_escalation",
            establishmentId = "est-taco",
            establishmentName = "Taqueria del Sol",
            fulfillmentMode = "delivery",
            continueUrl = "https://checkout.example.com/sess-101",
            lineItems =
                listOf(
                    FoodCheckoutLineItem(
                        dishId = "taco-1",
                        title = "Carnitas taco",
                        quantity = 2,
                        unitPriceCents = 495L,
                        totalCents = 990L,
                    ),
                ),
            totals =
                listOf(
                    FoodTotalLine(type = "subtotal", displayText = "Subtotal", amountCents = 990L),
                    FoodTotalLine(type = "total", displayText = "Total", amountCents = 1_389L),
                ),
        )

    private val sampleLiveStatus =
        FoodOrderStatus(
            orderId = "ord-55",
            label = "Order #55",
            status = "out_for_delivery",
            establishmentName = "Taqueria del Sol",
            fulfillmentMode = "delivery",
            eta = "12 min",
            totalCents = 1_389L,
            items = listOf(FoodOrderStatusItem("Carnitas taco", 2)),
            trackingUrl = "https://track.example.com/ord-55",
        )

    @Before
    fun cleanStores() =
        runBlocking {
            OrderStore.clear(ctx)
            CartStore.saveNow(ctx, emptyList())
            AddressStore.getAll(ctx).forEach { AddressStore.delete(ctx, it.id) }
        }

    @Test
    fun recordsSessionAppliesLiveStatusAndSupportsRemoval() {
        runBlocking {
            val recorded = OrderStore.recordSession(ctx, sampleSession, nowMs = FIXED_TIME_1)
            assertEquals("sess-101", recorded.sessionId)
            assertEquals(1_389L, recorded.totalCents)
            assertTrue(recorded.isPendingCheckout)
            assertFalse(recorded.isTerminal)

            val updated = OrderStore.applyStatus(ctx, "sess-101", sampleLiveStatus, nowMs = FIXED_TIME_2)
            assertNotNull(updated)
            assertEquals("ord-55", updated.orderId)
            assertEquals(OrderStage.OUT_FOR_DELIVERY, updated.stage)
            assertEquals("https://track.example.com/ord-55", updated.trackingUrl)
            assertEquals("https://checkout.example.com/sess-101", updated.continueUrl)
            assertEquals(FIXED_TIME_1, updated.createdAtMs)
            assertEquals(FIXED_TIME_2, updated.updatedAtMs)
            assertEquals(updated, OrderStore.getBySessionId(ctx, "sess-101"))

            OrderStore.remove(ctx, "sess-101")
            assertNull(OrderStore.getBySessionId(ctx, "sess-101"))
            assertTrue(OrderStore.getAll(ctx).isEmpty())
        }
    }

    @Test
    fun recoversGracefullyFromCorruptOrderAndCartPreferences() {
        runBlocking {
            FoodPrefs.orders(ctx).edit { putString("food_orders_v1", "{corrupt json") }
            assertTrue(OrderStore.getAll(ctx).isEmpty())

            FoodPrefs.cart(ctx).edit { putInt("cart_items_v3", 42) }
            assertTrue(CartStore.getAll(ctx).isEmpty())
        }
    }

    @Test
    fun persistsCartAndAddressesRoundTrip() {
        runBlocking {
            val addr =
                SavedAddress(
                    id = "addr-1",
                    label = "Home",
                    addressStreet = "742 Valencia St",
                    addressCity = "San Francisco",
                    addressState = "CA",
                    addressZip = "94110",
                    isDefault = true,
                )
            AddressStore.save(ctx, addr)
            assertEquals("742 Valencia St, San Francisco, CA 94110", AddressStore.getDefault(ctx)?.searchLocation)

            val line =
                CartItem(
                    dish = FoodDish(id = "d1", title = "Taco", priceCents = 495L),
                    quantity = 2,
                    selectedModifiers = listOf(SelectedModifier("g1", "o1", "Guac", 225L)),
                    establishmentId = "est-1",
                    establishmentName = "Taqueria",
                    note = "No onions",
                    lineId = "line-1",
                )
            CartStore.saveNow(ctx, listOf(line))
            val restored = CartStore.getAll(ctx).single()
            assertEquals("No onions", restored.note)
            assertEquals(1_440L, restored.lineTotalCents)
        }
    }
}
