package com.vayunmathur.wallet.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.wallet.data.Pass
import com.vayunmathur.wallet.domain.PassField
import org.junit.Rule
import org.junit.runner.RunWith
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class WalletUiStatesTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun detailPlaceholderShowsPromptAndTriggersImport() {
        var importClicks = 0
        rule.setContent {
            DynamicTheme {
                PassDetailPlaceholder(onImport = { importClicks++ })
            }
        }
        rule.onNodeWithText("Select a pass to view details").assertIsDisplayed()
        rule.onNodeWithText("Import pass").assertIsDisplayed().performClick()
        assertEquals(1, importClicks)
    }

    @Test
    fun passDetailNotFoundHidesActionsAndHandlesBack() {
        var navigatedBack = false
        rule.setContent {
            DynamicTheme {
                PassDetailScreen(
                    pass = null,
                    decodeFields = { emptyList() },
                    onNavigateBack = { navigatedBack = true },
                    onShare = {},
                    onDelete = {},
                    nowMs = FIXED_NOW_MS,
                )
            }
        }
        rule.onNodeWithText("Pass not found").assertIsDisplayed()
        rule.onNodeWithContentDescription("Share pass").assertDoesNotExist()
        rule.onNodeWithContentDescription("Delete pass").assertDoesNotExist()
        rule.onNodeWithContentDescription("Back").performClick()
        assertTrue(navigatedBack)
    }

    @Test
    fun widePassListGridRendersGroupedPassesAndSelectedState() {
        val boarding = samplePass(id = "p:1", kind = "BOARDING_PASS", logoText = "Skyline 402", org = "Skyline Air")
        val ticket = samplePass(id = "p:2", kind = "EVENT_TICKET", logoText = "Symphony Gala", org = "Civic Hall")
        var clickedId: String? = null
        rule.setContent {
            DynamicTheme {
                Box(Modifier.size(width = 720.dp, height = 800.dp)) {
                    PassListScreen(
                        passes = listOf(boarding, ticket),
                        decodeFields = { listOf(PassField("k", "Gate", "A4")) },
                        onImport = {},
                        onPassClick = { clickedId = it.id },
                        selectedPassId = boarding.id,
                        nowMs = FIXED_NOW_MS,
                    )
                }
            }
        }
        rule.onNode(hasText("Boarding passes") and isHeading()).assertIsDisplayed()
        rule.onNodeWithText("Event tickets").assertIsDisplayed()
        rule.onNodeWithText("Skyline 402").assertIsSelected()
        rule.onNodeWithText("Symphony Gala").performClick()
        assertEquals(ticket.id, clickedId)
    }

    @Test
    fun deletePassDialogCancelAndConfirmCallbacksWork() {
        val pass = samplePass(id = "p:del", kind = "COUPON", logoText = "", org = "Shop", description = "10% Coupon")
        var cancelled = 0
        var confirmed: Pass? = null
        rule.setContent {
            DynamicTheme {
                DeletePassDialog(
                    pass = pass,
                    onConfirm = { confirmed = it },
                    onDismiss = { cancelled++ },
                )
            }
        }
        rule.onNodeWithText("Delete pass?").assertIsDisplayed()
        rule.onNodeWithText("10% Coupon will be removed, including its stored .pkpass file.").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(1, cancelled)
        rule.onNodeWithText("Delete").performClick()
        assertEquals(pass, confirmed)
    }

    private fun samplePass(
        id: String,
        kind: String,
        logoText: String,
        org: String,
        description: String = "Sample Pass",
    ): Pass =
        Pass(
            id = id,
            serialNumber = id,
            passTypeIdentifier = "pass.com.vayunmathur.test",
            kind = kind,
            organizationName = org,
            description = description,
            logoText = logoText,
            fileName = "sample.pkpass",
            importedAt = FIXED_NOW_MS,
            trust = "VERIFIED_MANIFEST",
            relevantDate = "2099-06-15T09:00:00Z",
            expirationDate = "",
            backgroundColor = "rgb(20, 80, 160)",
            foregroundColor = "rgb(255, 255, 255)",
            primaryFieldsJson = "[]",
            secondaryFieldsJson = "[]",
            auxiliaryFieldsJson = "[]",
            backFieldsJson = "[]",
            barcodeFormat = "PKBarcodeFormatQR",
            barcodeMessage = "TEST-123",
        )

    private companion object {
        const val FIXED_NOW_MS = 1_800_000_000_000L
    }
}
