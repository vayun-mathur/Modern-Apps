package com.vayunmathur.library.intents.todo

import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AddGroceryItemsContractTest {
    @Test
    fun roundTripsValidGroceryPayload() {
        val payload =
            AddGroceryItemsContract.Payload(
                items = listOf("3 cups flour", "2 salmon fillets", "1 tbsp olive oil"),
                sourceLabel = "Meal Plan (Dec 21 – Dec 27)",
            )
        val intent = AddGroceryItemsContract.buildIntent(payload)
        assertNotNull(intent)
        assertEquals(AddGroceryItemsContract.TODO_PACKAGE, intent!!.getPackage())
        assertEquals(AddGroceryItemsContract.ACTION_ADD_GROCERY_ITEMS, intent.action)

        val parsed = AddGroceryItemsContract.parseIntent(intent)
        assertEquals(payload, parsed)
    }

    @Test
    fun buildIntentReturnsNullWhenNoValidItemsRemain() {
        assertNull(
            AddGroceryItemsContract.buildIntent(
                AddGroceryItemsContract.Payload(items = listOf("", "   ", "bad\nline")),
            ),
        )
    }

    @Test
    fun parseIntentRejectsWrongActionAndControlCharacters() {
        val wrongAction =
            Intent(Intent.ACTION_SEND).apply {
                putStringArrayListExtra(AddGroceryItemsContract.EXTRA_ITEMS, arrayListOf("2 apples"))
            }
        assertNull(AddGroceryItemsContract.parseIntent(wrongAction))
        assertNull(AddGroceryItemsContract.parseIntent(null))

        val mixed =
            Intent(AddGroceryItemsContract.ACTION_ADD_GROCERY_ITEMS).apply {
                putStringArrayListExtra(
                    AddGroceryItemsContract.EXTRA_ITEMS,
                    arrayListOf("  2 apples ", "bad\u0000item", "2 APPLES", "1 cup rice"),
                )
                putExtra(AddGroceryItemsContract.EXTRA_SOURCE_LABEL, "bad\nlabel")
            }
        val parsed = AddGroceryItemsContract.parseIntent(mixed)
        assertNotNull(parsed)
        assertEquals(listOf("2 apples", "1 cup rice"), parsed!!.items)
        assertEquals("", parsed.sourceLabel)
    }

    @Test
    fun parseIntentAcceptsStringArrayExtraAndEnforcesItemCap() {
        val oversized = (1..250).map { "Item $it" }.toTypedArray()
        val intent =
            Intent(AddGroceryItemsContract.ACTION_ADD_GROCERY_ITEMS).apply {
                putExtra(AddGroceryItemsContract.EXTRA_ITEMS, oversized)
            }
        val parsed = AddGroceryItemsContract.parseIntent(intent)
        assertNotNull(parsed)
        assertEquals(AddGroceryItemsContract.MAX_ITEMS, parsed!!.items.size)
        assertEquals("Item 1", parsed.items.first())
        assertEquals("Item 200", parsed.items.last())
    }
}
