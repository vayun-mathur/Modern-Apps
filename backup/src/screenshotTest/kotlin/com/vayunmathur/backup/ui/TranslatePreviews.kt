package com.vayunmathur.backup.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.backup.R
import com.vayunmathur.backup.data.BackendType
import com.vayunmathur.backup.data.BackupSettings
import com.vayunmathur.backup.platform.BackupUiState
import com.vayunmathur.library.ui.DynamicTheme

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val FIXED_LAST_RUN_MS = 1_786_500_000_000L
private const val BACKED_UP_FILE_COUNT = 12
private const val RESTORED_FILE_COUNT = 4
private const val RECOVERY_CARD_SCROLL_PX = 400

/**
 * Non-store screenshot captures (`group = "translate"`) covering every remaining UI state,
 * banner, and error message in `:backup` so `git.maproj.org/translate` has exact red-box
 * context for all translatable UI strings.
 */
class TranslatePreviews {

    private val configuredSaf = BackupSettings(
        backendType = BackendType.SAF,
        safTreeUri = "content://com.android.externalstorage.documents/tree/primary:Backups",
        appBackupEnabled = true,
        fileBackupEnabled = true,
        lastRun = FIXED_LAST_RUN_MS,
    )

    private val configuredWebDav = BackupSettings(
        backendType = BackendType.WEBDAV,
        webdavUrl = "https://cloud.example.com/dav",
        webdavUser = "alex",
        appBackupEnabled = true,
        fileBackupEnabled = true,
        lastRun = 0L,
    )

    private val sampleCode = listOf(
        "abandon", "ability", "able", "about", "above", "absent",
        "absorb", "abstract", "absurd", "abuse", "access", "accident",
    )

    @PreviewTest
    @Preview(name = "90-onboarding-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90OnboardingEmpty() {
        DynamicTheme(darkTheme = true) {
            OnboardingPreview(
                state = BackupUiState(
                    error = stringResource(R.string.error_folder_permission),
                    message = stringResource(R.string.status_folder_selected),
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-onboarding-confirm-code", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91OnboardingConfirmCode() {
        DynamicTheme(darkTheme = true) {
            OnboardingPreview(
                state = BackupUiState(generatedCode = sampleCode),
                initialScroll = RECOVERY_CARD_SCROLL_PX,
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-onboarding-restore", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92OnboardingRestore() {
        DynamicTheme(darkTheme = true) {
            OnboardingPreview(
                state = BackupUiState(),
                initialRestoreMode = true,
                initialScroll = RECOVERY_CARD_SCROLL_PX,
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-onboarding-recovery-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93OnboardingRecoveryError() {
        DynamicTheme(darkTheme = true) {
            OnboardingPreview(
                state = BackupUiState(
                    error = stringResource(R.string.error_recovery_invalid),
                    message = stringResource(R.string.status_recovery_saved),
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-onboarding-save-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94OnboardingSaveError() {
        DynamicTheme(darkTheme = true) {
            OnboardingPreview(
                state = BackupUiState(
                    error = stringResource(R.string.error_recovery_save_failed),
                    message = stringResource(R.string.status_recovery_accepted),
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-onboarding-webdav-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95OnboardingWebDavEmpty() {
        DynamicTheme(darkTheme = true) {
            OnboardingPreview(
                state = BackupUiState(
                    error = stringResource(R.string.error_webdav_url_empty),
                    message = stringResource(R.string.status_webdav_saved),
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "96-onboarding-webdav-invalid", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96OnboardingWebDavInvalid() {
        DynamicTheme(darkTheme = true) {
            OnboardingPreview(
                state = BackupUiState(
                    error = stringResource(R.string.error_webdav_url_invalid),
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-dashboard-working", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97DashboardWorking() {
        DynamicTheme(darkTheme = true) {
            DashboardPreview(
                state = BackupUiState(
                    settings = configuredWebDav,
                    hasKey = true,
                    busy = true,
                    error = stringResource(R.string.error_folder_picker_unavailable),
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "98-dashboard-backing-up", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98DashboardBackingUp() {
        DynamicTheme(darkTheme = true) {
            DashboardPreview(
                state = BackupUiState(
                    settings = configuredSaf,
                    hasKey = true,
                    busy = true,
                    message = stringResource(R.string.status_backing_up),
                    error = stringResource(R.string.error_media_permission),
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "99-dashboard-restoring", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99DashboardRestoring() {
        DynamicTheme(darkTheme = true) {
            DashboardPreview(
                state = BackupUiState(
                    settings = configuredSaf,
                    hasKey = true,
                    busy = true,
                    message = stringResource(R.string.status_restoring),
                    error = stringResource(R.string.error_permissions_unavailable),
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "99a-dashboard-backed-up", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99aDashboardBackedUp() {
        DynamicTheme(darkTheme = true) {
            DashboardPreview(
                state = BackupUiState(
                    settings = configuredSaf,
                    hasKey = true,
                    message = pluralStringResource(
                        R.plurals.status_backed_up_files,
                        BACKED_UP_FILE_COUNT,
                        BACKED_UP_FILE_COUNT,
                    ),
                    error = stringResource(R.string.error_no_destination),
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "99b-dashboard-restored", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99bDashboardRestored() {
        DynamicTheme(darkTheme = true) {
            DashboardPreview(
                state = BackupUiState(
                    settings = configuredSaf,
                    hasKey = true,
                    message = pluralStringResource(
                        R.plurals.status_restored_files,
                        RESTORED_FILE_COUNT,
                        RESTORED_FILE_COUNT,
                    ),
                    error = stringResource(R.string.error_no_recovery_code),
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "99c-dashboard-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99cDashboardError() {
        DynamicTheme(darkTheme = true) {
            DashboardPreview(
                state = BackupUiState(
                    settings = configuredSaf,
                    hasKey = true,
                    error = stringResource(R.string.error_operation_failed),
                ),
            )
        }
    }

    @Composable
    private fun OnboardingPreview(
        state: BackupUiState,
        initialRestoreMode: Boolean = false,
        initialScroll: Int = 0,
    ) {
        OnboardingScreen(
            state = state,
            onPickFolder = {},
            onSetWebDav = { _, _, _ -> },
            onGenerate = {},
            onConfirmNew = {},
            onRestoreWithCode = {},
            onDismissMessages = {},
            initialRestoreMode = initialRestoreMode,
            initialScroll = initialScroll,
        )
    }

    @Composable
    private fun DashboardPreview(state: BackupUiState) {
        DashboardScreen(
            state = state,
            onPickFolder = {},
            onSetWebDav = { _, _, _ -> },
            onAppBackupToggle = {},
            onFileBackupToggle = {},
            onBackupNow = {},
            onRestoreNow = {},
        )
    }
}
