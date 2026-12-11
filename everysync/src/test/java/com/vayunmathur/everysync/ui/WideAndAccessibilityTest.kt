package com.vayunmathur.everysync.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.vayunmathur.everysync.data.VaultMeta
import com.vayunmathur.everysync.platform.AccountDetailActions
import com.vayunmathur.everysync.platform.AccountDetailUiState
import com.vayunmathur.everysync.platform.AccountRow
import com.vayunmathur.everysync.platform.AccountsActions
import com.vayunmathur.everysync.platform.AccountsUiState
import com.vayunmathur.everysync.platform.VaultUiState
import com.vayunmathur.everysync.provider.DataType
import com.vayunmathur.everysync.sync.SnapshotStore
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class WideAndAccessibilityTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun accountDetailPlaceholderRendersPrompt() {
        rule.setContent { AccountDetailPlaceholder() }
        rule.onNodeWithText("Select an account", substring = true).assertIsDisplayed()
    }

    @Test
    fun syncErrorBannerHasPoliteLiveRegion() {
        rule.setContent { SyncErrorBanner(errorText = "Could not reach sync server") }
        rule
            .onNodeWithText("Could not reach sync server")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test
    fun accountsScreenExposesContextualDescriptionsAndLiveStatus() {
        rule.setContent {
            AccountsScreen(
                state =
                    AccountsUiState(
                        selectedAccountName = "Personal vaults",
                        accounts =
                            listOf(
                                AccountRow(
                                    accountName = "Personal vaults",
                                    providerId = "e2ee",
                                    syncing = true,
                                ),
                            ),
                    ),
                actions = AccountsActions.Noop,
            )
        }
        rule.onNodeWithContentDescription("Add account").assertExists()
        rule.onNodeWithContentDescription("Sync Personal vaults").assertExists()
        rule
            .onNodeWithText("Syncing…")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun expandedAccountDetailRendersTwoColumnsAndHeadings() {
        val vault =
            VaultUiState(
                meta =
                    VaultMeta(
                        vaultId = "v-wide-1",
                        dataType = "contacts",
                        title = "Family",
                        keyB64 = "",
                        ownerDeviceId = "dev-1",
                    ),
            )
        val snap =
            SnapshotStore.SnapshotMeta(
                vaultId = "v-wide-1",
                dataType = "contacts",
                dayEpochMs = 1_700_000_000_000L,
                recordCount = 2,
            )
        rule.setContent {
            Box(Modifier.size(1280.dp, 800.dp)) {
                AccountDetailScreen(
                    state =
                        AccountDetailUiState(
                            accountName = "Main account",
                            providerId = "e2ee",
                            enabledTypes = setOf(DataType.CONTACTS, DataType.NOTES),
                            vaults = listOf(vault),
                            snapshots = listOf(snap),
                            deviceId = "dev-1",
                        ),
                    actions = AccountDetailActions.Noop,
                )
            }
        }
        rule
            .onNodeWithText("Synced data")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        rule
            .onNodeWithText("Personal vaults")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        rule.onNodeWithContentDescription("Refresh Family").assertExists()
        rule
            .onNodeWithText("Recovery snapshots")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
    }

    @Test
    fun snapshotSectionAnnouncesRestoringStatus() {
        rule.setContent {
            SnapshotSection(
                snapshots = emptyList(),
                restoring = true,
                onRestoreRequest = {},
                onSnapshotNow = {},
            )
        }
        rule
            .onNodeWithText("Restoring snapshot…")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }
}
