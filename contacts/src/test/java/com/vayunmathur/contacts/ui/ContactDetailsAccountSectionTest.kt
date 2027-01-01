package com.vayunmathur.contacts.ui

import android.content.Context
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.contacts.R
import com.vayunmathur.contacts.data.CDKPhone
import com.vayunmathur.contacts.data.Contact
import com.vayunmathur.contacts.data.ContactDetails
import com.vayunmathur.contacts.data.LOCAL_ACCOUNT_TYPE
import com.vayunmathur.contacts.data.Name
import com.vayunmathur.contacts.data.PhoneNumber
import com.vayunmathur.contacts.data.SIM_ACCOUNT_TYPE
import com.vayunmathur.contacts.platform.ContactAccount
import com.vayunmathur.contacts.platform.ContactDetailsUiState
import com.vayunmathur.contacts.platform.ContactsActions
import com.vayunmathur.library.ui.DynamicTheme
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

/** Compose UI tests verifying storage account display on [ContactDetailsScreen] (#1061). */
@RunWith(RobolectricTestRunner::class)
class ContactDetailsAccountSectionTest {
    @get:Rule
    val rule = createComposeRule()

    private val ctx: Context
        get() = ApplicationProvider.getApplicationContext()

    private fun sampleContact(
        accountName: String?,
        accountType: String?,
        simIndex: Long? = null,
    ): Contact =
        Contact(
            id = if (accountType == SIM_ACCOUNT_TYPE) -1_000_000_001L else 42L,
            accountType = accountType,
            accountName = accountName,
            isFavorite = false,
            details =
                ContactDetails.empty().copy(
                    names = listOf(Name(1L, "", "Aisha", "", "Rahman", "")),
                    phoneNumbers = listOf(PhoneNumber(2L, "+1 415 555 0102", CDKPhone.TYPE_MOBILE)),
                ),
            simIndex = simIndex,
        )

    @Test
    fun localDefaultAccountDisplaysOnDevice() {
        rule.setContent {
            DynamicTheme {
                ContactDetailsScreen(
                    state = ContactDetailsUiState(contact = sampleContact(null, null)),
                    actions = ContactsActions.Noop,
                )
            }
        }

        val scroller = rule.onNode(hasScrollAction())
        val onDevice = ctx.getString(R.string.on_device)
        scroller.performScrollToNode(hasText(onDevice))
        rule.onNodeWithText(onDevice).assertExists()
        rule.onNodeWithText(ctx.getString(R.string.account)).assertExists()
    }

    @Test
    fun customLocalAccountDisplaysNameWithOnDeviceType() {
        rule.setContent {
            DynamicTheme {
                ContactDetailsScreen(
                    state = ContactDetailsUiState(contact = sampleContact("Work", LOCAL_ACCOUNT_TYPE)),
                    actions = ContactsActions.Noop,
                )
            }
        }

        val expected = ctx.getString(R.string.account_display_format, "Work", ctx.getString(R.string.on_device))
        val scroller = rule.onNode(hasScrollAction())
        scroller.performScrollToNode(hasText(expected))
        rule.onNodeWithText(expected).assertExists()
        rule.onNodeWithText(ctx.getString(R.string.account)).assertExists()
    }

    @Test
    fun simContactDisplaysMappedSimAccountLabel() {
        val simContact = sampleContact(accountName = "1", accountType = SIM_ACCOUNT_TYPE, simIndex = 5L)
        rule.setContent {
            DynamicTheme {
                ContactDetailsScreen(
                    state =
                        ContactDetailsUiState(
                            contact = simContact,
                            accountLabels = mapOf("$SIM_ACCOUNT_TYPE|1" to "SIM 1 — T-Mobile"),
                        ),
                    actions = ContactsActions.Noop,
                )
            }
        }

        val scroller = rule.onNode(hasScrollAction())
        scroller.performScrollToNode(hasText("SIM 1 — T-Mobile"))
        rule.onNodeWithText("SIM 1 — T-Mobile").assertExists()
        rule.onNodeWithText(ctx.getString(R.string.account)).assertExists()
    }

    @Test
    fun syncedDavx5ContactDisplaysReadableProviderLabel() {
        val davContact =
            sampleContact(
                accountName = "user@example.com",
                accountType = "at.bitfire.davdroid.address_book",
            )
        rule.setContent {
            DynamicTheme {
                ContactDetailsScreen(
                    state = ContactDetailsUiState(contact = davContact),
                    actions = ContactsActions.Noop,
                )
            }
        }

        val scroller = rule.onNode(hasScrollAction())
        scroller.performScrollToNode(hasText("user@example.com (DAVx5)"))
        rule.onNodeWithText("user@example.com (DAVx5)").assertExists()
        rule.onNodeWithText(ctx.getString(R.string.account)).assertExists()
    }

    @Test
    fun multiRawContactDisplaysAllStorageAccountsAndHidesMessengers() {
        val googleContact =
            sampleContact(
                accountName = "aisha@gmail.com",
                accountType = "com.google",
            )
        rule.setContent {
            DynamicTheme {
                ContactDetailsScreen(
                    state =
                        ContactDetailsUiState(
                            contact = googleContact,
                            linkedAccounts =
                                listOf(
                                    ContactAccount("aisha@gmail.com", "com.google"),
                                    ContactAccount("user@example.com", "at.bitfire.davdroid.address_book"),
                                    ContactAccount("WhatsApp", "com.whatsapp"),
                                ),
                        ),
                    actions = ContactsActions.Noop,
                )
            }
        }

        val expected = "aisha@gmail.com (Google), user@example.com (DAVx5)"
        val scroller = rule.onNode(hasScrollAction())
        scroller.performScrollToNode(hasText(expected))
        rule.onNodeWithText(expected).assertExists()
        assertEquals(0, rule.onAllNodesWithText("WhatsApp", substring = true).fetchSemanticsNodes().size)
    }
}
