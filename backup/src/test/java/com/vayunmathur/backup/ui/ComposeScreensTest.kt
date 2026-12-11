package com.vayunmathur.backup.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.vayunmathur.backup.data.BackendType
import com.vayunmathur.backup.data.BackupSettings
import com.vayunmathur.backup.platform.BackupUiState
import com.vayunmathur.backup.ui.components.BackendSection
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class ComposeScreensTest {
    @get:Rule val rule = createComposeRule()

    @Test fun dashboardShowsStatusAndActions() {
        var backup = 0; var restore = 0; var picked = 0
        var appToggle: Boolean? = null; var fileToggle: Boolean? = null
        rule.setContent {
            DashboardScreen(
                state = BackupUiState(
                    settings = BackupSettings(BackendType.WEBDAV, webdavUrl = "https://dav.example.com", lastRun = 0L),
                    message = "All good", busy = false,
                ),
                onPickFolder = { picked++ },
                onSetWebDav = { _, _, _ -> },
                onAppBackupToggle = { appToggle = it },
                onFileBackupToggle = { fileToggle = it },
                onBackupNow = { backup++ },
                onRestoreNow = { restore++ },
            )
        }
        rule.onNodeWithText("Backup").assertIsDisplayed()
        rule.onNodeWithText("All good").assertIsDisplayed()
        rule.onNodeWithText("Status").assertIsDisplayed()
        rule.onAllNodesWithText("WebDAV: https://dav.example.com").assertCountEquals(2)
        rule.onNodeWithText("No backups yet").assertIsDisplayed()
        rule.onNodeWithText("What to back up").assertIsDisplayed()
        rule.onNodeWithText("Back up files now").performScrollTo().assertIsDisplayed().performClick()
        rule.onNodeWithText("Restore files").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(1, backup); assertEquals(1, restore)
        // Switches are present and toggleable via their list item rows
        rule.onNodeWithText("App data").performScrollTo().assertIsDisplayed().performClick()
        rule.onNodeWithText("Photos, videos & audio").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(true, appToggle)
        assertEquals(true, fileToggle)
    }

    @Test fun dashboardBusyDisablesActionsAndShowsWorking() {
        rule.setContent {
            DashboardScreen(
                state = BackupUiState(settings = BackupSettings(lastRun = 1700000000000L), error = "oops", busy = true),
                onPickFolder = {}, onSetWebDav = { _, _, _ -> },
                onAppBackupToggle = {}, onFileBackupToggle = {}, onBackupNow = {}, onRestoreNow = {},
            )
        }
        rule.onNodeWithText("oops").assertIsDisplayed()
        rule.onNodeWithText("Working…").assertIsDisplayed()
        rule.onNodeWithText("Back up files now").assertIsNotEnabled()
        rule.onNodeWithText("Restore files").assertIsNotEnabled()
    }

    @Test fun dashboardBusyWithMessageDoesNotDuplicateWorking() {
        rule.setContent {
            DashboardScreen(
                state = BackupUiState(message = "Backing up files…", busy = true),
                onPickFolder = {}, onSetWebDav = { _, _, _ -> },
                onAppBackupToggle = {}, onFileBackupToggle = {}, onBackupNow = {}, onRestoreNow = {},
            )
        }
        rule.onNodeWithText("Backing up files…").assertIsDisplayed()
        rule.onAllNodesWithText("Working…").assertCountEquals(0)
    }

    @Test fun onboardingGenerateAndConfirm() {
        var generated = 0; var confirmed: List<String>? = null; var dismissed = 0
        rule.setContent {
            OnboardingScreen(
                state = BackupUiState(generatedCode = emptyList()),
                onPickFolder = {}, onSetWebDav = { _, _, _ -> },
                onGenerate = { generated++ },
                onConfirmNew = { confirmed = it },
                onRestoreWithCode = {},
                onDismissMessages = { dismissed++ },
            )
        }
        rule.onNodeWithText("Set up Backup").assertIsDisplayed()
        rule.onNodeWithText("Recovery code").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Generate recovery code").performScrollTo().performClick()
        assertEquals(1, generated); assertTrue(dismissed >= 1)
        assertEquals(null, confirmed)
    }

    @Test fun onboardingShowsGeneratedCodeAndConfirms() {
        val code = listOf("abandon", "ability", "able")
        var confirmed: List<String>? = null
        rule.setContent {
            OnboardingScreen(
                state = BackupUiState(generatedCode = code, error = "bad code"),
                onPickFolder = {}, onSetWebDav = { _, _, _ -> },
                onGenerate = {}, onConfirmNew = { confirmed = it },
                onRestoreWithCode = {}, onDismissMessages = {},
            )
        }
        rule.onNodeWithText("bad code").assertIsDisplayed()
        rule.onNodeWithText("1. abandon\n2. ability\n3. able").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("I saved my code").performScrollTo().performClick()
        assertEquals(code, confirmed)
    }

    @Test fun onboardingRestoreFlow() {
        var restored: List<String>? = null
        rule.setContent {
            OnboardingScreen(
                state = BackupUiState(message = "welcome"),
                onPickFolder = {}, onSetWebDav = { _, _, _ -> },
                onGenerate = {}, onConfirmNew = {},
                onRestoreWithCode = { restored = it }, onDismissMessages = {},
            )
        }
        rule.onNodeWithText("welcome").assertIsDisplayed()
        rule.onNodeWithText("Restore existing").performScrollTo().performClick()
        rule.onNodeWithText("12-word recovery code").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Restore with code").assertIsNotEnabled()
        rule.onNodeWithText("12-word recovery code").performScrollTo().performTextInput("abandon ability able")
        rule.onNodeWithText("Restore with code").performScrollTo().assertIsEnabled().performClick()
        assertEquals(listOf("abandon", "ability", "able"), restored)
    }

    @Test fun backendSectionWebDavForm() {
        var picked = 0; var saved: Triple<String, String, String>? = null
        rule.setContent {
            androidx.compose.foundation.layout.Column(
                modifier = androidx.compose.ui.Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()),
            ) {
                BackendSection(
                    settings = BackupSettings(BackendType.NONE),
                    onPickFolder = { picked++ },
                    onSetWebDav = { u, user, p -> saved = Triple(u, user, p) },
                )
            }
        }
        rule.onNodeWithText("Backup destination").assertIsDisplayed()
        rule.onNodeWithText("No destination selected").assertIsDisplayed()
        rule.onNodeWithText("Choose folder").performClick()
        assertEquals(1, picked)
        rule.onNodeWithText("Save WebDAV").assertIsNotEnabled()
        rule.onNodeWithText("WebDAV URL").performScrollTo().performTextInput(" https://dav.example.com ")
        rule.onNodeWithText("Username").performScrollTo().performTextInput(" alice ")
        rule.onNodeWithText("Password").performScrollTo().performTextInput("secret")
        rule.onNodeWithText("Save WebDAV").performScrollTo().assertIsEnabled().performClick()
        assertEquals(Triple("https://dav.example.com", "alice", "secret"), saved)
    }

    @Test fun loadingScreenShowsAppTitleWithoutOnboardingOrDashboardContent() {
        rule.setContent { BackupLoadingScreen() }
        rule.onNodeWithText("Backup").assertIsDisplayed()
        rule.onAllNodesWithText("Set up Backup").assertCountEquals(0)
        rule.onAllNodesWithText("What to back up").assertCountEquals(0)
    }

    @Test fun backendSectionPrefillsSettings() {
        rule.setContent {
            BackendSection(
                settings = BackupSettings(BackendType.WEBDAV, webdavUrl = "https://h", webdavUser = "bob"),
                onPickFolder = {}, onSetWebDav = { _, _, _ -> },
            )
        }
        rule.onNodeWithText("WebDAV: https://h").assertIsDisplayed()
        rule.onNodeWithText("https://h").assertIsDisplayed()
        rule.onNodeWithText("bob").assertIsDisplayed()
    }

    @Test fun onboardingAndBackendFormsSurviveStateRestoration() {
        val restoration = StateRestorationTester(rule)
        restoration.setContent {
            OnboardingScreen(
                state = BackupUiState(),
                onPickFolder = {},
                onSetWebDav = { _, _, _ -> },
                onGenerate = {},
                onConfirmNew = {},
                onRestoreWithCode = {},
                onDismissMessages = {},
            )
        }
        rule.onNodeWithText("WebDAV URL").performScrollTo().performTextInput("https://dav.example.com")
        rule.onNodeWithText("Username").performScrollTo().performTextInput("alice")
        rule.onNodeWithText("Restore existing").performScrollTo().performClick()
        rule.onNodeWithText("12-word recovery code").performScrollTo().performTextInput("abandon ability able")

        restoration.emulateSavedInstanceStateRestore()

        rule.onNodeWithText("https://dav.example.com").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("alice").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("abandon ability able").performScrollTo().assertIsDisplayed()
    }

    @Test fun dashboardSemanticsExposeHeadingsAndLiveRegions() {
        rule.setContent {
            DashboardScreen(
                state = BackupUiState(error = "Storage full", message = "Retrying"),
                onPickFolder = {},
                onSetWebDav = { _, _, _ -> },
                onAppBackupToggle = {},
                onFileBackupToggle = {},
                onBackupNow = {},
                onRestoreNow = {},
            )
        }
        rule.onNodeWithText("Status").assert(isHeading())
        rule.onNodeWithText("What to back up").assert(isHeading())
        rule.onNodeWithText("Backup destination").assert(isHeading())
        rule.onNodeWithText("Storage full").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive),
        )
        rule.onNodeWithText("Retrying").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
        )
    }

    @org.robolectric.annotation.Config(qualifiers = "w1000dp-h900dp")
    @Test fun wideBackendSectionRendersAllFields() {
        rule.setContent {
            Box(Modifier.width(600.dp)) {
                BackendSection(
                    settings = BackupSettings(BackendType.NONE),
                    onPickFolder = {},
                    onSetWebDav = { _, _, _ -> },
                )
            }
        }
        rule.onNodeWithText("Backup destination").assert(isHeading()).assertIsDisplayed()
        rule.onNodeWithText("WebDAV URL").assertIsDisplayed()
        rule.onNodeWithText("Username").assertIsDisplayed()
        rule.onNodeWithText("Password").assertIsDisplayed()
        rule.onNodeWithText("Save WebDAV").assertIsDisplayed()
    }

    @org.robolectric.annotation.Config(qualifiers = "w1000dp-h900dp")
    @Test fun expandedDashboardShowsTwoColumnContentWithoutScroll() {
        rule.setContent {
            DashboardScreen(
                state = BackupUiState(
                    settings = BackupSettings(BackendType.SAF, safTreeUri = "content://tree/primary%3ABackups"),
                ),
                onPickFolder = {},
                onSetWebDav = { _, _, _ -> },
                onAppBackupToggle = {},
                onFileBackupToggle = {},
                onBackupNow = {},
                onRestoreNow = {},
            )
        }
        rule.onNodeWithText("Status").assertIsDisplayed()
        rule.onNodeWithText("What to back up").assertIsDisplayed()
        rule.onNodeWithText("Back up files now").assertIsDisplayed()
        rule.onNodeWithText("Backup destination").assertIsDisplayed()
        rule.onNodeWithText("Save WebDAV").assertIsDisplayed()
    }

    @org.robolectric.annotation.Config(qualifiers = "w1000dp-h900dp")
    @Test fun expandedOnboardingShowsDestinationAndRecoverySideBySide() {
        rule.setContent {
            OnboardingScreen(
                state = BackupUiState(),
                onPickFolder = {},
                onSetWebDav = { _, _, _ -> },
                onGenerate = {},
                onConfirmNew = {},
                onRestoreWithCode = {},
                onDismissMessages = {},
            )
        }
        rule.onNodeWithText("Backup destination").assertIsDisplayed()
        rule.onNodeWithText("Recovery code").assertIsDisplayed()
        rule.onNodeWithText("Generate recovery code").assertIsDisplayed()
    }
}
