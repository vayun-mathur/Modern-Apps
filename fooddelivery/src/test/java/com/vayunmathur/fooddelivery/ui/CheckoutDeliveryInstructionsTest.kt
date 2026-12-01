package com.vayunmathur.fooddelivery.ui

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.fooddelivery.data.AddressStore
import com.vayunmathur.fooddelivery.data.CartItem
import com.vayunmathur.fooddelivery.data.CheckoutDraftStore
import com.vayunmathur.fooddelivery.data.MenuItem
import com.vayunmathur.fooddelivery.data.SavedAddress
import com.vayunmathur.fooddelivery.network.BitesAuth
import com.vayunmathur.fooddelivery.network.BitesCore
import com.vayunmathur.fooddelivery.platform.AppInit
import com.vayunmathur.library.network.SimpleResponse
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Regression: delivery instructions typed after the first pricing pass must be
 * sent to the server in a follow-up checkout call (which UPDATEs the same draft
 * order uuid). Before the fix, [CheckoutPricingEffect] did not relaunch when the
 * instructions changed, so Place Order presented the stale PaymentIntent and
 * the instructions were silently lost.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class CheckoutDeliveryInstructionsTest {
    @get:Rule val rule = createComposeRule()
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val realTransport = BitesCore.transport
    private val checkoutBodies = CopyOnWriteArrayList<String>()

    @org.junit.After fun restore() {
        BitesCore.transport = realTransport
        BitesAuth.clearToken()
    }

    private fun installFake() {
        checkoutBodies.clear()
        BitesCore.transport = { url, _, _, body ->
            when {
                url.contains("/checkout") -> {
                    if (body != null) checkoutBodies.add(body)
                    SimpleResponse(
                        200, "",
                        """{"serviceable":{"ok":true},"clientSecret":"pi_test_secret_abc",""" +
                            """"order":{"id":9,"uuid":"u9","foodTotal":1000,"orderTotal":1000}}""",
                        emptyMap(), url,
                    )
                }
                url.contains("/orders/past/all") ->
                    SimpleResponse(200, "", """{"data":[]}""", emptyMap(), url)
                url.contains("/customers/me") -> SimpleResponse(
                    200, "",
                    """{"data":{"id":5,"firstName":"Ann","lastName":"Lee","email":"a@b.c","uuid":"cust-uuid"}}""",
                    emptyMap(), url,
                )
                else -> SimpleResponse(404, "", "{}", emptyMap(), url)
            }
        }
        AppInit.start(ctx)
    }

    private fun awaitTrue(description: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 15_000
        var ok = false
        while (System.currentTimeMillis() < deadline) {
            rule.mainClock.autoAdvance = false
            rule.mainClock.advanceTimeBy(600L)
            rule.mainClock.autoAdvance = true
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
                .idleFor(300, java.util.concurrent.TimeUnit.MILLISECONDS)
            rule.waitForIdle()
            ok = condition()
            if (ok) break
            Thread.sleep(50)
        }
        assertTrue(ok, description)
    }

    @Test fun typingDeliveryInstructionsRepricesCheckoutWithThem() { runBlocking {
        installFake()
        CheckoutDraftStore.clear(ctx)
        AddressStore.save(
            ctx,
            SavedAddress(
                id = "home", label = "Home", addressStreet = "1 Main",
                latitude = 37.5, longitude = -122.3, isDefault = true,
            ),
        )
        val items = listOf(
            CartItem(
                menuItem = MenuItem(id = 10, name = "Burger", price = 999),
                quantity = 1, merchantId = 1,
            ),
        )
        rule.setContent { CheckoutScreen(items, {}, {}) }
        // First priced checkout exists (Place Order becomes available).
        awaitTrue("initial checkout request never fired") { checkoutBodies.isNotEmpty() }
        awaitTrue("Place Order never appeared") {
            try {
                rule.onNodeWithText("Place Order", substring = true).fetchSemanticsNode() != null
            } catch (_: AssertionError) { false }
        }
        val bodiesBeforeTyping = checkoutBodies.size

        rule.onNodeWithText("Delivery instructions (optional)")
            .performTextInput("Leave at the gate")

        awaitTrue(
            "typing delivery instructions fired no follow-up checkout; " +
                "bodies before=$bodiesBeforeTyping after=${checkoutBodies.size}: $checkoutBodies",
        ) {
            checkoutBodies.size > bodiesBeforeTyping &&
                checkoutBodies.last().contains("Leave at the gate")
        }
        // The follow-up must UPDATE the priced draft, not create a second order.
        assertTrue(
            checkoutBodies.last().contains("\"uuid\":\"u9\""),
            "follow-up checkout did not reuse the draft order uuid: ${checkoutBodies.last()}",
        )
    } }
}
