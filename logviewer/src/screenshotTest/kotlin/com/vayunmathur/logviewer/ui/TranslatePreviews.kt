package com.vayunmathur.logviewer.ui

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.IconCopy
import com.vayunmathur.library.ui.IconSave
import com.vayunmathur.library.ui.IconShare
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.logviewer.R
import com.vayunmathur.logviewer.domain.LogKind
import com.vayunmathur.logviewer.domain.LogLevel
import com.vayunmathur.logviewer.platform.ExtraAction
import com.vayunmathur.logviewer.platform.LogViewerActions
import com.vayunmathur.logviewer.platform.LogViewerUiState
import com.vayunmathur.logviewer.platform.LogcatFilters
import com.vayunmathur.logviewer.platform.LogcatReader
import com.vayunmathur.logviewer.ui.dialogs.TextInputDialog

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val EXPANDED = "spec:width=1280dp,height=800dp,dpi=240"

private object TranslatePreviewActions : LogViewerActions {
    override fun copy() {}

    override fun share() {}

    override fun report() {}

    override fun save(uri: Uri) {}

    override fun zoom(factor: Float) {}

    override fun setBuffers(buffers: List<String>) {}

    override fun setLevel(level: LogLevel) {}

    override fun setFilter(regex: String) {}

    override fun perform(action: ExtraAction) {}

    override fun dismissStackTrace() {}

    override fun copyStackTrace() {}
}

private val REPORT_LINES =
    listOf(
        "type: crash",
        "osVersion: google/cheetah/cheetah:14/UP1A.231105.003/11010345:user/release-keys",
        "package: com.vayunmathur.camera:10402",
        "process: com.vayunmathur.camera",
        "java.lang.IllegalStateException: Camera device already closed",
        "    at com.vayunmathur.camera.CaptureSession.submit(CaptureSession.kt:88)",
    )

private val LOGCAT_LINES =
    listOf(
        "07-15 14:32:11.408  1234  1234 I CameraSession: opening back camera",
        "07-15 14:32:11.512  1234  1287 D CameraSession: configured preview surface",
        "07-15 14:32:12.003  1234  1287 W CameraSession: frame drop detected",
        "07-15 14:32:12.611  1234  1287 I CameraSession: capture complete",
    )

@Composable
private fun PreviewSnackbar(message: String) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        shape = RoundedCornerShape(4.dp),
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        shadowElevation = 6.dp,
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
        )
    }
}

@Composable
private fun PreviewFabMenuItem(
    label: String,
    icon: @Composable () -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shadowElevation = 3.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            icon()
            Text(text = label, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/**
 * Translator-context screenshots (`group = "translate"`): non-store states
 * (titles, empty/error states, expanded filter panel, validation errors,
 * expanded share menu, and snackbars) so every UI string has an exact red-box
 * entry in `metadata_data/photos/logviewer/strings.json`.
 */
class TranslatePreviews {
    @PreviewTest
    @Preview(name = "90-error-report-actions", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90ErrorReportActions() {
        DynamicTheme(darkTheme = true) {
            val copiedMsg = stringResource(R.string.copied_to_clipboard)
            LogViewerScreen(
                state =
                    LogViewerUiState(
                        loading = false,
                        title = stringResource(R.string.error_report_title, "Camera"),
                        lines = REPORT_LINES,
                        kind = LogKind.ErrorReport,
                        fontSizeSp = LogKind.ErrorReport.initialFontSizeSp,
                        showReportButton = true,
                        extraActions = listOf(ExtraAction.MoreInfo, ExtraAction.ShowAppLog),
                        snapshotFileName = "camera-crash.txt",
                    ),
                actions = TranslatePreviewActions,
                onShowFilter = {},
                snackbarHost = { PreviewSnackbar(copiedMsg) },
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-system-log-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91SystemLogEmpty() {
        DynamicTheme(darkTheme = true) {
            val truncatedMsg = stringResource(R.string.copied_to_clipboard_truncated)
            LogViewerScreen(
                state =
                    LogViewerUiState(
                        loading = false,
                        title = stringResource(R.string.system_log_title),
                        lines = emptyList(),
                        kind = LogKind.Logcat,
                        fontSizeSp = LogKind.Logcat.initialFontSizeSp,
                        snapshotFileName = "system-log.txt",
                        logcat =
                            LogcatFilters(
                                buffers = listOf("main", "crash"),
                                level = LogLevel.Info,
                                filterRegex = "",
                            ),
                    ),
                actions = TranslatePreviewActions,
                onShowFilter = {},
                snackbarHost = { PreviewSnackbar(truncatedMsg) },
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-app-log-share-menu", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92AppLogShareMenu() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                LogViewerScreen(
                    state =
                        LogViewerUiState(
                            loading = false,
                            title = stringResource(R.string.app_log_title, "Camera"),
                            lines = LOGCAT_LINES,
                            kind = LogKind.Logcat,
                            fontSizeSp = LogKind.Logcat.initialFontSizeSp,
                            snapshotFileName = "camera-log.txt",
                            logcat =
                                LogcatFilters(
                                    buffers = listOf("main"),
                                    level = LogLevel.Info,
                                    filterRegex = "",
                                ),
                        ),
                    actions = TranslatePreviewActions,
                    onShowFilter = {},
                    shareMenuInitiallyOpen = true,
                )
                Column(
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 96.dp),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PreviewFabMenuItem(stringResource(R.string.copy)) { IconCopy() }
                    PreviewFabMenuItem(stringResource(R.string.share)) { IconShare() }
                    PreviewFabMenuItem(stringResource(R.string.save)) { IconSave() }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "93-logcat-filter-panel", device = EXPANDED, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93LogcatFilterPanel() {
        DynamicTheme(darkTheme = true) {
            LogViewerScreen(
                state =
                    LogViewerUiState(
                        loading = false,
                        title = stringResource(R.string.system_log_title),
                        lines = LOGCAT_LINES,
                        kind = LogKind.Logcat,
                        fontSizeSp = LogKind.Logcat.initialFontSizeSp,
                        snapshotFileName = "system-log.txt",
                        logcat =
                            LogcatFilters(
                                buffers = listOf("main", "crash"),
                                level = LogLevel.Info,
                                filterRegex = "",
                            ),
                    ),
                actions = TranslatePreviewActions,
                onShowFilter = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-set-filter-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94SetFilterEmpty() {
        DynamicTheme(darkTheme = true) {
            TextInputDialog(
                title = stringResource(R.string.set_filter),
                initialText = "",
                onConfirm = {},
                onDismiss = {},
                singleLine = true,
                hint = stringResource(R.string.set_filter_editor_hint),
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-set-filter-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95SetFilterError() {
        DynamicTheme(darkTheme = true) {
            val invalidRegexMessage = stringResource(R.string.error_invalid_filter_regex)
            TextInputDialog(
                title = stringResource(R.string.set_filter),
                initialText = "[unclosed",
                onConfirm = {},
                onDismiss = {},
                singleLine = true,
                hint = stringResource(R.string.set_filter_editor_hint),
                validator = { input ->
                    if (LogcatReader.isValidFilterRegex(input)) null else invalidRegexMessage
                },
            )
        }
    }

    @PreviewTest
    @Preview(name = "96-secondary-user-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96SecondaryUserError() {
        DynamicTheme(darkTheme = true) {
            LogViewerScreen(
                state =
                    LogViewerUiState(
                        loading = false,
                        unavailable = true,
                        unavailableMessageRes = R.string.error_system_log_secondary_user,
                        title = stringResource(R.string.system_log_title),
                        kind = LogKind.Logcat,
                    ),
                actions = TranslatePreviewActions,
                onShowFilter = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-more-info-unavailable", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97MoreInfoUnavailable() {
        DynamicTheme(darkTheme = true) {
            LogViewerScreen(
                state =
                    LogViewerUiState(
                        loading = false,
                        unavailable = true,
                        unavailableMessageRes = R.string.toast_unable_to_show_more_info,
                        title = stringResource(R.string.error_report_title, "Camera"),
                        kind = LogKind.ErrorReport,
                    ),
                actions = TranslatePreviewActions,
                onShowFilter = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "98-snackbar-saved", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98SnackbarSaved() {
        DynamicTheme(darkTheme = true) {
            val savedMsg = stringResource(R.string.toast_saved, "System log a1b2c3d4e5f6.txt")
            LogViewerScreen(
                state =
                    LogViewerUiState(
                        loading = false,
                        title = stringResource(R.string.system_log_title),
                        lines = LOGCAT_LINES,
                        kind = LogKind.Logcat,
                        fontSizeSp = LogKind.Logcat.initialFontSizeSp,
                        snapshotFileName = "System log a1b2c3d4e5f6.txt",
                        logcat =
                            LogcatFilters(
                                buffers = listOf("main"),
                                level = LogLevel.Info,
                                filterRegex = "",
                            ),
                    ),
                actions = TranslatePreviewActions,
                onShowFilter = {},
                snackbarHost = { PreviewSnackbar(savedMsg) },
            )
        }
    }

    @PreviewTest
    @Preview(name = "99-snackbar-open-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99SnackbarOpenError() {
        DynamicTheme(darkTheme = true) {
            val openErrorMsg = stringResource(R.string.toast_unable_to_open_file)
            LogViewerScreen(
                state =
                    LogViewerUiState(
                        loading = false,
                        title = stringResource(R.string.system_log_title),
                        lines = LOGCAT_LINES,
                        kind = LogKind.Logcat,
                        fontSizeSp = LogKind.Logcat.initialFontSizeSp,
                        snapshotFileName = "system-log.txt",
                        logcat =
                            LogcatFilters(
                                buffers = listOf("main"),
                                level = LogLevel.Info,
                                filterRegex = "",
                            ),
                    ),
                actions = TranslatePreviewActions,
                onShowFilter = {},
                snackbarHost = { PreviewSnackbar(openErrorMsg) },
            )
        }
    }

    @PreviewTest
    @Preview(name = "99a-snackbar-report-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99aSnackbarReportError() {
        DynamicTheme(darkTheme = true) {
            val reportErrorMsg = stringResource(R.string.error_no_app_opens_issue_tracker)
            LogViewerScreen(
                state =
                    LogViewerUiState(
                        loading = false,
                        title = stringResource(R.string.error_report_title, "Camera"),
                        lines = REPORT_LINES,
                        kind = LogKind.ErrorReport,
                        fontSizeSp = LogKind.ErrorReport.initialFontSizeSp,
                        showReportButton = true,
                        snapshotFileName = "camera-crash.txt",
                    ),
                actions = TranslatePreviewActions,
                onShowFilter = {},
                snackbarHost = { PreviewSnackbar(reportErrorMsg) },
            )
        }
    }

    @PreviewTest
    @Preview(name = "99b-snackbar-copy-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99bSnackbarCopyError() {
        DynamicTheme(darkTheme = true) {
            val copyErrorMsg = stringResource(R.string.error_unable_to_copy)
            LogViewerScreen(
                state =
                    LogViewerUiState(
                        loading = false,
                        title = stringResource(R.string.system_log_title),
                        lines = LOGCAT_LINES,
                        kind = LogKind.Logcat,
                        fontSizeSp = LogKind.Logcat.initialFontSizeSp,
                        snapshotFileName = "system-log.txt",
                        logcat =
                            LogcatFilters(
                                buffers = listOf("main"),
                                level = LogLevel.Info,
                                filterRegex = "",
                            ),
                    ),
                actions = TranslatePreviewActions,
                onShowFilter = {},
                snackbarHost = { PreviewSnackbar(copyErrorMsg) },
            )
        }
    }

    @PreviewTest
    @Preview(name = "99c-snackbar-share-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99cSnackbarShareError() {
        DynamicTheme(darkTheme = true) {
            val shareErrorMsg = stringResource(R.string.error_unable_to_share)
            LogViewerScreen(
                state =
                    LogViewerUiState(
                        loading = false,
                        title = stringResource(R.string.system_log_title),
                        lines = LOGCAT_LINES,
                        kind = LogKind.Logcat,
                        fontSizeSp = LogKind.Logcat.initialFontSizeSp,
                        snapshotFileName = "system-log.txt",
                        logcat =
                            LogcatFilters(
                                buffers = listOf("main"),
                                level = LogLevel.Info,
                                filterRegex = "",
                            ),
                    ),
                actions = TranslatePreviewActions,
                onShowFilter = {},
                snackbarHost = { PreviewSnackbar(shareErrorMsg) },
            )
        }
    }
}
