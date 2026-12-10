package com.vayunmathur.fooddelivery

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.fooddelivery.data.AuthToken
import com.vayunmathur.fooddelivery.data.CartItem
import com.vayunmathur.fooddelivery.data.DriverLocation
import com.vayunmathur.fooddelivery.data.MenuItem
import com.vayunmathur.fooddelivery.data.Merchant
import com.vayunmathur.fooddelivery.data.MerchantDetail
import com.vayunmathur.fooddelivery.data.Modifier
import com.vayunmathur.fooddelivery.data.ModifierGroup
import com.vayunmathur.fooddelivery.data.Order
import com.vayunmathur.fooddelivery.data.OrderAddress
import com.vayunmathur.fooddelivery.data.SelectedModifier
import com.vayunmathur.fooddelivery.intents.buildValidatedCart
import com.vayunmathur.fooddelivery.network.BitesAuth
import com.vayunmathur.fooddelivery.network.BitesCore
import com.vayunmathur.fooddelivery.network.BitesCustomers
import com.vayunmathur.fooddelivery.network.BitesDeals
import com.vayunmathur.fooddelivery.network.BitesOrders
import com.vayunmathur.fooddelivery.platform.emailVerificationOrNull
import com.vayunmathur.fooddelivery.ui.dialogs.ModifierDialog
import com.vayunmathur.fooddelivery.ui.formatUsd
import com.vayunmathur.library.intents.fooddelivery.SetCart
import com.vayunmathur.library.intents.fooddelivery.SetCartItem
import com.vayunmathur.library.network.SimpleResponse
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class FoodBugAuditTest {

    @get:Rule val rule = createComposeRule()
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val realTransport = BitesCore.transport

    @After
    fun tearDown() {
        BitesCore.transport = realTransport
        BitesAuth.clearToken()
    }

    @Test
    fun emailVerificationDeepLink_rejectsUntrustedHttpsHost() {
        val evil = Intent(Intent.ACTION_VIEW, Uri.parse("https://evil.example/email-verification/c1/t1"))
        assertNull(evil.emailVerificationOrNull())

        val ok = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.withbites.com/email-verification/c1/t1"))
        val parsed = ok.emailVerificationOrNull()
        assertNotNull(parsed)
        assertEquals("c1", parsed.customerId)
        assertEquals("t1", parsed.token)
    }

    @Test
    fun authFormEncoding_encodesSpecialCharsAndHandlesJsonNullStateId() = runBlocking {
        var capturedBody: String? = null
        BitesCore.transport = { url, _, _, body ->
            capturedBody = body
            when {
                url.endsWith("/auth/verify_phone") ->
                    SimpleResponse(200, "", """{"state_id":null}""", emptyMap(), url)
                url.endsWith("/auth/token") ->
                    SimpleResponse(200, "", """{"access_token":"a","refresh_token":"r"}""", emptyMap(), url)
                else -> SimpleResponse(404, "", "{}", emptyMap(), url)
            }
        }
        assertNull(BitesAuth.verifyPhone("4155550100"))

        val token = BitesAuth.exchangeOtpCodeForToken("st+1&x=2", "12+34")
        assertNotNull(token)
        assertTrue(capturedBody!!.contains("state_id=st%2B1%26x%3D2"), "body=$capturedBody")
        assertTrue(capturedBody!!.contains("code=12%2B34"), "body=$capturedBody")
    }

    @Test
    fun bitesCustomers_escapesJsonStringsAndEncodesPathSegments() = runBlocking {
        var capturedUrl = ""
        var capturedBody: String? = null
        BitesCore.transport = { url, _, _, body ->
            capturedUrl = url
            capturedBody = body
            SimpleResponse(200, "", "{}", emptyMap(), url)
        }
        assertTrue(BitesCustomers.sendEmailVerification("a\"b@example.com"))
        assertEquals("""{"email":"a\"b@example.com"}""", capturedBody)

        assertTrue(BitesCustomers.verifyEmailToken("id/1", "tok?2"))
        assertTrue(capturedUrl.endsWith("/customers/verify-email/id%2F1/tok%3F2"), "url=$capturedUrl")
    }

    @Test
    fun bitesDeals_refreshesTokenOn401() = runBlocking {
        BitesAuth.setToken(AuthToken("old", "ref+tok", "Bearer", 3600))
        var dealCalls = 0
        var refreshBody: String? = null
        BitesCore.transport = { url, _, headers, body ->
            when {
                url.endsWith("/auth/token") -> {
                    refreshBody = body
                    SimpleResponse(200, "", """{"access_token":"fresh","refresh_token":"ref2","expires_in":3600}""", emptyMap(), url)
                }
                url.contains("/deals/active") -> {
                    dealCalls++
                    if (headers["Authorization"] == "Bearer old") {
                        SimpleResponse(401, "", "{}", emptyMap(), url)
                    } else {
                        SimpleResponse(200, "", """{"data":[{"id":42,"title":"BOGO"}]}""", emptyMap(), url)
                    }
                }
                else -> SimpleResponse(404, "", "{}", emptyMap(), url)
            }
        }
        val deals = BitesDeals.getDeals(37.7, -122.4)
        assertEquals(2, dealCalls)
        assertEquals(listOf(42), deals.map { it.id })
        assertTrue(refreshBody!!.contains("refresh_token=ref%2Btok"), "refreshBody=$refreshBody")
    }

    @Test
    fun getOrdersOrNull_returnsNullOnIoFailureAndUnwrapHandlesJsonNull() = runBlocking {
        BitesCore.transport = { _, _, _, _ -> throw IOException("offline") }
        assertNull(BitesOrders.getOrdersOrNull())

        BitesCore.transport = { url, _, _, _ ->
            SimpleResponse(200, "", """{"message":"ok","data":null}""", emptyMap(), url)
        }
        assertNull(BitesOrders.getOrderRewards("u1"))
    }

    @Test
    fun models_addressNoLeadingComma_nestedModifiers_andHaversineNoNaN() {
        assertEquals("San Francisco, CA", Merchant(addressCity = "San Francisco", addressState = "CA").address)

        val item = CartItem(
            menuItem = MenuItem(id = 1, name = "Bowl", price = 1000),
            quantity = 2,
            selectedModifiers = listOf(
                SelectedModifier(
                    modifierId = 1,
                    price = 200,
                    quantity = 1,
                    modifiers = listOf(SelectedModifier(modifierId = 2, price = 50, quantity = 2)),
                ),
            ),
        )
        // (1000 + (200 + 50*2)*1) * 2 = 2600 cents = $26.00
        assertEquals(26.0, item.totalPrice)

        val antipodal = Order(
            address = OrderAddress(latitude = 0.0, longitude = 0.0),
            driverLocations = listOf(DriverLocation(latitude = 0.0, longitude = 180.0)),
        )
        val dist = antipodal.driverDistanceMiles
        assertNotNull(dist)
        assertFalse(dist.isNaN())
    }

    @Test
    fun formatUsd_placesMinusBeforeDollarSign() {
        assertEquals("-$5.50", formatUsd(-5.5))
        assertEquals("$12.00", formatUsd(12.0))
    }

    @Test
    fun optionalSingleSelectModifier_canBeDeselected() {
        val item = MenuItem(
            id = 1,
            name = "Taco",
            price = 500,
            modifierGroups = listOf(
                ModifierGroup(
                    id = 10,
                    name = "Sauce",
                    required = false,
                    minSelections = 0,
                    maxSelections = 1,
                    modifiers = listOf(Modifier(id = 100, name = "Salsa", price = 100)),
                ),
            ),
        )
        var confirmed: List<SelectedModifier>? = null
        rule.setContent {
            ModifierDialog(item = item, onDismiss = {}, onConfirm = { confirmed = it })
        }
        rule.onNode(isSelectable()).performClick()
        rule.onNodeWithText("Add $6.00").assertExists()
        // Tapping again must deselect the optional single-select option.
        rule.onNode(isSelectable()).performClick()
        rule.onNodeWithText("Add $5.00").assertExists()
        rule.onNodeWithText("Add $5.00").performClick()
        assertEquals(emptyList(), confirmed)
    }

    @Test
    fun assistantSetCart_allowsEmptyOptionalGroupWithMinSelections() {
        val detail = MerchantDetail(
            id = 7,
            name = "Cafe",
            items = listOf(
                MenuItem(
                    id = 1,
                    name = "Combo",
                    price = 1000,
                    modifierGroups = listOf(
                        ModifierGroup(
                            id = 2,
                            name = "Optional Pair",
                            required = false,
                            minSelections = 2,
                            maxSelections = 2,
                            modifiers = listOf(
                                Modifier(id = 10, name = "A"),
                                Modifier(id = 11, name = "B"),
                            ),
                        ),
                    ),
                ),
            ),
        )
        val (built, err) = buildValidatedCart(detail, SetCart(7, listOf(SetCartItem(itemId = 1, qty = 1))))
        assertNull(err)
        assertEquals(1, built?.size)
    }
}
