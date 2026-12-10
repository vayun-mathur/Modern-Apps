package com.vayunmathur.todo.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class GroceryTest {
    private fun parse(title: String) = Grocery.parse(title)

    @Test
    fun `leading multiplier`() {
        assertEquals(Grocery.Parsed("Milk", "×2"), parse("2x Milk"))
        assertEquals(Grocery.Parsed("Milk", "×2"), parse("2 x Milk"))
        assertEquals(Grocery.Parsed("Milk", "×2"), parse("x2 Milk"))
        assertEquals(Grocery.Parsed("Eggs", "×12"), parse("12x Eggs"))
    }

    @Test
    fun `trailing multiplier`() {
        assertEquals(Grocery.Parsed("Milk", "×2"), parse("Milk x2"))
        assertEquals(Grocery.Parsed("Milk", "×2"), parse("Milk x 2"))
        assertEquals(Grocery.Parsed("Milk", "×2"), parse("Milk X2"))
    }

    @Test
    fun `leading bare amount`() {
        assertEquals(Grocery.Parsed("Milk", "×3"), parse("3 Milk"))
        assertEquals(Grocery.Parsed("Apples", "×10"), parse("10 Apples"))
    }

    @Test
    fun `leading amount with unit`() {
        assertEquals(Grocery.Parsed("Rice", "1 kg"), parse("1 kg Rice"))
        assertEquals(Grocery.Parsed("Rice", "1 kg"), parse("1kg Rice"))
        assertEquals(Grocery.Parsed("Flour", "500 g"), parse("500 g Flour"))
        assertEquals(Grocery.Parsed("Eggs", "2 dozen"), parse("2 dozen Eggs"))
        assertEquals(Grocery.Parsed("Water", "1 pack"), parse("1 pack Water"))
    }

    @Test
    fun `trailing amount with unit`() {
        assertEquals(Grocery.Parsed("Rice", "1 kg"), parse("Rice 1 kg"))
        assertEquals(Grocery.Parsed("Milk", "2 l"), parse("Milk 2 l"))
    }

    @Test
    fun `decimal quantities`() {
        assertEquals(Grocery.Parsed("Milk", "1.5 l"), parse("1.5 l Milk"))
        assertEquals(Grocery.Parsed("Milk", "1.5 l"), parse("1.50 l Milk"))
        assertEquals(Grocery.Parsed("Cheese", "0.5 kg"), parse("0.5 kg Cheese"))
        assertEquals(Grocery.Parsed("Milk", "×2"), parse("2.0x Milk"))
    }

    @Test
    fun `no quantity passes through unchanged`() {
        assertEquals(Grocery.Parsed("Milk"), parse("Milk"))
        assertEquals(Grocery.Parsed("Buy milk tomorrow"), parse("Buy milk tomorrow"))
        assertNull(parse("Milk").quantityLabel)
    }

    @Test
    fun `quantity alone passes through unchanged`() {
        assertEquals(Grocery.Parsed("x2"), parse("x2"))
        assertEquals(Grocery.Parsed("2x"), parse("2x"))
        assertEquals(Grocery.Parsed("3"), parse("3"))
        assertEquals(Grocery.Parsed("1 kg"), parse("1 kg"))
        assertNull(parse("x2").quantityLabel)
    }

    @Test
    fun `unrecognised unit passes through as bare amount only when safe`() {
        // "litres" is not in the unit set: the leading number is still a count.
        assertEquals("litres Milk", parse("2 litres Milk").displayTitle)
    }

    @Test
    fun `blank and whitespace`() {
        assertEquals(Grocery.Parsed(""), parse(""))
        assertEquals(Grocery.Parsed("Milk", "×2"), parse("  2x Milk  "))
    }

    @Test
    fun `multi word titles keep remainder intact`() {
        assertEquals(Grocery.Parsed("oat milk", "×2"), parse("2x oat milk"))
        assertEquals(Grocery.Parsed("brown rice", "1 kg"), parse("1 kg brown rice"))
    }

    @Test
    fun `share lines keep quantity`() {
        assertEquals("Milk ×2", Grocery.shareLine("2x Milk"))
        assertEquals("Milk ×2", Grocery.shareLine("Milk x2"))
        assertEquals("1 kg Rice", Grocery.shareLine("1 kg Rice"))
        assertEquals("1.5 l Milk", Grocery.shareLine("1.5 l Milk"))
        assertEquals("Milk", Grocery.shareLine("Milk"))
        assertEquals("Milk ×2\n1 kg Rice", Grocery.shareText(listOf("2x Milk", "1 kg Rice")))
    }
}
