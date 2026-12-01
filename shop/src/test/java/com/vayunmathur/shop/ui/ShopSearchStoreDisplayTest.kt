package com.vayunmathur.shop.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.vayunmathur.shop.data.Money
import com.vayunmathur.shop.data.ProductVariant
import com.vayunmathur.shop.data.UcpProduct
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Search-card store attribution: the card opens the product's first variant, so the
 * store it names must be that variant's seller — the same name the product page
 * shows — not the product-level store, which for Global Catalog products belongs
 * to the catalog host rather than the merchant selling the tapped variant.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ShopSearchStoreDisplayTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun searchCardNamesTheVariantSellerItOpensNotTheProductLevelStore() {
        var clicked: Triple<String, String, String>? = null
        val product = UcpProduct(
            id = "gid://shopify/Product/1",
            title = "Trail Runner",
            platformId = "shopify",
            shopDomain = "catalog.example",
            storeName = "Catalog Collective",
            priceRange = Money(12_999, "USD"),
            priceRangeMax = Money(12_999, "USD"),
            checkoutEligible = true,
            variants = listOf(
                ProductVariant(
                    id = "v-blue",
                    title = "9 / Blue",
                    price = Money(12_999, "USD"),
                    available = true,
                    storeName = "Trail Outfitters",
                    shopDomain = "trail.example",
                ),
            ),
        )
        composeRule.setContent {
            SearchContent(
                query = "runner",
                onQueryChange = {},
                searching = false,
                results = listOf(product),
                onSearch = {},
                onProductClick = { variantId, platformId, shopDomain ->
                    clicked = Triple(variantId, platformId, shopDomain)
                },
            )
        }
        // Pre-fix this asserted the product-level "Catalog Collective" instead.
        composeRule.onNodeWithText("Trail Outfitters").assertIsDisplayed()
        composeRule.onNodeWithText("Catalog Collective").assertDoesNotExist()
        composeRule.onNodeWithText("Trail Runner").performClick()
        assertEquals(Triple("v-blue", "shopify", "trail.example"), clicked)
    }

    @Test
    fun searchCardFallsBackToTheDomainWhenNoStoreNameIsKnown() {
        val product = UcpProduct(
            id = "p-plain",
            title = "Plain Mug",
            platformId = "generic",
            shopDomain = "mug.example",
            priceRange = Money(500, "USD"),
            variants = listOf(
                ProductVariant(
                    id = "v-mug",
                    title = "Default",
                    price = Money(500, "USD"),
                    available = true,
                ),
            ),
        )
        composeRule.setContent {
            SearchContent(
                query = "mug",
                onQueryChange = {},
                searching = false,
                results = listOf(product),
                onSearch = {},
                onProductClick = { _, _, _ -> },
            )
        }
        composeRule.onNodeWithText("mug.example").assertIsDisplayed()
    }
}
