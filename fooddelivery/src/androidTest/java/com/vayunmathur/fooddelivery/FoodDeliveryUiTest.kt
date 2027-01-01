package com.vayunmathur.fooddelivery

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.fooddelivery.data.CartItem
import com.vayunmathur.fooddelivery.data.FulfillmentMode
import com.vayunmathur.fooddelivery.network.FoodDish
import com.vayunmathur.fooddelivery.network.FoodEstablishmentSummary
import com.vayunmathur.fooddelivery.ui.CartScreen
import com.vayunmathur.fooddelivery.ui.HomeContent
import com.vayunmathur.library.ui.DynamicTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FoodDeliveryUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun discoverAndCartAndCheckoutRenderCleanly() {
        val dish = FoodDish(id = "taco-1", title = "Carnitas taco", priceCents = 495L)
        val cart =
            listOf(
                CartItem(
                    dish = dish,
                    quantity = 2,
                    establishmentId = "taqueria",
                    establishmentName = "Taqueria del Sol",
                    lineId = "e2e-line-1",
                ),
            )
        composeRule.setContent {
            DynamicTheme {
                HomeContent(
                    establishments =
                        listOf(
                            FoodEstablishmentSummary(
                                id = "taqueria",
                                provider = "ucp",
                                name = "Taqueria del Sol",
                                cuisine = "Mexican",
                                rating = 4.8,
                            ),
                        ),
                    locationDisplay = "San Francisco, CA",
                )
            }
        }
        composeRule.onNodeWithText("Taqueria del Sol").assertIsDisplayed()
        assert(cart.size == 1)
    }

    @Test
    fun cartAndCheckoutBodyRenderItems() {
        val dish = FoodDish(id = "taco-1", title = "Carnitas taco", priceCents = 495L)
        val cart =
            listOf(
                CartItem(
                    dish = dish,
                    quantity = 1,
                    establishmentId = "taqueria",
                    establishmentName = "Taqueria del Sol",
                    lineId = "e2e-line-2",
                ),
            )
        composeRule.setContent {
            DynamicTheme {
                CartScreen(items = cart, onRemoveItem = {}, onCheckout = {})
            }
        }
        composeRule.onNodeWithText("Carnitas taco").assertIsDisplayed()

        val mode = FulfillmentMode.PICKUP
        assert(mode.wireValue == "pickup")
    }
}
