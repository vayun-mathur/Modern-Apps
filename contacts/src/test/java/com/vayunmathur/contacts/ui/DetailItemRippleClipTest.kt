package com.vayunmathur.contacts.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.vayunmathur.contacts.data.CDKPhone
import com.vayunmathur.contacts.data.Contact
import com.vayunmathur.contacts.data.ContactDetails
import com.vayunmathur.contacts.data.Name
import com.vayunmathur.contacts.data.PhoneNumber
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.IconCall
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Verifies rounded touch-ripple clipping modifier order on contact detail and list rows (#1035). */
@RunWith(RobolectricTestRunner::class)
class DetailItemRippleClipTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun detailItemClipsDefaultRoundedShapeBeforeCombinedClickable() {
        var clicked = 0
        val expectedShape = RoundedCornerShape(16.dp)
        rule.setContent {
            DynamicTheme {
                DetailItem(
                    icon = { IconCall() },
                    data = "(415) 555-0102",
                    label = "Mobile",
                    onClick = { clicked++ },
                    modifier = Modifier.testTag("detail-row"),
                )
            }
        }

        val node = rule.onNodeWithTag("detail-row").fetchSemanticsNode()
        assertClipPrecedesClickable(node, expectedShape)

        rule.onNodeWithTag("detail-row").performClick()
        assertEquals(1, clicked)
    }

    @Test
    fun detailItemClipsGroupedShapesBeforeCombinedClickable() {
        val shapes = listOf(groupShape(0, 3), groupShape(1, 3), groupShape(2, 3))
        rule.setContent {
            DynamicTheme {
                Column {
                    shapes.forEachIndexed { index, shape ->
                        DetailItem(
                            icon = { IconCall() },
                            data = "Row $index",
                            label = "Label $index",
                            shape = shape,
                            modifier = Modifier.testTag("group-row-$index"),
                        )
                    }
                }
            }
        }

        shapes.forEachIndexed { index, expectedShape ->
            val node = rule.onNodeWithTag("group-row-$index").fetchSemanticsNode()
            assertClipPrecedesClickable(node, expectedShape)
        }
    }

    @Test
    fun standaloneContactItemClipsBeforeCombinedClickable() {
        var clicked = 0
        val contact = sampleContact()
        rule.setContent {
            DynamicTheme {
                ContactItem(
                    contact = contact,
                    isSelected = false,
                    showAccountLabels = false,
                    onClick = { clicked++ },
                    modifier = Modifier.testTag("standalone-contact"),
                )
            }
        }

        val node = rule.onNodeWithTag("standalone-contact").fetchSemanticsNode()
        assertClipPrecedesClickable(node, RoundedCornerShape(16.dp))

        rule.onNodeWithTag("standalone-contact").performClick()
        assertEquals(1, clicked)
    }

    @Test
    fun contactItemDropdownRowsClipBeforeClickable() {
        val clickedIndices = mutableListOf<Int>()
        val contact = sampleContact()
        rule.setContent {
            DynamicTheme {
                ContactItem(
                    contact = contact,
                    isSelected = false,
                    showAccountLabels = false,
                    onClick = {},
                    dropdownList = listOf("+1 415 555 0102", "+1 415 555 0199"),
                    dropdownListClick = { clickedIndices += it },
                )
            }
        }

        val lastRowNode = rule.onNodeWithText("+1 415 555 0199").fetchSemanticsNode()
        val clickableAncestor =
            generateSequence(lastRowNode) { it.parent }
                .first { hasClickableModifier(it) }
        assertClipPrecedesClickable(
            clickableAncestor,
            RoundedCornerShape(0.dp, 0.dp, 16.dp, 16.dp),
        )

        rule.onNodeWithText("+1 415 555 0199").performClick()
        assertEquals(listOf(1), clickedIndices)
    }

    private fun sampleContact(): Contact =
        Contact(
            id = 1L,
            accountType = null,
            accountName = null,
            isFavorite = false,
            details =
                ContactDetails.empty().copy(
                    names = listOf(Name(1L, "", "Aisha", "", "Rahman", "")),
                    phoneNumbers = listOf(PhoneNumber(2L, "+1 415 555 0102", CDKPhone.TYPE_MOBILE)),
                ),
        )

    private fun hasClickableModifier(node: SemanticsNode): Boolean =
        node.layoutInfo.getModifierInfo().any { isClickableModifier(it.modifier) }

    private fun isClickableModifier(modifier: Any): Boolean {
        val name = modifier::class.java.simpleName
        return name.contains("Clickable", ignoreCase = true)
    }

    private fun isClipModifierForShape(
        modifier: Any,
        expectedShape: Shape,
    ): Boolean {
        val desc = modifier.toString()
        val isGraphicsLayer = modifier::class.java.simpleName.contains("GraphicsLayer", ignoreCase = true)
        return isGraphicsLayer && desc.contains("clip=true") && desc.contains("shape=$expectedShape")
    }

    private fun assertClipPrecedesClickable(
        node: SemanticsNode,
        expectedShape: Shape,
    ) {
        val modifiers = node.layoutInfo.getModifierInfo().map { it.modifier }
        val clipIndex = modifiers.indexOfFirst { isClipModifierForShape(it, expectedShape) }
        val clickableIndex = modifiers.indexOfFirst { isClickableModifier(it) }
        assertTrue(
            clipIndex >= 0,
            "Expected clip($expectedShape) modifier on row; found: ${modifiers.map { it.toString() }}",
        )
        assertTrue(
            clickableIndex >= 0,
            "Expected clickable/combinedClickable modifier on row; found: ${modifiers.map { it.toString() }}",
        )
        assertTrue(
            clipIndex < clickableIndex,
            "Expected clip($expectedShape) at index $clipIndex to precede clickable at index $clickableIndex; " +
                "modifiers=${modifiers.map { it::class.java.simpleName }}",
        )
    }
}
