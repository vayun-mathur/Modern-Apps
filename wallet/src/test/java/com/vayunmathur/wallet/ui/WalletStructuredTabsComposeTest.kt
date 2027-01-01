package com.vayunmathur.wallet.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.IconQrCode
import com.vayunmathur.library.ui.IconStore
import com.vayunmathur.library.ui.IconVerify
import com.vayunmathur.library.ui.RouteTab
import com.vayunmathur.library.ui.TabbedPagerScaffold
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.wallet.Route
import com.vayunmathur.wallet.data.IdentityDocument
import com.vayunmathur.wallet.domain.IdentityCodec
import com.vayunmathur.wallet.domain.IdentityDocumentType
import com.vayunmathur.wallet.domain.IdentityFields
import com.vayunmathur.wallet.platform.CardsListActions
import com.vayunmathur.wallet.platform.CardsListUiState
import com.vayunmathur.wallet.platform.IdentityDetailActions
import com.vayunmathur.wallet.platform.IdentityDetailUiState
import com.vayunmathur.wallet.platform.IdentityDocumentDraft
import com.vayunmathur.wallet.platform.IdentityListActions
import com.vayunmathur.wallet.platform.IdentityListUiState
import org.junit.Rule
import org.junit.runner.RunWith
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class WalletStructuredTabsComposeTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun switchesAcrossPassesCardsAndIdentityTabsAndHandlesLockGate() {
        val backStack = NavBackStack<Route>(arrayOf(Route.PassList))
        var unlocked by mutableStateOf(false)
        val passportDoc = samplePassportDocument()

        rule.setContent {
            DynamicTheme {
                TabbedPagerScaffold(
                    backStack = backStack,
                    tabs =
                        listOf(
                            RouteTab<Route>(Route.PassList, "Passes") { IconQrCode() },
                            RouteTab<Route>(Route.Cards, "Cards") { IconStore() },
                            RouteTab<Route>(Route.Identity, "Identity") { IconVerify() },
                        ),
                ) { current ->
                    when (current) {
                        Route.PassList ->
                            PassListScreen(
                                passes = emptyList(),
                                decodeFields = { emptyList() },
                                onImport = {},
                                onPassClick = {},
                                nowMs = FIXED_NOW_MS,
                            )
                        Route.Cards ->
                            CardsListScreen(
                                state = CardsListUiState(cards = emptyList(), nowMs = FIXED_NOW_MS),
                                actions = CardsListActions(decodeFields = { emptyList() }, onCardClick = {}),
                            )
                        Route.Identity ->
                            IdentityListScreen(
                                state =
                                    IdentityListUiState(
                                        documents = listOf(passportDoc),
                                        lockEnabled = true,
                                        isUnlocked = unlocked,
                                        deviceCanAuthenticate = true,
                                        nowMs = FIXED_NOW_MS,
                                    ),
                                actions =
                                    IdentityListActions(
                                        onDocumentClick = {},
                                        onUnlockClick = { unlocked = true },
                                        onLockNow = { unlocked = false },
                                    ),
                            )
                        else -> Unit
                    }
                }
            }
        }

        // Starts on Passes tab.
        rule.onNodeWithText("No passes yet", substring = true).assertIsDisplayed()

        // Switch to Cards tab.
        rule.onNodeWithText("Cards").performClick()
        rule.waitForIdle()
        assertEquals(Route.Cards, backStack.last())
        rule.onNodeWithText("No cards yet", substring = true).assertIsDisplayed()

        // Switch to Identity tab -> locked by default, hides document until unlocked.
        rule.onNodeWithText("Identity").performClick()
        rule.waitForIdle()
        assertEquals(Route.Identity, backStack.last())
        rule.onNodeWithText("Identity is locked").assertIsDisplayed()
        rule.onNodeWithText("Ada Lovelace").assertDoesNotExist()

        // Unlock Identity -> displays passport with masked number & 6-month travel warning.
        rule.onNodeWithText("Unlock Identity").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Ada Lovelace").assertIsDisplayed()
        rule.onNodeWithText("••••1299").assertIsDisplayed()
        rule.onNodeWithText("Expires within 6 months").assertIsDisplayed()
    }

    @Test
    fun identityDetailMasksSensitiveNumberByDefaultAndTogglesReveal() {
        val passportDoc = samplePassportDocument()
        var copiedValue = ""

        rule.setContent {
            DynamicTheme {
                IdentityDetailScreen(
                    state = IdentityDetailUiState(document = passportDoc, nowMs = FIXED_NOW_MS),
                    actions =
                        IdentityDetailActions(
                            onNavigateBack = {},
                            onCopyValue = { _, value -> copiedValue = value },
                        ),
                )
            }
        }

        // Masked by default; raw passport number is hidden until revealed.
        rule.onNodeWithText("Expires within 6 months").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("••••1299").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("533401299").assertDoesNotExist()

        // Reveal eye toggle exposes the real passport number.
        rule.onNodeWithContentDescription("Reveal value").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("533401299").performScrollTo().assertIsDisplayed()

        // One-tap copy copies raw passport number.
        rule.onNodeWithContentDescription("Copy Passport number").performScrollTo().performClick()
        assertEquals("533401299", copiedValue)

        // Hide toggle re-masks it.
        rule.onNodeWithContentDescription("Hide value").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("••••1299").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("533401299").assertDoesNotExist()
    }

    @Test
    fun identityEditorCreatesStructuredTaxSocialDocument() {
        var savedDraft: IdentityDocumentDraft? = null

        rule.setContent {
            DynamicTheme {
                IdentityEditorScreen(
                    existingDocument = null,
                    documentType = IdentityDocumentType.TAX_SOCIAL_ID,
                    actions =
                        IdentityEditorActions(
                            onNavigateBack = {},
                            onSave = { savedDraft = it },
                        ),
                )
            }
        }

        rule.onNodeWithText("Full name").performScrollTo().performTextInput("Priya Sharma")
        rule.onNodeWithText("ID number").performScrollTo().performTextInput("ABCDE1234F")
        rule.onNodeWithText("Save").performScrollTo().performClick()
        rule.waitForIdle()

        val draft = assertNotNull(savedDraft)
        assertTrue(draft.fields is IdentityFields.TaxSocialId)
        val tax = draft.fields
        assertEquals("Priya Sharma", tax.fullName)
        assertEquals("ABCDE1234F", tax.idNumber)
    }

    private fun samplePassportDocument(): IdentityDocument =
        IdentityDocument(
            id = "id-passport-ada",
            type = IdentityDocumentType.PASSPORT.name,
            title = "Ada Lovelace",
            subtitle = "United Kingdom (GB)",
            fieldsJson =
                IdentityCodec.encode(
                    IdentityFields.Passport(
                        fullName = "Ada Lovelace",
                        issuingCountryCode = "GB",
                        nationalityCode = "GB",
                        passportNumber = "533401299",
                        dateOfBirth = "1990-12-10",
                        issueDate = "2017-01-01",
                        expiryDate = "2026-12-01",
                    ),
                ),
            createdAt = FIXED_NOW_MS,
            updatedAt = FIXED_NOW_MS,
        )

    private companion object {
        // 2026-08-12T06:40:00Z — passport expiring 2026-12-01 triggers 6-month travel warning.
        const val FIXED_NOW_MS = 1_786_500_000_000L
    }
}
