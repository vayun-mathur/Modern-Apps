package com.vayunmathur.shop.data

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import com.vayunmathur.shop.R
import com.vayunmathur.shop.Route
import com.vayunmathur.shop.domain.ManualShipmentStatus
import com.vayunmathur.shop.domain.OrderTrackingUpdates
import com.vayunmathur.shop.domain.ShipmentCarrier
import com.vayunmathur.shop.platform.AppInit
import com.vayunmathur.shop.platform.ShopViewModel
import com.vayunmathur.shop.platform.trackingStatusRes
import com.vayunmathur.shop.ui.OrdersScreen
import com.vayunmathur.shop.ui.dialogs.TrackShipmentDialog
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val FIXED_SHOP_TIME_MS = 1_760_000_000_000L
private const val FIXED_MANUAL_TIME_MS = 1_760_000_200_000L

@RunWith(RobolectricTestRunner::class)
class ManualShipmentStoreTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    @BeforeTest
    fun setUp() {
        runCatching { WorkManager.initialize(context, Configuration.Builder().build()) }
        AppInit.start(context)
        context
            .getSharedPreferences("shop_orders", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    private fun await(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition() && System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        assertTrue(condition(), "condition not met")
    }

    @Test
    fun orderStore_decodesLegacyShopOrdersAndPersistsManualShipmentsAlongside() =
        runBlocking {
            val legacyJson =
                """
                [
                  {
                    "checkoutId":"chk-legacy-1",
                    "placedAtMs":$FIXED_SHOP_TIME_MS,
                    "total":{"amount":12000,"currency":"USD"},
                    "itemCount":2,
                    "continueUrl":"https://cool.example/orders/1",
                    "status":"completed",
                    "platformId":"shopify",
                    "shopDomain":"cool.example",
                    "storeName":"Cool Store",
                    "trackingToken":"tok-legacy",
                    "orderId":"ord-1"
                  }
                ]
                """.trimIndent()
            ShopPrefs.putString(ShopPrefs.orders(context), "orders_v1", legacyJson)

            val loadedLegacy = OrderStore.getAll(context)
            assertEquals(1, loadedLegacy.size)
            val legacyOrder = loadedLegacy.single()
            assertFalse(legacyOrder.isManualShipment)
            assertFalse(legacyOrder.isInProgress)
            assertFalse(legacyOrder.isDeletable)
            assertNull(legacyOrder.manualShipment)
            assertEquals("Cool Store", legacyOrder.displayName)
            assertEquals("tok-legacy", legacyOrder.trackingToken)

            val manualOrder =
                PlacedOrder(
                    checkoutId = "manual-fixed-1",
                    placedAtMs = FIXED_MANUAL_TIME_MS,
                    status = ManualShipmentStatus.IN_TRANSIT.wireValue,
                    platformId = "manual",
                    shopDomain = "",
                    storeName = "Audio Lab",
                    manualShipment =
                        ManualShipment(
                            title = "Studio Headphones",
                            sender = "Audio Lab",
                            trackingNumber = "1Z999AA10123456784",
                            carrierId = ShipmentCarrier.UPS.id,
                            status = ManualShipmentStatus.IN_TRANSIT.wireValue,
                            notes = "Fragile",
                        ),
                )
            val afterAdd = OrderStore.upsertManual(context, manualOrder)
            assertEquals(2, afterAdd.size)
            assertEquals("manual-fixed-1", afterAdd[0].checkoutId)
            assertEquals("chk-legacy-1", afterAdd[1].checkoutId)
            assertTrue(afterAdd[0].isManualShipment)
            assertTrue(afterAdd[0].isDeletable)
            assertFalse(afterAdd[0].isInProgress)

            // Manual shipments are never polled against /shop/v1/orders/status.
            assertFalse(OrderTrackingUpdates.needsTracking(afterAdd[0]))
            assertTrue(OrderTrackingUpdates.needsTracking(afterAdd[1]))
            assertEquals(listOf("tok-legacy"), OrderTrackingUpdates.queriesToPoll(afterAdd).map { it.token })

            // Editing preserves original placedAtMs and list position.
            val edited =
                manualOrder.copy(
                    placedAtMs = FIXED_MANUAL_TIME_MS + 99_999L,
                    manualShipment = manualOrder.manualShipment!!.copy(title = "Studio Headphones Pro"),
                )
            val afterEdit = OrderStore.upsertManual(context, edited)
            assertEquals(2, afterEdit.size)
            assertEquals("Studio Headphones Pro", afterEdit[0].displayName)
            assertEquals(FIXED_MANUAL_TIME_MS, afterEdit[0].placedAtMs)

            // Marking delivered updates only the manual shipment.
            val afterDelivered = OrderStore.markManualDelivered(context, "manual-fixed-1")
            assertEquals("delivered", afterDelivered[0].manualShipment?.status)
            assertEquals("completed", afterDelivered[1].status)
            assertTrue(afterDelivered[0].isDeletable)

            // Removing deletes the manual shipment while keeping the completed Shop order intact.
            val afterRemove = OrderStore.remove(context, afterDelivered[0])
            assertEquals(listOf(legacyOrder), afterRemove)
        }

    @Test
    fun viewModel_saveMarkDeliveredAndDeletePreservesCompletedShopOrderRule() {
        val completedShop =
            PlacedOrder(
                checkoutId = "chk-done",
                placedAtMs = FIXED_SHOP_TIME_MS,
                total = Money(8_000, "USD"),
                itemCount = 1,
                status = "completed",
                shopDomain = "store.example",
                storeName = "Store Example",
            )
        runBlocking { OrderStore.add(context, completedShop) }

        val vm = ShopViewModel()
        vm.loadOrders(context)
        await { vm.orders.size == 1 }

        // Invalid inputs rejected.
        assertFalse(vm.saveManualShipment(context, null, ManualShipment(title = "", trackingNumber = "123")))
        assertFalse(vm.saveManualShipment(context, null, ManualShipment(title = "Item", trackingNumber = "")))
        assertFalse(
            vm.saveManualShipment(
                context,
                null,
                ManualShipment(
                    title = "Item",
                    trackingNumber = "ABC",
                    carrierId = ShipmentCarrier.OTHER.id,
                    customTrackingUrl = "http://insecure.example",
                ),
            ),
        )

        // Valid save persists manual shipment.
        assertTrue(
            vm.saveManualShipment(
                context,
                null,
                ManualShipment(
                    title = "Desk Lamp",
                    sender = "Lighting Co",
                    trackingNumber = "9400111899223333444455",
                    carrierId = ShipmentCarrier.USPS.id,
                    status = ManualShipmentStatus.PENDING.wireValue,
                ),
            ),
        )
        await { vm.orders.size == 2 }
        val savedManual = vm.orders.first { it.isManualShipment }
        assertEquals("Desk Lamp", savedManual.displayName)
        assertEquals(R.string.shipment_status_pending, trackingStatusRes(savedManual.manualShipment!!.status))

        // Mark delivered.
        vm.markManualShipmentDelivered(savedManual, context)
        await {
            vm.orders
                .first { it.isManualShipment }
                .manualShipment
                ?.status == "delivered"
        }

        // Completed Shop order remains non-deletable; delivered manual shipment IS deletable.
        vm.deleteOrder(completedShop, context)
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(2, vm.orders.size)

        val deliveredManual = vm.orders.first { it.isManualShipment }
        vm.deleteOrder(deliveredManual, context)
        await { vm.orders.size == 1 }
        assertEquals(completedShop.checkoutId, vm.orders.single().checkoutId)
    }

    @Test
    fun trackShipmentDialog_autoDetectsCarrierLiveAndSavesTrimmedShipment() {
        var saved: ManualShipment? = null
        composeRule.setContent {
            TrackShipmentDialog(
                existing = null,
                onSave = { saved = it },
                onDismiss = {},
            )
        }
        composeRule.onNodeWithText(context.getString(R.string.save)).assertIsNotEnabled()

        composeRule.onNodeWithText(context.getString(R.string.shipment_title_label)).performTextInput("  Keyboard  ")
        composeRule
            .onNodeWithText(context.getString(R.string.tracking_number_label))
            .performTextInput("1Z999AA10123456784")

        composeRule.onNodeWithText("Detected: UPS").assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.save)).assertIsEnabled()
        composeRule.onNodeWithText(context.getString(R.string.save)).performClick()

        val result = assertNotNull(saved)
        assertEquals("Keyboard", result.title)
        assertEquals("1Z999AA10123456784", result.trackingNumber)
        assertEquals(ShipmentCarrier.UPS.id, result.carrierId)
        assertEquals(ManualShipmentStatus.IN_TRANSIT.wireValue, result.status)
    }

    @Test
    fun ordersScreen_manualShipmentActionsCopyEditMarkDeliveredAndDelete() {
        val manual =
            PlacedOrder(
                checkoutId = "manual-ui-1",
                placedAtMs = FIXED_MANUAL_TIME_MS,
                status = ManualShipmentStatus.IN_TRANSIT.wireValue,
                platformId = "manual",
                storeName = "KeyCo",
                manualShipment =
                    ManualShipment(
                        title = "Mechanical Keyboard",
                        sender = "KeyCo",
                        trackingNumber = "1Z999AA10123456784",
                        carrierId = ShipmentCarrier.UPS.id,
                        status = ManualShipmentStatus.IN_TRANSIT.wireValue,
                        notes = "Front porch",
                    ),
            )
        runBlocking { OrderStore.upsertManual(context, manual) }
        val vm = ShopViewModel()
        vm.loadOrders(context)
        await { vm.orders.size == 1 }

        var edited: PlacedOrder? = null
        var added = 0
        composeRule.setContent {
            OrdersScreen(
                viewModel = vm,
                onAddShipment = { added++ },
                onEditShipment = { edited = it },
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Mechanical Keyboard").assertIsDisplayed()
        composeRule.onNodeWithText("KeyCo").assertIsDisplayed()
        composeRule.onNodeWithText("UPS").assertIsDisplayed()
        composeRule.onNodeWithText("1Z999AA10123456784").assertIsDisplayed()
        composeRule.onNodeWithText("Front porch").assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.track_package)).assertIsDisplayed()

        composeRule.onNodeWithText(context.getString(R.string.add_order)).performClick()
        assertEquals(1, added)

        composeRule.onNodeWithContentDescription("Edit").performClick()
        assertEquals(manual.checkoutId, edited?.checkoutId)

        composeRule.onNodeWithText(context.getString(R.string.copy_tracking)).performClick()
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val copied =
            clipboard.primaryClip
                ?.getItemAt(0)
                ?.text
                ?.toString()
        assertEquals("1Z999AA10123456784", copied)

        composeRule.onNodeWithText(context.getString(R.string.mark_delivered)).performClick()
        await {
            vm.orders
                .single()
                .manualShipment
                ?.status == "delivered"
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(context.getString(R.string.tracking_delivered)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.mark_delivered)).assertDoesNotExist()

        composeRule.onAllNodesWithContentDescription("Delete").assertCountEquals(1)
        composeRule.onNodeWithContentDescription("Delete").performClick()
        await { vm.orders.isEmpty() }
    }

    @Test
    fun trackShipmentDialogRoute_serializesCleanly() {
        val json = Json { ignoreUnknownKeys = true }
        val create: Route = Route.TrackShipmentDialog()
        val edit: Route = Route.TrackShipmentDialog("manual-fixed-1")
        assertEquals(create, json.decodeFromString<Route>(json.encodeToString(create)))
        assertEquals(edit, json.decodeFromString<Route>(json.encodeToString(edit)))
    }
}
