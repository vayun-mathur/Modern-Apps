package com.vayunmathur.passwords.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performTextInput
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import org.junit.Before
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KdbxSyncSectionComposeTest {

    @get:Rule val rule = createComposeRule()

    @Before fun setUp() {
        FakeAndroidKeyStore.install()
        // DataStore files survive between tests in this sandbox; reset the
        // quarantine state the quarantine test sets.
        val ctx = androidx.test.core.app.ApplicationProvider
            .getApplicationContext<android.content.Context>()
        kotlinx.coroutines.runBlocking {
            com.vayunmathur.passwords.sync.KdbxSyncSettings.clearQuarantine(ctx)
        }
    }

    @Test fun sectionShowsSyncRows() {
        rule.setContent { KdbxSyncSection() }
        rule.onNodeWithText("KDBX Sync").assertIsDisplayed()
        rule.onNodeWithText("Sync with a KDBX file").assertIsDisplayed()
        rule.onNodeWithText("KDBX file").assertIsDisplayed()
        rule.onNodeWithText("Vault password").assertIsDisplayed()
        rule.onNodeWithText("Last sync").assertIsDisplayed()
        rule.onNodeWithText("Sync now").assertIsDisplayed()
    }

    @Test fun vaultPasswordRowRequestsDialogRoute() {
        var requested = false
        rule.setContent { KdbxSyncSection(onOpenVaultPassword = { requested = true }) }
        rule.onNodeWithText("Vault password").performClick()
        // The dialog is a route: the section only requests the destination.
        assertTrue(requested)
    }

    @Test fun vaultPasswordDialogOpensAndCancels() {
        var dismissed = false
        rule.setContent {
            com.vayunmathur.passwords.ui.dialogs.VaultPasswordDialog(
                onDismiss = { dismissed = true },
                onSave = {},
            )
        }
        rule.onNodeWithText("Save").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        assertTrue(dismissed)
    }

    @Test fun vaultPasswordDialogSavesEnteredPassword() {
        var saved: String? = null
        rule.setContent {
            com.vayunmathur.passwords.ui.dialogs.VaultPasswordDialog(
                onDismiss = {},
                onSave = { saved = it },
            )
        }
        // The dialog's text field is the editable node in the dialog.
        rule.onAllNodes(hasSetTextAction())[0].performTextInput("vault-pw-123")
        rule.onNodeWithText("Save").performClick()
        assertEquals("vault-pw-123", saved)
    }

    @Test fun quarantinedStateShowsReviewRowAndResolveDialog() {
        val ctx = androidx.test.core.app.ApplicationProvider
            .getApplicationContext<android.content.Context>()
        kotlinx.coroutines.runBlocking {
            com.vayunmathur.passwords.sync.KdbxSyncSettings
                .recordQuarantine(ctx, com.vayunmathur.passwords.sync.KdbxSyncSettings.QUARANTINE_FOREIGN_DELETE)
        }
        var resolveReason: String? = null
        rule.setContent {
            KdbxSyncSection(onOpenResolveQuarantine = { resolveReason = it })
        }
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText("Review paused sync").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Review paused sync").assertIsDisplayed()
        rule.onNodeWithText("Review paused sync").performClick()
        // The confirmation is a route: the section only requests it, with the reason.
        assertTrue(resolveReason != null)
    }

    @Test fun fileMenuShowsChooseAndCreate() {
        rule.setContent { KdbxSyncSection() }
        rule.onNodeWithText("KDBX file").performClick()
        rule.onNodeWithText("Choose existing file").assertIsDisplayed()
        rule.onNodeWithText("Create new file").assertIsDisplayed()
    }
}
