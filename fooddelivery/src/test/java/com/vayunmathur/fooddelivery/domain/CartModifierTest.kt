package com.vayunmathur.fooddelivery.domain

import com.vayunmathur.fooddelivery.data.CartItem
import com.vayunmathur.fooddelivery.data.SelectedModifier
import com.vayunmathur.fooddelivery.data.toValidationRules
import com.vayunmathur.fooddelivery.network.FoodDish
import com.vayunmathur.fooddelivery.network.FoodModifierGroup
import com.vayunmathur.fooddelivery.network.FoodModifierOption
import com.vayunmathur.fooddelivery.platform.canAddFromSameEstablishment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CartModifierTest {
    private val groups =
        listOf(
            FoodModifierGroup(
                id = "size",
                title = "Size",
                minSelect = 1,
                maxSelect = 1,
                required = true,
                options =
                    listOf(
                        FoodModifierOption("small", "Small", 0L),
                        FoodModifierOption("large", "Large", 200L),
                    ),
            ),
            FoodModifierGroup(
                id = "toppings",
                title = "Toppings",
                minSelect = 0,
                maxSelect = 2,
                required = false,
                options =
                    listOf(
                        FoodModifierOption("cheese", "Cheese", 100L),
                        FoodModifierOption("bacon", "Bacon", 150L),
                        FoodModifierOption("avocado", "Avocado", 175L),
                    ),
            ),
        )

    @Test
    fun enforcesRequiredMinMaxAndUnknownModifierRules() {
        val rules = groups.toValidationRules()

        assertFalse(ModifierValidation.areGroupSelectionsValid(rules, emptyMap()))
        assertTrue(ModifierValidation.areGroupSelectionsValid(rules, mapOf("size" to setOf("large"))))
        assertTrue(
            ModifierValidation.areGroupSelectionsValid(
                rules,
                mapOf("size" to setOf("small"), "toppings" to setOf("cheese", "bacon")),
            ),
        )
        assertFalse(
            ModifierValidation.areGroupSelectionsValid(
                rules,
                mapOf("size" to setOf("small"), "toppings" to setOf("cheese", "bacon", "avocado")),
            ),
        )

        assertEquals(
            ModifierValidation.SelectionError.REQUIRED_MISSING,
            ModifierValidation.validateFlatSelection(rules, emptyList()),
        )
        assertEquals(
            ModifierValidation.SelectionError.UNKNOWN_OPTION,
            ModifierValidation.validateFlatSelection(rules, listOf("small", "ghost")),
        )
        assertEquals(
            ModifierValidation.SelectionError.OUT_OF_RANGE,
            ModifierValidation.validateFlatSelection(rules, listOf("small", "large")),
        )
        assertEquals(
            ModifierValidation.SelectionError.NONE,
            ModifierValidation.validateFlatSelection(rules, listOf("large", "cheese")),
        )
    }

    @Test
    fun computesIntegerMinorUnitLineTotalsAndEnforcesSingleEstablishmentCart() {
        val burger = FoodDish(id = "burger", title = "Burger", priceCents = 1_000L)
        val item1 =
            CartItem(
                dish = burger,
                quantity = 2,
                selectedModifiers =
                    listOf(
                        SelectedModifier("size", "large", "Large", priceCents = 200L),
                        SelectedModifier("toppings", "cheese", "Cheese", priceCents = 100L),
                    ),
                establishmentId = "est-1",
                establishmentName = "Joe's Cafe",
                lineId = "line-1",
            )
        assertEquals(2_600L, item1.lineTotalCents)
        assertEquals("$26.00", MoneyFormat.formatCents(item1.lineTotalCents))
        assertEquals("-$2.50", MoneyFormat.formatCents(-250))

        val samePlace = item1.copy(lineId = "line-2")
        val otherPlace = item1.copy(establishmentId = "est-2", establishmentName = "Other", lineId = "line-3")
        assertTrue(listOf(item1).canAddFromSameEstablishment(samePlace))
        assertFalse(listOf(item1).canAddFromSameEstablishment(otherPlace))
        assertTrue(emptyList<CartItem>().canAddFromSameEstablishment(otherPlace))
    }

    @Test
    fun validatesExternalHttpsCheckoutAndTrackingUrlsStrictly() {
        assertNotNull(ExternalUrls.httpsUrl("https://checkout.example.com/pay/123?a=1"))
        assertNull(ExternalUrls.httpsUrl("http://checkout.example.com/pay/123"))
        assertNull(ExternalUrls.httpsUrl("javascript:alert(1)"))
        assertNull(ExternalUrls.httpsUrl("https://127.0.0.1/pay"))
        assertNull(ExternalUrls.httpsUrl("https://localhost/pay"))
        assertNull(ExternalUrls.httpsUrl("https://user:pass@checkout.example.com/pay"))
        assertNull(ExternalUrls.httpsUrl("https://checkout.example.com:8443/pay"))
    }
}
