package com.vayunmathur.contacts.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import com.vayunmathur.contacts.data.Address
import com.vayunmathur.contacts.data.CDKEmail
import com.vayunmathur.contacts.data.CDKPhone
import com.vayunmathur.contacts.data.CDKStructuredPostal
import com.vayunmathur.contacts.data.Email
import com.vayunmathur.contacts.data.PhoneNumber
import com.vayunmathur.contacts.platform.ContactViewModel
import com.vayunmathur.library.ui.DynamicTheme
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Layout regression for the edit form: each detail group's add button must
 * clear the next group's field (add-phone over email), and rows inside a
 * group must keep a real gap above their add button. Bounds are semantics
 * layout bounds, so this fails if the groups are stacked flush again.
 */
@RunWith(RobolectricTestRunner::class)
class EditLayoutSpacingTest {
    @get:Rule val rule = createComposeRule()

    private var current by mutableStateOf(
        ContactViewModel.ContactDraft(
            firstName = "Aisha",
            lastName = "Rahman",
            phoneNumbers = listOf(PhoneNumber(1, "+14155550102", CDKPhone.TYPE_MOBILE)),
            emails = listOf(Email(3, "aisha@x.com", CDKEmail.TYPE_HOME)),
            addresses = listOf(Address(5, "1200 Market St", CDKStructuredPostal.TYPE_HOME)),
        ),
    )

    private fun render() {
        rule.setContent {
            DynamicTheme {
                Column {
                    EditContactDetailGroups(
                        current,
                        mobileIndex = 0,
                        homeEmailIndex = 0,
                        onUpdate = { current = it },
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    private fun buttonBounds(text: String) =
        rule
            .onAllNodes(hasClickAction() and hasText(text, substring = true))
            .fetchSemanticsNodes()
            .first()
            .boundsInRoot

    private fun labelTop(text: String) =
        rule
            .onAllNodesWithText(text, substring = false)
            .fetchSemanticsNodes()
            .first()
            .boundsInRoot.top

    @Test
    fun addPhoneButtonClearsEmailField() {
        render()
        val addPhone = buttonBounds("Add phone")
        val gap = labelTop("Email") - addPhone.bottom
        assertTrue(gap >= 4f, "Add phone bottom=${addPhone.bottom} must clear Email label, gap=$gap")
    }

    @Test
    fun addEmailButtonClearsAddressField() {
        render()
        val addEmail = buttonBounds("Add email")
        val gap = labelTop("Addresses") - addEmail.bottom
        assertTrue(gap >= 4f, "Add email bottom=${addEmail.bottom} must clear Addresses label, gap=$gap")
    }

    @Test
    fun addButtonsAreBelowTheirRowsInOrder() {
        render()
        val phone = buttonBounds("Add phone")
        val email = buttonBounds("Add email")
        val address = buttonBounds("Add address")
        assertTrue(phone.bottom <= email.top, "phone/email add buttons overlap: $phone vs $email")
        assertTrue(email.bottom <= address.top, "email/address add buttons overlap: $email vs $address")
    }
}
